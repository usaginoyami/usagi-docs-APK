package com.usaginoyami.docs

import android.app.Application
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** O que está aberto na tela. */
sealed interface Opened {
    val name: String

    class Text(
        override val name: String,
        val kind: DocKind,
        val lines: List<String>,
        val note: String?,
        val images: List<ByteArray> = emptyList(),
    ) : Opened

    class Table(override val name: String, val sheets: List<Sheet>, val note: String?) : Opened

    class Pdf(override val name: String, val uri: Uri) : Opened
}

class DocsViewModel(app: Application) : AndroidViewModel(app) {

    val recents = RecentStore(app)
    val progress = ProgressStore(app)
    val favorites = FavoriteStore(app)

    var opened by mutableStateOf<Opened?>(null)
        private set

    var loading by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    /** Prateleira: documentos achados no celular (precisa do acesso a todos os arquivos). */
    var shelf by mutableStateOf<List<ShelfDoc>>(emptyList())
        private set

    var shelfAccess by mutableStateOf(false)
        private set

    var shelfScanning by mutableStateOf(false)
        private set

    fun refreshShelf(hasAccess: Boolean) {
        shelfAccess = hasAccess
        if (!hasAccess) {
            shelf = emptyList()
            return
        }
        if (shelfScanning) return
        viewModelScope.launch {
            shelfScanning = true
            try {
                shelf = withContext(Dispatchers.IO) { Shelf.scan(Environment.getExternalStorageDirectory()) }
            } catch (e: Exception) {
                // sem acesso de verdade: mantém o que já tinha
            } finally {
                shelfScanning = false
            }
        }
    }

    fun openFile(path: String) = open(Uri.fromFile(java.io.File(path)))

    fun close() {
        opened = null
    }

    fun dismissError() {
        error = null
    }

    fun open(uri: Uri) {
        viewModelScope.launch {
            loading = true
            error = null
            try {
                val (name, mime) = withContext(Dispatchers.IO) { describe(uri) }
                var kind = DocParsers.kindOf(name, mime)
                if (kind == DocKind.UNKNOWN) {
                    // Sem extensão conhecida: tenta como texto; se tiver bytes nulos, não é texto.
                    kind = withContext(Dispatchers.IO) { if (looksLikeText(uri)) DocKind.TEXT else DocKind.UNKNOWN }
                }
                when (kind) {
                    DocKind.UNKNOWN -> error = "Não sei abrir este tipo de arquivo ($name)."
                    DocKind.PDF -> {
                        opened = Opened.Pdf(name, uri)
                        recents.add(RecentDoc(uri.toString(), name, kind, System.currentTimeMillis()))
                    }
                    DocKind.SHEET -> {
                        if (name.lowercase().endsWith(".xls")) throw DocException("Planilha .xls antiga: abra no Excel e salve como .xlsx.")
                        val (bytes, truncated) = withContext(Dispatchers.IO) { readBytes(uri, TABLE_LIMIT) }
                        if (truncated) throw DocException("Planilha grande demais para abrir (mais de ${TABLE_LIMIT / 1_000_000} MB).")
                        val sheets = withContext(Dispatchers.Default) { SheetParsers.parse(name, bytes) }
                        val cut = sheets.any { it.truncated }
                        val note = if (cut) "Mostrando só o começo: até ${SheetParsers.MAX_ROWS} linhas e ${SheetParsers.MAX_COLS} colunas por aba." else null
                        opened = Opened.Table(name, sheets, note)
                        recents.add(RecentDoc(uri.toString(), name, kind, System.currentTimeMillis()))
                    }
                    else -> {
                        val limit = if (kind == DocKind.TEXT || kind == DocKind.HTML || kind == DocKind.RTF) TEXT_LIMIT else OFFICE_LIMIT
                        val (bytes, truncated) = withContext(Dispatchers.IO) { readBytes(uri, limit) }
                        if (truncated && kind != DocKind.TEXT) throw DocException("Arquivo grande demais para abrir (mais de ${limit / 1_000_000} MB).")
                        val rich = withContext(Dispatchers.Default) { DocParsers.extractRich(kind, bytes, name) }
                        val text = rich.text
                        val notes = ArrayList<String>()
                        if (truncated) notes += "Mostrando só o começo do arquivo (${limit / 1_000_000} MB)."
                        if (kind == DocKind.DOC) notes += "Arquivo .doc antigo: mostramos o texto, sem fotos nem formatação."
                        if (kind == DocKind.RTF) notes += "Mostramos o texto; imagens e formatação não aparecem."
                        if (kind == DocKind.DOCX || kind == DocKind.ODT || kind == DocKind.EPUB) notes += "Mostramos texto e imagens; a formatação e as tabelas ficam simplificadas."
                        opened = Opened.Text(name, kind, text.split('\n'), notes.firstOrNull(), rich.images)
                        recents.add(RecentDoc(uri.toString(), name, kind, System.currentTimeMillis()))
                    }
                }
            } catch (e: DocException) {
                error = e.message
            } catch (e: SecurityException) {
                error = "O Android não deixou abrir este arquivo. Tente escolher ele de novo pelo botão ABRIR ARQUIVO."
            } catch (e: java.io.IOException) {
                error = "Não consegui ler o arquivo."
            } catch (e: OutOfMemoryError) {
                error = "Arquivo grande demais para o aparelho."
            } finally {
                loading = false
            }
        }
    }

    private fun describe(uri: Uri): Pair<String, String?> {
        val resolver = getApplication<Application>().contentResolver
        var name: String? = null
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (e: Exception) {
            // provedor sem DISPLAY_NAME: usa o final do caminho
        }
        return (name ?: uri.lastPathSegment ?: "documento") to resolver.getType(uri)
    }

    private fun looksLikeText(uri: Uri): Boolean {
        val resolver = getApplication<Application>().contentResolver
        val head = resolver.openInputStream(uri)?.use { it.readNBytesCompat(4096) } ?: return false
        return head.none { it == 0.toByte() }
    }

    /** Lê até [limit] bytes; devolve também se o arquivo era maior que isso. */
    private fun readBytes(uri: Uri, limit: Int): Pair<ByteArray, Boolean> {
        val resolver = getApplication<Application>().contentResolver
        val input = resolver.openInputStream(uri) ?: throw java.io.IOException("sem stream")
        input.use {
            val data = it.readNBytesCompat(limit + 1)
            return if (data.size > limit) data.copyOf(limit) to true else data to false
        }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (total < max) {
            val n = read(buf, 0, minOf(buf.size, max - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private companion object {
        const val TEXT_LIMIT = 10_000_000
        const val OFFICE_LIMIT = 40_000_000
        const val TABLE_LIMIT = 40_000_000
    }
}
