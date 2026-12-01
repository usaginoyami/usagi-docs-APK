package com.usaginoyami.docs

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.Normalizer
import java.util.zip.ZipInputStream

/** Tipos de documento que o app sabe abrir. */
enum class DocKind { TEXT, DOCX, ODT, RTF, HTML, DOC, PDF, SHEET, EPUB, UNKNOWN }

/** Erro com mensagem pronta para mostrar na tela. */
class DocException(message: String) : Exception(message)

/** Linhas que começam com este caractere são títulos (a tela mostra maiores e em negrito). */
const val HEADING_MARK = '\u0001'

/** Linhas que começam com este caractere são uma imagem: o resto da linha é o número dela na lista de imagens. */
const val IMAGE_MARK = '\u0002'

/** Texto de um documento mais as imagens que aparecem no meio dele (marcadas por [IMAGE_MARK]). */
class Rich(val text: String, val images: List<ByteArray>)

/** Extração de texto de documentos, em Kotlin puro (testável na JVM e sem bibliotecas externas). */
object DocParsers {

    private val textExt = setOf(
        "txt", "log", "md", "markdown", "json", "xml", "ini", "conf", "cfg", "yaml", "yml", "srt", "vtt",
        "tex", "java", "kt", "kts", "py", "js", "ts", "css", "sh", "bat", "properties", "gradle", "sql", "c", "h", "cpp", "cs", "php", "rb", "go", "rs", "lua",
    )

    fun kindOf(name: String, mime: String?): DocKind {
        val ext = name.substringAfterLast('.', "").lowercase()
        when (ext) {
            "docx", "dotx" -> return DocKind.DOCX
            "odt", "ott" -> return DocKind.ODT
            "rtf" -> return DocKind.RTF
            "html", "htm", "xhtml" -> return DocKind.HTML
            "doc", "dot" -> return DocKind.DOC
            "pdf" -> return DocKind.PDF
            "xlsx", "xlsm", "xltx", "ods", "csv", "tsv" -> return DocKind.SHEET
            "epub" -> return DocKind.EPUB
        }
        if (ext in textExt) return DocKind.TEXT
        val m = mime.orEmpty().lowercase()
        return when {
            m.contains("spreadsheetml") || m == "application/vnd.oasis.opendocument.spreadsheet" || m == "text/csv" ||
                m == "text/comma-separated-values" || m == "text/tab-separated-values" -> DocKind.SHEET
            m == "application/epub+zip" -> DocKind.EPUB
            m == "application/pdf" -> DocKind.PDF
            m == "application/msword" -> DocKind.DOC
            m.contains("wordprocessingml") -> DocKind.DOCX
            m == "application/vnd.oasis.opendocument.text" -> DocKind.ODT
            m == "application/rtf" || m == "text/rtf" -> DocKind.RTF
            m == "text/html" || m == "application/xhtml+xml" -> DocKind.HTML
            m.startsWith("text/") || m == "application/json" || m == "application/xml" -> DocKind.TEXT
            else -> DocKind.UNKNOWN
        }
    }

    fun extract(kind: DocKind, bytes: ByteArray, name: String): String {
        val raw = when (kind) {
            DocKind.TEXT -> {
                val text = decodeText(bytes)
                if (name.lowercase().let { it.endsWith(".md") || it.endsWith(".markdown") }) markdownHeadings(text) else text
            }
            DocKind.DOCX -> docx(bytes)
            DocKind.ODT -> odt(bytes)
            DocKind.RTF -> rtf(decodeText(bytes))
            DocKind.HTML -> html(decodeText(bytes))
            DocKind.DOC -> DocBinary.extract(bytes)
            DocKind.EPUB -> Epub.extract(bytes, null)
            DocKind.PDF, DocKind.SHEET, DocKind.UNKNOWN -> throw DocException("Formato não suportado para texto.")
        }
        return tidy(raw)
    }

    /** Como [extract], mas DOCX, ODT e EPUB trazem também as imagens, no lugar onde aparecem no texto. */
    fun extractRich(kind: DocKind, bytes: ByteArray, name: String): Rich {
        val sink = ImageSink()
        val raw = when (kind) {
            DocKind.DOCX -> docx(bytes, sink)
            DocKind.ODT -> odt(bytes, sink)
            DocKind.EPUB -> Epub.extract(bytes, sink)
            else -> return Rich(extract(kind, bytes, name), emptyList())
        }
        return Rich(tidy(raw), sink.images)
    }

