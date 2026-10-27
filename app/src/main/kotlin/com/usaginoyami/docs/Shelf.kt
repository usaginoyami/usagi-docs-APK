package com.usaginoyami.docs

import java.io.File
import java.text.Normalizer
import java.util.Locale

/** Abas da prateleira. */
enum class ShelfTab(val label: String) {
    FAV("⭐ Favoritos"), ALL("Tudo"), PDF("PDF"), TEXT("Textos"), SHEET("Planilhas"), BOOK("Livros")
}

enum class ShelfSort(val label: String) {
    DATE("Mais novos"), NAME("A–Z"), SIZE("Maiores")
}

data class ShelfDoc(val path: String, val name: String, val tab: ShelfTab, val size: Long, val modifiedMs: Long)

/** Procura documentos no armazenamento do celular. Kotlin puro (testável na JVM). */
object Shelf {
    const val MAX_DOCS = 5000
    private const val MAX_DEPTH = 10

    private val byExt = mapOf(
        "pdf" to ShelfTab.PDF,
        "docx" to ShelfTab.TEXT, "doc" to ShelfTab.TEXT, "odt" to ShelfTab.TEXT, "rtf" to ShelfTab.TEXT,
        "txt" to ShelfTab.TEXT, "md" to ShelfTab.TEXT,
        "xlsx" to ShelfTab.SHEET, "xlsm" to ShelfTab.SHEET, "ods" to ShelfTab.SHEET, "csv" to ShelfTab.SHEET, "tsv" to ShelfTab.SHEET,
        "epub" to ShelfTab.BOOK,
    )

    /** Pastas que não valem a pena varrer (dados de outros apps, caches, lixeira). */
    private val skipDirs = setOf("android", "cache", "node_modules", "lost.dir", "thumbnails")

    /** Aba do arquivo, ou null se não é um documento que a prateleira mostra. */
    fun tabOf(name: String): ShelfTab? {
        if (name.startsWith(".") || name.startsWith("~$")) return null
        return byExt[name.substringAfterLast('.', "").lowercase(Locale.ROOT)]
    }

    fun scan(root: File, max: Int = MAX_DOCS): List<ShelfDoc> {
        val found = ArrayList<ShelfDoc>()
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty() && found.size < max * 2) {
            val (dir, depth) = stack.removeLast()
            val children = try { dir.listFiles() } catch (e: SecurityException) { null } ?: continue
            for (f in children) {
                val name = f.name
                if (f.isDirectory) {
                    val lower = name.lowercase(Locale.ROOT)
                    if (depth < MAX_DEPTH && !name.startsWith(".") && lower !in skipDirs) stack.addLast(f to depth + 1)
                } else {
                    val tab = tabOf(name) ?: continue
                    val size = f.length()
                    if (size <= 0L) continue
                    found += ShelfDoc(f.absolutePath, name, tab, size, f.lastModified())
                }
            }
        }
        return found.sortedByDescending { it.modifiedMs }.take(max)
    }

    /** Documentos da aba. Na aba FAV só entram os caminhos de [favorites]. */
    fun filter(list: List<ShelfDoc>, tab: ShelfTab, favorites: Set<String> = emptySet()): List<ShelfDoc> = when (tab) {
        ShelfTab.ALL -> list
        ShelfTab.FAV -> list.filter { it.path in favorites }
        else -> list.filter { it.tab == tab }
    }

    /** Minúsculas e sem acento, para a busca. */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

    /** Aba + busca por nome (ignora acento e maiúscula) + ordem. */
    fun arrange(list: List<ShelfDoc>, tab: ShelfTab, query: String, sort: ShelfSort, favorites: Set<String>): List<ShelfDoc> {
        var r = filter(list, tab, favorites)
        val q = normalize(query.trim())
        if (q.isNotEmpty()) r = r.filter { normalize(it.name).contains(q) }
        return when (sort) {
            ShelfSort.DATE -> r.sortedByDescending { it.modifiedMs }
            ShelfSort.NAME -> r.sortedBy { normalize(it.name) }
            ShelfSort.SIZE -> r.sortedByDescending { it.size }
        }
    }

    fun sizeLabel(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
    }
}
