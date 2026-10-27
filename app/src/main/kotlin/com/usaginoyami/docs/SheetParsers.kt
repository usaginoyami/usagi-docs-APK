package com.usaginoyami.docs

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime

/** Uma aba de planilha: linhas de células já em texto. */
class Sheet(val name: String, val rows: List<List<String>>, val truncated: Boolean) {
    val columns: Int get() = rows.maxOfOrNull { it.size } ?: 0
}

/** Planilhas (XLSX, ODS, CSV, TSV) em Kotlin puro: lê os valores e mostra datas, % e moeda mais comuns. */
object SheetParsers {
    const val MAX_ROWS = 5000
    const val MAX_COLS = 80

    fun parse(name: String, bytes: ByteArray): List<Sheet> {
        val ext = name.substringAfterLast('.', "").lowercase()
        val sheets = when (ext) {
            "xlsx", "xlsm", "xltx" -> xlsx(bytes)
            "ods" -> ods(bytes)
            else -> {
                // Zip (xlsx/ods sem extensão boa) ou texto.
                if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                    try { xlsx(bytes) } catch (e: DocException) { ods(bytes) }
                } else {
                    listOf(finish(name.substringBeforeLast('.'), csv(DocParsers.decodeText(bytes))))
                }
            }
        }
        if (sheets.isEmpty()) throw DocException("Não encontrei abas nesta planilha.")
        return sheets
    }

    // ---------- limpeza comum ----------

    private fun finish(name: String, raw: List<List<String>>): Sheet {
        var truncated = raw.size > MAX_ROWS
        val rows = ArrayList<List<String>>()
        for (r in raw.take(MAX_ROWS)) {
            // Células vazias no fim da linha não contam (o ODS costuma trazer mil delas).
            val used = r.indexOfLast { it.isNotBlank() } + 1
            if (used > MAX_COLS) truncated = true
            rows += r.take(minOf(used, MAX_COLS))
        }
        while (rows.isNotEmpty() && rows.last().all { it.isBlank() }) rows.removeAt(rows.lastIndex)
        // Tira colunas vazias no fim de todas as linhas.
        var width = rows.maxOfOrNull { it.size } ?: 0
        while (width > 0 && rows.all { it.getOrElse(width - 1) { "" }.isBlank() }) width--
        return Sheet(name, rows.map { it.take(width) }, truncated)
    }

    // ---------- CSV / TSV ----------

    fun csv(text: String): List<List<String>> {
        val delimiter = detectDelimiter(text)
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        val n = text.length
        fun endCell() { row.add(cell.toString()); cell.setLength(0) }
        fun endRow() {
            endCell()
            rows.add(row)
            row = ArrayList()
        }
        while (i < n) {
            val c = text[i]
            when {
                quoted -> {
                    if (c == '"') {
                        if (i + 1 < n && text[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                    } else {
                        cell.append(c)
                    }
                }
                c == '"' && cell.isEmpty() -> quoted = true
                c == delimiter -> endCell()
                c == '\r' -> { if (i + 1 < n && text[i + 1] == '\n') i++; endRow() }
                c == '\n' -> endRow()
                else -> cell.append(c)
            }
            i++
            if (rows.size > MAX_ROWS + 1) break
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    /** Vírgula, ponto e vírgula ou tab: o que mais aparece (fora de aspas) nas primeiras linhas. */
    fun detectDelimiter(text: String): Char {
        val counts = mutableMapOf(',' to 0, ';' to 0, '\t' to 0)
        var quoted = false
        var lines = 0
        for (c in text) {
            if (c == '"') quoted = !quoted
            else if (!quoted) {
                if (c == '\n') { if (++lines >= 6) break }
                else if (c in counts) counts[c] = counts.getValue(c) + 1
            }
        }
        return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: ','
    }

    // ---------- XLSX ----------

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1) else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1) else break
        }
        return n - 1
    }

    fun xlsx(bytes: ByteArray): List<Sheet> {
        val files = try {
            DocParsers.zipEntries(bytes) { it.startsWith("xl/") && it.endsWith(".xml") || it.endsWith(".rels") }
        } catch (e: Exception) {
            emptyMap()
        }
        val workbook = files["xl/workbook.xml"] ?: throw DocException("Este arquivo não parece um .xlsx válido.")

        val rels = HashMap<String, String>()
        files["xl/_rels/workbook.xml.rels"]?.let { relXml ->
            DocParsers.scan(String(relXml, Charsets.UTF_8), lower = false, onTag = { t ->
                if (t.name == "Relationship" && !t.closing) {
                    val id = t.attr("Id")
                    val target = t.attr("Target")
                    if (id != null && target != null) rels[id] = DocParsers.resolvePath("xl/", target)
                }
            }, onText = {})
        }

        // (nome, caminho) na ordem das abas
        val sheetRefs = ArrayList<Pair<String, String>>()
        DocParsers.scan(String(workbook, Charsets.UTF_8), lower = false, onTag = { t ->
            if (t.name == "sheet" && !t.closing) {
                val name = DocParsers.decodeEntities(t.attr("name").orEmpty())
                val path = t.attr("r:id")?.let { rels[it] }
                if (path != null) sheetRefs += name to path
            }
        }, onText = {})

        val shared = ArrayList<String>()
        files["xl/sharedStrings.xml"]?.let { parseSharedStrings(String(it, Charsets.UTF_8), shared) }
        val styles = files["xl/styles.xml"]?.let { parseStyles(String(it, Charsets.UTF_8)) } ?: Styles(emptyList(), emptyMap())

        val out = ArrayList<Sheet>()
        for ((name, path) in sheetRefs) {
            val xml = files[path] ?: continue
            out += finish(name, parseSheetXml(String(xml, Charsets.UTF_8), shared, styles))
        }
        return out
    }

    private fun parseSharedStrings(xml: String, into: MutableList<String>) {
        val cur = StringBuilder()
        var inT = false
        var inPhonetic = false
        DocParsers.scan(xml, lower = false, onTag = { t ->
            when (t.name) {
                "si" -> if (!t.closing) cur.setLength(0) else into += cur.toString()
                "t" -> inT = !t.closing && !t.selfClosing
                "rPh" -> inPhonetic = !t.closing && !t.selfClosing
            }
        }, onText = { s -> if (inT && !inPhonetic) cur.append(DocParsers.decodeEntities(s)) })
    }

    class Styles(val xfFormatIds: List<Int>, val customFormats: Map<Int, String>)

    private fun parseStyles(xml: String): Styles {
        val custom = HashMap<Int, String>()
        val xfs = ArrayList<Int>()
        var inCellXfs = false
        DocParsers.scan(xml, lower = false, onTag = { t ->
            when (t.name) {
                "numFmt" -> if (!t.closing) {
                    val id = t.attr("numFmtId")?.toIntOrNull()
                    val code = t.attr("formatCode")
                    if (id != null && code != null) custom[id] = DocParsers.decodeEntities(code)
                }
                "cellXfs" -> inCellXfs = !t.closing && !t.selfClosing
                "xf" -> if (inCellXfs && !t.closing) xfs += t.attr("numFmtId")?.toIntOrNull() ?: 0
            }
        }, onText = {})
        return Styles(xfs, custom)
    }

    private fun parseSheetXml(xml: String, shared: List<String>, styles: Styles): List<List<String>> {
        val rows = ArrayList<MutableList<String>>()
        var rowNo = -1
        var cellType = ""
        var cellStyle = 0
        var col = 0
        var cellOpen = false
        val value = StringBuilder()
        var inV = false
        var inIs = false
        var inT = false

        fun put(c: Int, text: String) {
            if (rowNo < 0 || rowNo >= MAX_ROWS + 1 || c < 0 || c >= MAX_COLS + 1) return
            while (rows.size <= rowNo) rows.add(ArrayList())
            val r = rows[rowNo]
            while (r.size <= c) r.add("")
            r[c] = text
        }

        DocParsers.scan(xml, lower = false, onTag = { t ->
            when (t.name) {
                "row" -> if (!t.closing) {
                    rowNo = (t.attr("r")?.toIntOrNull()?.minus(1)) ?: (rowNo + 1)
                    col = 0
                }
                "c" -> if (!t.closing) {
                    val ref = t.attr("r")
                    col = if (ref != null) colIndex(ref) else col
                    cellType = t.attr("t").orEmpty()
                    cellStyle = t.attr("s")?.toIntOrNull() ?: 0
                    value.setLength(0)
                    cellOpen = !t.selfClosing
                    if (t.selfClosing) col++
                } else if (cellOpen) {
                    val raw = value.toString()
                    put(col, cellText(cellType, raw, cellStyle, shared, styles))
                    cellOpen = false
                    col++
                }
                "v" -> inV = !t.closing && !t.selfClosing
                "is" -> inIs = !t.closing && !t.selfClosing
                "t" -> inT = !t.closing && !t.selfClosing
            }
        }, onText = { s ->
            if (cellOpen && (inV || (inIs && inT))) value.append(DocParsers.decodeEntities(s))
        })
        return rows
    }

    private fun cellText(type: String, raw: String, style: Int, shared: List<String>, styles: Styles): String = when (type) {
        "s" -> raw.trim().toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
        "str", "inlineStr", "e" -> raw
        "b" -> if (raw.trim() == "1") "VERDADEIRO" else "FALSO"
        else -> {
            val v = raw.trim()
            if (v.isEmpty()) "" else formatNumber(v, styles.xfFormatIds.getOrElse(style) { 0 }, styles.customFormats)
        }
    }

    // ---------- números, datas, % e moeda ----------

    private val builtInDates = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 45, 46, 47)
    private val builtInPercent = mapOf(9 to 0, 10 to 2)
    private val builtInDecimals = mapOf(1 to (0 to false), 2 to (2 to false), 3 to (0 to true), 4 to (2 to true))

    /** Troca o ponto decimal por vírgula e junta milhares com ponto, como a planilha em português mostra. */
    internal fun brNumber(value: BigDecimal, decimals: Int, thousands: Boolean): String {
        val s = value.setScale(decimals, RoundingMode.HALF_UP).toPlainString()
        val neg = s.startsWith("-")
        val body = if (neg) s.drop(1) else s
        val ip = body.substringBefore('.')
        val fp = if (body.contains('.')) body.substringAfter('.') else ""
        val grouped = if (thousands) ip.reversed().chunked(3).joinToString(".").reversed() else ip
        val out = if (fp.isEmpty()) grouped else "$grouped,$fp"
        return if (neg && out.any { it in '1'..'9' }) "-$out" else out
    }

    internal fun formatNumber(raw: String, formatId: Int, custom: Map<Int, String>): String {
        val dec = raw.toBigDecimalOrNull() ?: return raw
        val code = custom[formatId]
        // Datas e horas
        if (formatId in builtInDates || (code != null && isDateCode(code))) {
            return try { formatDate(dec.toDouble(), code, formatId) } catch (e: Exception) { raw }
        }
        if (code == null) {
            builtInPercent[formatId]?.let { return brNumber(dec.multiply(BigDecimal(100)), it, false) + "%" }
            builtInDecimals[formatId]?.let { (d, th) -> return brNumber(dec, d, th) }
        } else {
            val section = stripQuoted(code).substringBefore(';')
            val decimals = section.substringAfter('.', "").takeWhile { it == '0' || it == '#' || it == '?' }.length
            val thousands = section.contains("#,#") || section.contains("0,0")
            val currency = code.contains("R$") || code.contains("[\$R")
            if (section.contains('%')) return brNumber(dec.multiply(BigDecimal(100)), decimals, thousands) + "%"
            if (section.any { it == '0' || it == '#' }) {
                val text = brNumber(dec, decimals, thousands)
                return if (currency) "R$ $text" else text
            }
        }
        // Geral: até 15 algarismos, sem lixo de ponto flutuante.
        val rounded = dec.round(MathContext(15)).stripTrailingZeros()
        val text = if (rounded.scale() <= 0) rounded.toBigInteger().toString() else rounded.toPlainString()
        return text.replace('.', ',')
    }

    private fun stripQuoted(code: String): String {
        val sb = StringBuilder()
        var quote = false
        var bracket = false
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> quote = !quote
                quote -> {}
                c == '[' -> bracket = true
                c == ']' -> bracket = false
                bracket -> {}
                c == '\\' || c == '_' || c == '*' -> i++
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    private fun isDateCode(code: String): Boolean {
        val s = stripQuoted(code).substringBefore(';').lowercase()
        if (s == "general" || s.contains("0") || s.contains("#")) return false
        return s.any { it == 'y' || it == 'd' || it == 'h' || it == 's' }
    }

    private fun formatDate(serial: Double, code: String?, formatId: Int): String {
        val days = Math.floor(serial).toLong()
        val seconds = Math.round((serial - days) * 86400.0).toLong()
        val dt = LocalDateTime.of(LocalDate.of(1899, 12, 30).plusDays(days), java.time.LocalTime.MIDNIGHT).plusSeconds(seconds)
        val c = (code?.let { stripQuoted(it) } ?: "").lowercase()
        val hasDate = if (code == null) formatId != 18 && formatId != 19 && formatId != 20 && formatId != 21 else c.any { it == 'y' || it == 'd' }
        val hasTime = if (code == null) formatId in setOf(18, 19, 20, 21, 22, 45, 46, 47) else c.any { it == 'h' || it == 's' }
        val date = String.format(java.util.Locale.ROOT, "%02d/%02d/%04d", dt.dayOfMonth, dt.monthValue, dt.year)
        val time = String.format(java.util.Locale.ROOT, "%02d:%02d", dt.hour, dt.minute)
        return when {
            hasDate && hasTime -> "$date $time"
            hasTime -> time
            else -> date
        }
    }

    // ---------- ODS ----------

    fun ods(bytes: ByteArray): List<Sheet> {
        val files = try {
            DocParsers.zipEntries(bytes) { it == "content.xml" }
        } catch (e: Exception) {
            emptyMap()
        }
        val xml = files["content.xml"]?.let { String(it, Charsets.UTF_8) }
            ?: throw DocException("Este arquivo não parece um .ods válido.")

        val sheets = ArrayList<Sheet>()
        var tableDepth = 0
        var name = ""
        var rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        var rowRepeat = 1
        var inCell = false
        var cellRepeat = 1
        var cellValue: String? = null
        val cell = StringBuilder()
        var paragraphs = 0

        DocParsers.scan(xml, lower = false, onTag = { t ->
            when (t.name) {
                "table:table" -> if (!t.closing) {
                    tableDepth++
                    if (tableDepth == 1) {
                        name = DocParsers.decodeEntities(t.attr("table:name").orEmpty())
                        rows = ArrayList()
                    }
                } else {
                    if (tableDepth == 1) sheets += finish(name.ifEmpty { "Planilha ${sheets.size + 1}" }, rows)
                    tableDepth = maxOf(0, tableDepth - 1)
                }
                "table:table-row" -> if (tableDepth == 1) {
                    if (!t.closing) {
                        row = ArrayList()
                        rowRepeat = t.attr("table:number-rows-repeated")?.toIntOrNull() ?: 1
                        if (t.selfClosing) {
                            rows += row
                        }
                    } else {
                        val empty = row.all { it.isBlank() }
                        repeat(if (empty) minOf(rowRepeat, 1) else minOf(rowRepeat, 100)) { if (rows.size <= MAX_ROWS + 1) rows += ArrayList(row) }
                    }
                }
                "table:table-cell", "table:covered-table-cell" -> if (tableDepth == 1) {
                    if (!t.closing) {
                        cellRepeat = t.attr("table:number-columns-repeated")?.toIntOrNull() ?: 1
                        cellValue = t.attr("office:value") ?: t.attr("office:string-value")
                        if (cellValue == null && t.attr("office:value-type") == "boolean") cellValue = t.attr("office:boolean-value")
                        if (cellValue == null) cellValue = t.attr("office:date-value")
                        cell.setLength(0)
                        paragraphs = 0
                        if (t.selfClosing) {
                            addCell(row, cellRepeat, "")
                        } else {
                            inCell = true
                        }
                    } else if (inCell) {
                        val text = cell.toString().ifEmpty { cellValue.orEmpty() }
                        addCell(row, cellRepeat, text)
                        inCell = false
                    }
                }
                "text:p" -> if (inCell) {
                    if (!t.closing) {
                        if (paragraphs++ > 0 && cell.isNotEmpty()) cell.append(' ')
                    }
                }
                "text:s" -> if (inCell && !t.closing) cell.append(' ')
            }
        }, onText = { s -> if (inCell) cell.append(DocParsers.decodeEntities(s)) })
        return sheets
    }

    private fun addCell(row: MutableList<String>, repeat: Int, text: String) {
        val times = if (text.isBlank()) minOf(repeat, MAX_COLS) else minOf(repeat, 20)
        repeat(times) { if (row.size <= MAX_COLS + 1) row += text }
    }
}