    // ---------- texto simples ----------

    /** UTF-8 (com ou sem BOM), UTF-16 com BOM, ou Windows-1252 quando não for UTF-8 válido. */
    fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1252"))
        }
    }

    private fun markdownHeadings(text: String): String =
        text.lines().joinToString("\n") { line ->
            val m = Regex("^#{1,6}\\s+(.*)$").find(line)
            if (m != null) HEADING_MARK + m.groupValues[1].trim() else line
        }

    /** Tira \r, limita linhas em branco seguidas a uma e apara o fim. */
    fun tidy(text: String): String {
        val out = StringBuilder(text.length)
        var blank = 0
        for (line in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val clean = line.trimEnd()
            if (clean.isEmpty() || clean == HEADING_MARK.toString()) {
                blank++
                if (blank <= 1) out.append('\n')
            } else {
                blank = 0
                out.append(clean).append('\n')
            }
        }
        return out.toString().trim('\n')
    }

    // ---------- XML (docx e odt) ----------

    internal class Tag(val name: String, val closing: Boolean, val selfClosing: Boolean, val raw: String) {
        fun attr(key: String): String? {
            val m = Regex("""(?:^|\s)${Regex.escape(key)}\s*=\s*("([^"]*)"|'([^']*)')""").find(raw) ?: return null
            return m.groupValues[2].ifEmpty { m.groupValues[3] }
        }
    }

    /** Leitor de tags minimalista: suficiente para docx/odt/html e igual em Android e JVM. */
    internal fun scan(xml: String, lower: Boolean, onTag: (Tag) -> Unit, onText: (String) -> Unit) {
        var i = 0
        val n = xml.length
        while (i < n) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) {
                onText(xml.substring(i))
                return
            }
            if (lt > i) onText(xml.substring(i, lt))
            when {
                xml.startsWith("<!--", lt) -> {
                    val end = xml.indexOf("-->", lt + 4)
                    i = if (end < 0) n else end + 3
                }
                xml.startsWith("<![CDATA[", lt) -> {
                    val end = xml.indexOf("]]>", lt + 9)
                    onText(xml.substring(lt + 9, if (end < 0) n else end))
                    i = if (end < 0) n else end + 3
                }
                xml.startsWith("<?", lt) || xml.startsWith("<!", lt) -> {
                    val end = xml.indexOf('>', lt + 2)
                    i = if (end < 0) n else end + 1
                }
                else -> {
                    var end = lt + 1
                    var quote = '\u0000'
                    while (end < n) {
                        val c = xml[end]
                        if (quote != '\u0000') {
                            if (c == quote) quote = '\u0000'
                        } else if (c == '"' || c == '\'') {
                            quote = c
                        } else if (c == '>') {
                            break
                        }
                        end++
                    }
                    val inner = xml.substring(lt + 1, minOf(end, n))
                    val closing = inner.startsWith("/")
                    val selfClosing = inner.endsWith("/")
                    val body = inner.trimStart('/').trimEnd('/')
                    val name = body.takeWhile { !it.isWhitespace() }.let { if (lower) it.lowercase() else it }
                    onTag(Tag(name, closing, selfClosing, body.substring(minOf(body.length, name.length))))
                    i = if (end >= n) n else end + 1
                }
            }
        }
    }

    fun decodeEntities(s: String): String {
        if (!s.contains('&')) return s
        return Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").replace(s) { m ->
            val v = m.groupValues[1]
            when {
                v.startsWith("#x") -> v.substring(2).toIntOrNull(16)?.let { cp(it) } ?: m.value
                v.startsWith("#") -> v.substring(1).toIntOrNull()?.let { cp(it) } ?: m.value
                else -> when (v) {
                    "amp" -> "&"
                    "lt" -> "<"
                    "gt" -> ">"
                    "quot" -> "\""
                    "apos" -> "'"
                    "nbsp" -> " "
                    "copy" -> "©"
                    "reg" -> "®"
                    "trade" -> "™"
                    "euro" -> "€"
                    "hellip" -> "…"
                    "mdash" -> "—"
                    "ndash" -> "–"
                    "laquo" -> "«"
                    "raquo" -> "»"
                    "lsquo" -> "‘"
                    "rsquo" -> "’"
                    "ldquo" -> "“"
                    "rdquo" -> "”"
                    "bull" -> "•"
                    "deg" -> "°"
                    else -> m.value
                }
            }
        }
    }

    private fun cp(code: Int): String = if (code in 1..0x10FFFF) String(Character.toChars(code)) else ""

    /** Lê as entradas aceitas por [wanted] sem permitir expansão excessiva do arquivo ZIP. */
    internal fun zipEntries(bytes: ByteArray, maxEntry: Int = 40_000_000, wanted: (String) -> Boolean): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var entryCount = 0
        var totalBytes = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entryCount > 10_000) throw java.io.IOException("ZIP com entradas demais")
                if (entry.isDirectory) continue
                val keep = wanted(entry.name)
                val buf = if (keep) java.io.ByteArrayOutputStream() else null
                var entryBytes = 0
                var tooBig = false
                while (true) {
                    val n = zip.read(chunk)
                    if (n < 0) break
                    entryBytes += n
                    totalBytes += n
                    if (totalBytes > 64_000_000L) throw java.io.IOException("Conteúdo do ZIP excede 64 MB")
                    if (entryBytes > maxEntry) tooBig = true
                    if (keep && !tooBig) buf!!.write(chunk, 0, n)
                }
                if (keep && !tooBig) out[entry.name] = buf!!.toByteArray()
            }
        }
        return out
    }

    internal fun isImageName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "gif", "bmp", "webp")

    /** Caminho [target] visto a partir da pasta [baseDir] ("word/" + "../media/a.png" → "media/a.png"). */
    internal fun resolvePath(baseDir: String, target: String): String {
        val clean = target.substringBefore('#').substringBefore('?')
        val decoded = try { java.net.URLDecoder.decode(clean.replace("+", "%2B"), "UTF-8") } catch (e: Exception) { clean }
        val parts = ArrayList<String>()
        val full = if (decoded.startsWith("/")) decoded.drop(1) else baseDir + decoded
        for (p in full.split('/')) {
            when (p) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += p
            }
        }
        return parts.joinToString("/")
    }

    private fun zipEntry(bytes: ByteArray, wanted: String): String? {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: return null
                if (entry.name == wanted) return String(zip.readBytes(), Charsets.UTF_8)
            }
        }
    }

    // ---------- DOCX ----------

    internal fun docx(bytes: ByteArray, sink: ImageSink? = null): String {
        val files = try {
            zipEntries(bytes) { it == "word/document.xml" || it == "word/_rels/document.xml.rels" || (sink != null && it.startsWith("word/") && isImageName(it)) }
        } catch (e: Exception) {
            emptyMap()
        }
        val xml = files["word/document.xml"]?.let { String(it, Charsets.UTF_8) }
            ?: throw DocException("Este arquivo não parece um .docx válido.")

        // Id da relação → caminho da imagem dentro do zip.
        val rels = HashMap<String, String>()
        if (sink != null) {
            files["word/_rels/document.xml.rels"]?.let { relXml ->
                scan(String(relXml, Charsets.UTF_8), lower = false, onTag = { t ->
                    if (t.name == "Relationship" && !t.closing && t.attr("TargetMode") != "External") {
                        val id = t.attr("Id")
                        val target = t.attr("Target")
                        if (id != null && target != null) rels[id] = resolvePath("word/", target)
                    }
                }, onText = {})
            }
        }
        val pending = ArrayList<Int>()
        val pendingPaths = HashSet<String>()
        fun addImage(relId: String?) {
            if (sink == null || relId == null) return
            val path = rels[relId] ?: return
            if (!pendingPaths.add(path)) return
            val data = files[path] ?: return
            sink.add(data)?.let { pending += it }
        }
        fun flushImages(into: StringBuilder) {
            for (i in pending) into.append(IMAGE_MARK).append(i).append('\n')
            pending.clear()
            pendingPaths.clear()
        }

        val out = StringBuilder()
        val para = StringBuilder()
        var heading = false
        var bullet = false
        var inText = false
        var tableDepth = 0
        val cells = ArrayList<String>()
        val cell = StringBuilder()

        scan(xml, lower = false, onTag = { t ->
            when (t.name) {
                "w:p" -> if (!t.closing) {
                    para.setLength(0)
                    heading = false
                    bullet = false
                } else {
                    val text = para.toString()
                    when {
                        tableDepth > 0 -> {
                            if (cell.isNotEmpty() && text.isNotEmpty()) cell.append(' ')
                            cell.append(text)
                        }
                        heading && text.isNotBlank() -> out.append(HEADING_MARK).append(text).append('\n')
                        bullet && text.isNotBlank() -> out.append("• ").append(text).append('\n')
                        text.isEmpty() && tableDepth == 0 && pending.isNotEmpty() -> {} // parágrafo só com imagem
                        else -> out.append(text).append('\n')
                    }
                    // Imagens de parágrafos fora de tabela entram logo depois do texto; as de tabela, depois da tabela.
                    if (tableDepth == 0) flushImages(out)
                }
                "a:blip" -> addImage(t.attr("r:embed"))
                "v:imagedata" -> addImage(t.attr("r:id"))
                "w:pStyle" -> {
                    val v = t.attr("w:val").orEmpty().lowercase()
                    if (Regex("^(heading|ttulo|t[ií]tulo|title|subtitle|subt[ií]tulo|subttulo)").containsMatchIn(v)) heading = true
                }
                "w:numPr" -> if (!t.closing) bullet = true
                "w:t" -> if (!t.selfClosing) inText = !t.closing
                "w:tab" -> para.append('\t')
                "w:br", "w:cr" -> if (t.attr("w:type") != "page") para.append('\n')
                "w:tbl" -> if (t.closing) {
                    tableDepth = maxOf(0, tableDepth - 1)
                    if (tableDepth == 0) {
                        out.append('\n')
                        flushImages(out)
                    }
                } else {
                    tableDepth++
                }
                "w:tc" -> if (t.closing) {
                    cells += cell.toString().trim()
                    cell.setLength(0)
                }
                "w:tr" -> if (t.closing) {
                    out.append(cells.joinToString(" | ")).append('\n')
                    cells.clear()
                }
            }
        }, onText = { s ->
            if (inText) para.append(decodeEntities(s))
        })
        return out.toString()
    }

    // ---------- ODT ----------

    internal fun odt(bytes: ByteArray, sink: ImageSink? = null): String {
        val files = try {
            zipEntries(bytes) { it == "content.xml" || (sink != null && isImageName(it)) }
        } catch (e: Exception) {
            emptyMap()
        }
        val xml = files["content.xml"]?.let { String(it, Charsets.UTF_8) }
            ?: throw DocException("Este arquivo não parece um .odt válido.")
        val pending = ArrayList<Int>()

        val out = StringBuilder()
        val para = StringBuilder()
        var inPara = 0
        var heading = false
        var listDepth = 0
        var inTable = 0
        val cells = ArrayList<String>()
        val cell = StringBuilder()

        scan(xml, lower = false, onTag = { t ->
            when (t.name) {
                "text:p", "text:h" -> if (!t.closing) {
                    if (!t.selfClosing) {
                        inPara++
                        if (inPara == 1) {
                            para.setLength(0)
                            heading = t.name == "text:h"
                        }
                    }
                } else {
                    inPara = maxOf(0, inPara - 1)
                    if (inPara == 0) {
                        val text = para.toString()
                        when {
                            inTable > 0 -> {
                                if (cell.isNotEmpty() && text.isNotEmpty()) cell.append(' ')
                                cell.append(text)
                            }
                            heading && text.isNotBlank() -> out.append(HEADING_MARK).append(text).append('\n')
                            listDepth > 0 && text.isNotBlank() -> out.append("• ").append(text).append('\n')
                            text.isEmpty() && inTable == 0 && pending.isNotEmpty() -> {} // parágrafo só com imagem
                            else -> out.append(text).append('\n')
                        }
                        if (inTable == 0) {
                            for (i in pending) out.append(IMAGE_MARK).append(i).append('\n')
                            pending.clear()
                        }
                    }
                }
                "draw:image" -> if (!t.closing && sink != null) {
                    val href = t.attr("xlink:href")
                    val data = href?.let { files[resolvePath("", it)] }
                    val idx = data?.let { sink.add(it) }
                    if (idx != null) {
                        if (inPara > 0 || inTable > 0) pending += idx else out.append(IMAGE_MARK).append(idx).append('\n')
                    }
                }
                "text:list" -> listDepth = if (t.closing) maxOf(0, listDepth - 1) else listDepth + 1
                "text:tab" -> if (inPara > 0) para.append('\t')
                "text:line-break" -> if (inPara > 0) para.append('\n')
                "text:s" -> if (inPara > 0) para.append(" ".repeat(t.attr("text:c")?.toIntOrNull() ?: 1))
                "table:table" -> if (t.closing) {
                    inTable = maxOf(0, inTable - 1)
                    if (inTable == 0) {
                        out.append('\n')
                        for (i in pending) out.append(IMAGE_MARK).append(i).append('\n')
                        pending.clear()
                    }
                } else {
                    inTable++
                }
                "table:table-cell" -> if (t.closing) {
                    cells += cell.toString().trim()
                    cell.setLength(0)
                }
                "table:table-row" -> if (t.closing) {
                    out.append(cells.joinToString(" | ")).append('\n')
                    cells.clear()
                }
            }
        }, onText = { s ->
            if (inPara > 0) para.append(decodeEntities(s))
        })
        return out.toString()
    }

    // ---------- HTML ----------

    private val htmlBlock = setOf(
        "p", "div", "br", "li", "tr", "ul", "ol", "table", "section", "article", "header", "footer",
        "blockquote", "pre", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "dd", "dt",
    )
    private val htmlHeadings = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    /** [image] recebe o endereço de cada imagem (src) e devolve o número dela na lista de imagens, ou null para ignorar. */
    fun html(source: String, image: ((String) -> Int?)? = null): String {
        val out = StringBuilder()
        var skip = 0
        var heading = 0
        scan(source, lower = true, onTag = { t ->
            val name = t.name
            if (name == "script" || name == "style" || name == "head" || name == "title") {
                if (!t.selfClosing) skip = if (t.closing) maxOf(0, skip - 1) else skip + 1
                return@scan
            }
            if (skip > 0) return@scan
            if (image != null && !t.closing && (name == "img" || name == "image")) {
                val src = t.attr("src") ?: t.attr("xlink:href") ?: t.attr("href")
                val idx = src?.let { image(it) }
                if (idx != null) out.append('\n').append(IMAGE_MARK).append(idx).append('\n')
                return@scan
            }
            if (name in htmlHeadings) {
                if (!t.closing) {
                    out.append('\n').append(HEADING_MARK)
                    heading++
                } else {
                    heading = maxOf(0, heading - 1)
                    out.append('\n')
                }
            } else if (name in htmlBlock) {
                out.append('\n')
                if (name == "li" && !t.closing) out.append("• ")
            } else if (name == "td" || name == "th") {
                if (t.closing) out.append(" | ")
            }
        }, onText = { s ->
            if (skip == 0) out.append(decodeEntities(s).replace(Regex("\\s+"), " "))
        })
        // Cada linha: apara espaços; tira o " | " que sobra no fim de cada linha de tabela.
        val lines = out.toString().lines().map { line ->
            var l = line.trim().replace(Regex(" {2,}"), " ")
            if (l.endsWith("|")) l = l.removeSuffix("|").trimEnd()
            l
        }.filter { it.isNotEmpty() && it != HEADING_MARK.toString() }
        // Sem linhas em branco entre parágrafos, só uma antes de cada título.
        val result = StringBuilder()
        for ((i, l) in lines.withIndex()) {
            if (l.startsWith(HEADING_MARK) && i > 0) result.append('\n')
            result.append(l).append('\n')
        }
        return result.toString()
    }

    // ---------- RTF ----------

    private val rtfSkipWords = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer", "headerl", "headerr", "footerl", "footerr",
        "themedata", "colorschememapping", "latentstyles", "datastore", "listtable", "listoverridetable", "rsidtbl",
        "generator", "fldinst", "xmlnstbl", "mmathPr", "wgrffmtfilter", "private", "object", "revtbl",
    )

    fun rtf(src: String): String {
        if (!src.trimStart().startsWith("{\\")) throw DocException("Este arquivo não parece um .rtf válido.")
        val out = StringBuilder()
        val cp1252 = Charset.forName("windows-1252")
        // Pilha de estado: (pulando?, unicode fallback)
        val skipStack = ArrayList<Boolean>()
        val ucStack = ArrayList<Int>()
        var skip = false
        var uc = 1
        var skipChars = 0
        var i = 0
        val n = src.length
        var firstWordInGroup = false

        fun emit(s: String) {
            if (!skip && skipChars == 0) out.append(s)
        }

        while (i < n) {
            val c = src[i]
            when (c) {
                '{' -> {
                    skipStack += skip
                    ucStack += uc
                    firstWordInGroup = true
                    i++
                }
                '}' -> {
                    if (skipStack.isNotEmpty()) {
                        skip = skipStack.removeAt(skipStack.lastIndex)
                        uc = ucStack.removeAt(ucStack.lastIndex)
                    }
                    firstWordInGroup = false
                    i++
                }
                '\\' -> {
                    i++
                    if (i >= n) break
                    val d = src[i]
                    when {
                        d == '\\' || d == '{' || d == '}' -> {
                            if (skipChars > 0) skipChars-- else emit(d.toString())
                            i++
                        }
                        d == '\'' -> {
                            val hex = src.substring(i + 1, minOf(n, i + 3))
                            val b = hex.toIntOrNull(16)
                            if (b != null) {
                                if (skipChars > 0) skipChars-- else emit(String(byteArrayOf(b.toByte()), cp1252))
                            }
                            i += 3
                        }
                        d == '*' -> {
                            skip = true
                            i++
                        }
                        d == '~' -> { emit(" "); i++ }
                        d == '-' -> i++
                        d == '_' -> { emit("-"); i++ }
                        d == '\n' || d == '\r' -> { emit("\n"); i++ }
                        d.isLetter() -> {
                            val ws = i
                            while (i < n && src[i].isLetter()) i++
                            val word = src.substring(ws, i)
                            var sign = 1
                            if (i < n && src[i] == '-') { sign = -1; i++ }
                            val ns = i
                            while (i < n && src[i].isDigit()) i++
                            val param = if (i > ns) src.substring(ns, i).toIntOrNull()?.times(sign) else null
                            if (i < n && src[i] == ' ') i++
                            if (firstWordInGroup && word in rtfSkipWords) skip = true
                            firstWordInGroup = false
                            when (word) {
                                "par", "line", "sect", "page" -> emit("\n")
                                "tab" -> emit("\t")
                                "cell" -> {
                                    while (!skip && out.isNotEmpty() && out.last() == '\n') out.setLength(out.length - 1)
                                    emit(" | ")
                                }
                                "row" -> emit("\n")
                                "emdash" -> emit("—")
                                "endash" -> emit("–")
                                "lquote" -> emit("‘")
                                "rquote" -> emit("’")
                                "ldblquote" -> emit("“")
                                "rdblquote" -> emit("”")
                                "bullet" -> emit("•")
                                "uc" -> if (param != null) uc = param
                                "u" -> if (param != null) {
                                    val code = if (param < 0) param + 65536 else param
                                    if (skipChars > 0) skipChars-- else emit(String(Character.toChars(code)))
                                    skipChars = if (skip) 0 else uc
                                }
                            }
                        }
                        else -> i++
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    firstWordInGroup = false
                    if (skipChars > 0) skipChars-- else emit(c.toString())
                    i++
                }
            }
        }
        // Fim de célula/linha deixa um " |" sobrando no fim de cada linha de tabela.
        return out.toString().lines().joinToString("\n") { it.trimEnd().removeSuffix("|").trimEnd() }
    }

    // ---------- busca ----------

    class Match(val line: Int, val start: Int, val length: Int)

    /** Letra minúscula sem acento, sempre com o mesmo comprimento do original (índices continuam valendo). */
    fun fold(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            val base = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD).firstOrNull() ?: ch
            sb.append(base.lowercaseChar())
        }
        return sb.toString()
    }

    fun findMatches(lines: List<String>, query: String, limit: Int = 5000): List<Match> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<Match>()
        for ((index, line) in lines.withIndex()) {
            val text = fold(line)
            var from = 0
            while (true) {
                val at = text.indexOf(q, from)
                if (at < 0) break
                out += Match(index, at, q.length)
                if (out.size >= limit) return out
                from = at + q.length
            }
        }
        return out
    }
}

/** Leitor de .doc antigo (Word 97-2003): formato OLE/CFB, tabela de peças do Word. Sem bibliotecas. */
object DocBinary {

    private const val FREE = -1
    private const val END_OF_CHAIN = -2

    private class Entry(val name: String, val type: Int, val start: Int, val size: Long)

    private class Cfb(val data: ByteArray) {
        val sectorSize: Int
        val miniSize: Int
        val miniCutoff: Int
        val fat: IntArray
        val entries: List<Entry>
        private var miniFat: IntArray = IntArray(0)
        private var miniStream: ByteArray = ByteArray(0)

        init {
            val sig = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
            if (data.size < 512 || !data.copyOfRange(0, 8).contentEquals(sig)) throw DocException("Este arquivo não parece um .doc válido.")
            sectorSize = 1 shl u16(0x1E)
            miniSize = 1 shl u16(0x20)
            miniCutoff = i32(0x38)
            val firstDir = i32(0x30)
            val firstMiniFat = i32(0x3C)
            var difatSector = i32(0x44)
            val numDifat = i32(0x48)

            val fatSectors = ArrayList<Int>()
            for (k in 0 until 109) {
                val s = i32(0x4C + k * 4)
                if (s < 0) break
                fatSectors += s
            }
            var guard = 0
            while (difatSector >= 0 && guard++ < numDifat + 1) {
                val base = offset(difatSector)
                val perSector = sectorSize / 4 - 1
                for (k in 0 until perSector) {
                    val s = i32(base + k * 4)
                    if (s >= 0) fatSectors += s
                }
                difatSector = i32(base + perSector * 4)
            }
            val fatList = ArrayList<Int>()
            for (s in fatSectors) {
                val base = offset(s)
                if (base + sectorSize > data.size) continue
                for (k in 0 until sectorSize / 4) fatList += i32(base + k * 4)
            }
            fat = fatList.toIntArray()

            val dirBytes = readChain(firstDir)
            val list = ArrayList<Entry>()
            var p = 0
            while (p + 128 <= dirBytes.size) {
                val nameLen = (u16(dirBytes, p + 0x40) - 2).coerceIn(0, 62)
                val name = String(dirBytes, p, nameLen, Charsets.UTF_16LE)
                val type = dirBytes[p + 0x42].toInt()
                val start = i32(dirBytes, p + 0x74)
                val size = i32(dirBytes, p + 0x78).toLong() and 0xFFFFFFFFL
                list += Entry(name, type, start, size)
                p += 128
            }
            entries = list

            val root = list.firstOrNull { it.type == 5 }
            if (root != null && root.start >= 0) miniStream = readChain(root.start).copyOf(root.size.toInt().coerceAtMost(Int.MAX_VALUE))
            if (firstMiniFat >= 0) {
                val mf = readChain(firstMiniFat)
                miniFat = IntArray(mf.size / 4) { i32(mf, it * 4) }
            }
        }

        private fun offset(sector: Int): Int = (sector + 1) * sectorSize

        private fun u16(at: Int) = u16(data, at)
        private fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        private fun i32(at: Int) = i32(data, at)
        private fun i32(b: ByteArray, at: Int) =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
                ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

        fun readChain(start: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var guard = 0
            while (s >= 0 && s < fat.size && guard++ < fat.size + 1) {
                val base = offset(s)
                if (base >= data.size) break
                out.write(data, base, minOf(sectorSize, data.size - base))
                s = fat[s]
            }
            return out.toByteArray()
        }

        private fun readMiniChain(start: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var guard = 0
            while (s >= 0 && s < miniFat.size && guard++ < miniFat.size + 1) {
                val base = s * miniSize
                if (base >= miniStream.size) break
                out.write(miniStream, base, minOf(miniSize, miniStream.size - base))
                s = miniFat[s]
            }
            return out.toByteArray()
        }

        fun stream(name: String): ByteArray? {
            val e = entries.firstOrNull { it.type == 2 && it.name == name } ?: return null
            val raw = if (e.size < miniCutoff) readMiniChain(e.start) else readChain(e.start)
            return if (raw.size > e.size) raw.copyOf(e.size.toInt()) else raw
        }
    }

    fun extract(bytes: ByteArray): String {
        val cfb = Cfb(bytes)
        val word = cfb.stream("WordDocument") ?: throw DocException("Este .doc não tem o conteúdo do Word.")
        fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        fun i32(b: ByteArray, at: Int) =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
                ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

        if (word.size < 0x1A6 || u16(word, 0) != 0xA5EC) throw DocException("Formato de .doc não reconhecido.")
        val nFib = u16(word, 2)
        if (nFib < 0xC1) throw DocException("Este .doc é de uma versão muito antiga do Word (6/95). Abra e salve como .docx.")
        val flags = u16(word, 0x0A)
        if (flags and 0x0100 != 0) throw DocException("Este .doc está protegido por senha.")
        val tableName = if (flags and 0x0200 != 0) "1Table" else "0Table"
        val table = cfb.stream(tableName) ?: throw DocException("Este .doc está incompleto (sem tabela de texto).")

        val csw = u16(word, 32)
        val lwBase = 34 + csw * 2 + 2
        val ccpText = i32(word, lwBase + 3 * 4)
        val fcClx = i32(word, 0x1A2)
        val lcbClx = i32(word, 0x1A6)
        if (fcClx < 0 || lcbClx <= 0 || fcClx + lcbClx > table.size) throw DocException("Este .doc está incompleto (sem tabela de peças).")

        // CLX: ignora os Prc (0x01) e lê o Pcdt (0x02).
        var p = fcClx
        val end = fcClx + lcbClx
        while (p < end && table[p].toInt() == 0x01) {
            val cb = u16(table, p + 1)
            p += 3 + cb
        }
        if (p >= end || table[p].toInt() != 0x02) throw DocException("Este .doc usa um formato de texto não suportado.")
        val lcb = i32(table, p + 1)
        val plc = p + 5
        val pieces = (lcb - 4) / 12
        if (pieces <= 0) return ""

        val text = StringBuilder()
        val cp1252 = Charset.forName("windows-1252")
        for (k in 0 until pieces) {
            val cpStart = i32(table, plc + k * 4)
            val cpEnd = i32(table, plc + (k + 1) * 4)
            val pcd = plc + (pieces + 1) * 4 + k * 8
            val fcRaw = i32(table, pcd + 2)
            val compressed = fcRaw and 0x40000000 != 0
            val fc = fcRaw and 0x3FFFFFFF
            var len = cpEnd - cpStart
            if (len <= 0) continue
            if (text.length + len > ccpText) len = ccpText - text.length
            if (len <= 0) break
            if (compressed) {
                val off = fc / 2
                if (off + len > word.size) len = word.size - off
                if (len > 0) text.append(String(word, off, len, cp1252))
            } else {
                if (fc + len * 2 > word.size) len = (word.size - fc) / 2
                if (len > 0) text.append(String(word, fc, len * 2, Charsets.UTF_16LE))
            }
            if (text.length >= ccpText) break
        }
        return cleanWordText(text.toString())
    }

    /** Códigos de controle do Word: fim de parágrafo, células, quebras e códigos de campo (o resultado do campo fica). */
    fun cleanWordText(raw: String): String {
        val out = StringBuilder(raw.length)
        var justCellMark = false
        // Para cada campo aberto: true = ainda no "código" (não imprime); false = no resultado (imprime).
        val fields = ArrayList<Boolean>()
        for (ch in raw) {
            when (ch.code) {
                0x13 -> fields += true
                0x14 -> if (fields.isNotEmpty()) fields[fields.lastIndex] = false
                0x15 -> if (fields.isNotEmpty()) fields.removeAt(fields.lastIndex)
                else -> {
                    if (fields.any { it }) continue
                    val wasCell = justCellMark
                    justCellMark = false
                    when (ch.code) {
                        0x0D, 0x0B, 0x0C -> out.append('\n')
                        0x07 -> if (wasCell) {
                            // Duas marcas seguidas: a segunda é o fim da linha da tabela.
                            if (out.endsWith(" | ")) out.setLength(out.length - 3)
                            out.append('\n')
                        } else {
                            out.append(" | ")
                            justCellMark = true
                        }
                        0x09 -> out.append('\t')
                        0x1E -> out.append('-')
                        0x1F, 0x01, 0x02, 0x08, 0x05, 0x03, 0x04 -> {}
                        else -> if (ch.code >= 0x20) out.append(ch)
                    }
                }
            }
        }
        // " | " no fim da linha vem da marca de fim de célula/linha.
        return out.toString().lines().joinToString("\n") { it.trimEnd().removeSuffix("|").trimEnd() }
    }
}
