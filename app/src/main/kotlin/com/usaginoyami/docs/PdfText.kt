package com.usaginoyami.docs

import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.abs

class PdfTextException(message: String) : Exception(message)

/**
 * Leitor de texto de PDF em Kotlin puro (sem bibliotecas), para a busca do Usagi Docs.
 * Lê a estrutura do arquivo, acha as páginas, descomprime o conteúdo e junta os textos na ordem em que o PDF os escreve.
 * Não lê PDFs com senha nem imagens escaneadas (sem texto): nesses casos as páginas voltam vazias.
 */
class PdfText private constructor(private val data: ByteArray) {

    private class Obj(val value: Any?)

    private val objects = HashMap<Int, Obj>()
    private val trailers = ArrayList<Map<String, Any?>>()
    private val pages = ArrayList<Pair<Map<String, Any?>, Map<String, Any?>?>>() // página, recursos herdados
    private val fonts = IdentityHashMap<Any, FontInfo>()

    val pageCount: Int get() = pages.size

    init {
        scanObjects()
        expandObjectStreams()
        if (trailers.any { it.containsKey("Encrypt") } || objects.values.any { (it.value as? PStream)?.dict?.containsKey("Encrypt") == true }) {
            throw PdfTextException("PDF com senha")
        }
        collectPages()
        if (pages.isEmpty()) throw PdfTextException("Não achei as páginas do PDF")
    }

    // ---------- estrutura do arquivo ----------

    private fun isWsByte(b: Byte): Boolean = b.toInt().let { it == 0 || it == 9 || it == 10 || it == 12 || it == 13 || it == 32 }

    private fun matchesAt(pos: Int, word: String): Boolean {
        if (pos < 0 || pos + word.length > data.size) return false
        for (k in word.indices) if (data[pos + k].toInt() != word[k].code) return false
        return true
    }

    private fun indexOf(word: String, from: Int): Int {
        val first = word[0].code.toByte()
        var i = from
        val last = data.size - word.length
        while (i <= last) {
            if (data[i] == first && matchesAt(i, word)) return i
            i++
        }
        return -1
    }

    private fun scanObjects() {
        val n = data.size
        var i = 0
        while (i < n) {
            val b = data[i].toInt()
            if (b in 48..57 && (i == 0 || isWsByte(data[i - 1]) || data[i - 1].toInt() == '>'.code)) {
                val next = tryObject(i)
                if (next > i) { i = next; continue }
            } else if (b == 't'.code && matchesAt(i, "trailer")) {
                val lx = PdfLexer(data, i + 7)
                val o = lx.readObject()
                if (o is Map<*, *>) @Suppress("UNCHECKED_CAST") trailers.add(o as Map<String, Any?>)
                i = maxOf(i + 7, lx.pos)
                continue
            }
            i++
        }
    }

    /** Se em [at] começa "N G obj", lê o objeto e devolve a posição depois dele; senão devolve [at]. */
    private fun tryObject(at: Int): Int {
        var p = at
        val n = data.size
        var num = 0L
        val s1 = p
        while (p < n && data[p].toInt() in 48..57 && p - s1 < 10) { num = num * 10 + (data[p].toInt() - 48); p++ }
        if (p == s1 || p >= n || !isWsByte(data[p])) return at
        while (p < n && isWsByte(data[p])) p++
        val s2 = p
        while (p < n && data[p].toInt() in 48..57 && p - s2 < 6) p++
        if (p == s2 || p >= n || !isWsByte(data[p])) return at
        while (p < n && isWsByte(data[p])) p++
        if (!matchesAt(p, "obj")) return at
        p += 3
        if (num > Int.MAX_VALUE) return at

        val lx = PdfLexer(data, p)
        val value = lx.readObject()
        var after = lx.pos
        var result: Any? = if (value is PKeyword || value === PEof) null else value
        lx.skipWs()
        if (value is Map<*, *> && matchesAt(lx.pos, "stream")) {
            @Suppress("UNCHECKED_CAST") val dict = value as Map<String, Any?>
            var start = lx.pos + 6
            if (start < n && data[start].toInt() == 13 && start + 1 < n && data[start + 1].toInt() == 10) start += 2
            else if (start < n && (data[start].toInt() == 10 || data[start].toInt() == 13)) start += 1
            var length = (dict["Length"] as? Long)?.toInt() ?: -1
            var ok = false
            if (length >= 0 && start + length <= n) {
                var q = start + length
                while (q < n && isWsByte(data[q])) q++
                ok = matchesAt(q, "endstream")
            }
            if (!ok) {
                val e = indexOf("endstream", start)
                if (e < 0) {
                    length = n - start
                } else {
                    var end = e
                    if (end > start && data[end - 1].toInt() == 10) end--
                    if (end > start && data[end - 1].toInt() == 13) end--
                    length = end - start
                }
            }
            result = PStream(dict, start, length)
            val e = indexOf("endstream", start + maxOf(length, 0))
            after = if (e < 0) n else e + 9
        }
        objects[num.toInt()] = Obj(result)
        return maxOf(after, at + 1)
    }

    private fun expandObjectStreams() {
        val streams = objects.values.mapNotNull { it.value as? PStream }.filter { (it.dict["Type"] as? PName)?.v == "ObjStm" }
        for (s in streams) {
            val bytes = decode(s) ?: continue
            val count = (resolve(s.dict["N"]) as? Long)?.toInt() ?: continue
            val first = (resolve(s.dict["First"]) as? Long)?.toInt() ?: continue
            val head = PdfLexer(bytes)
            val entries = ArrayList<Pair<Int, Int>>()
            for (k in 0 until count) {
                val a = head.readObject(allowRefs = false)
                val b = head.readObject(allowRefs = false)
                if (a is Long && b is Long) entries += a.toInt() to b.toInt() else break
            }
            for ((num, off) in entries) {
                if (objects.containsKey(num)) continue
                val lx = PdfLexer(bytes, first + off)
                val v = lx.readObject()
                if (v !== PEof && v !is PKeyword) objects[num] = Obj(v)
            }
        }
    }

    private fun resolve(x: Any?): Any? {
        var cur = x
        var guard = 0
        while (cur is PRef && guard++ < 32) cur = objects[cur.num]?.value
        return cur
    }

    private fun dictOf(x: Any?): Map<String, Any?>? = when (val r = resolve(x)) {
        is PStream -> r.dict
        is Map<*, *> -> @Suppress("UNCHECKED_CAST") (r as Map<String, Any?>)
        else -> null
    }

    private fun asList(x: Any?): List<Any?>? = resolve(x) as? List<Any?>

    private fun collectPages() {
        // Raiz do documento: /Root de algum trailer ou de um fluxo XRef; senão, o objeto /Type /Catalog.
        var root: Map<String, Any?>? = null
        for (t in trailers.asReversed()) { root = dictOf(t["Root"]); if (root != null) break }
        if (root == null) {
            for (o in objects.values) {
                val v = o.value
                if (v is PStream && v.dict.containsKey("Root")) { root = dictOf(v.dict["Root"]); if (root != null) break }
            }
        }
        if (root == null) {
            root = objects.values.mapNotNull { dictOf(it.value) }.firstOrNull { (it["Type"] as? PName)?.v == "Catalog" }
        }
        val top = dictOf(root?.get("Pages"))
        val seen = IdentityHashMap<Any, Boolean>()
        fun walk(node: Map<String, Any?>, inherited: Map<String, Any?>?, depth: Int) {
            if (depth > 40 || seen.put(node, true) != null) return
            val res = dictOf(node["Resources"]) ?: inherited
            val kids = asList(node["Kids"])
            if (kids != null) {
                for (k in kids) dictOf(k)?.let { walk(it, res, depth + 1) }
            } else {
                pages += node to res
            }
        }
        if (top != null) walk(top, null, 0)
        if (pages.isEmpty()) {
            // Sem árvore de páginas legível: usa todos os objetos /Type /Page, na ordem do arquivo.
            for ((_, o) in objects.entries.sortedBy { it.key }) {
                val d = dictOf(o.value)
                if (d != null && (d["Type"] as? PName)?.v == "Page") pages += d to dictOf(d["Resources"])
            }
        }
    }

    // ---------- fluxos ----------

    private fun decode(s: PStream): ByteArray? {
        var bytes = data.copyOfRange(s.start, s.start + maxOf(0, minOf(s.length, data.size - s.start)))
        val filters = when (val f = resolve(s.dict["Filter"] ?: s.dict["F"])) {
            is PName -> listOf(f.v)
            is List<*> -> f.mapNotNull { (resolve(it) as? PName)?.v }
            else -> emptyList()
        }
        val parmsRaw = resolve(s.dict["DecodeParms"] ?: s.dict["DP"])
        val parms: List<Map<String, Any?>?> = when (parmsRaw) {
            is Map<*, *> -> listOf(dictOf(parmsRaw))
            is List<*> -> parmsRaw.map { dictOf(it) }
            else -> emptyList()
        }
        for ((i, f) in filters.withIndex()) {
            bytes = when (f) {
                "FlateDecode", "Fl" -> predict(inflate(bytes), parms.getOrNull(i))
                "ASCIIHexDecode", "AHx" -> asciiHex(bytes)
                "ASCII85Decode", "A85" -> ascii85(bytes)
                else -> return null
            }
        }
        return bytes
    }

    private fun inflate(src: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(src)
        val out = ByteArrayOutputStream(maxOf(1024, src.size * 3))
        val buf = ByteArray(32 * 1024)
        try {
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, n)
                if (out.size() > 150_000_000) break
            }
        } catch (e: DataFormatException) {
            // Fluxo cortado ou com lixo no fim: fica com o que deu para ler.
        } finally {
            inf.end()
        }
        return out.toByteArray()
    }

    private fun predict(bytes: ByteArray, parms: Map<String, Any?>?): ByteArray {
        val predictor = (resolve(parms?.get("Predictor")) as? Long)?.toInt() ?: 1
        if (predictor < 10) return bytes
        val columns = (resolve(parms?.get("Columns")) as? Long)?.toInt() ?: 1
        val colors = (resolve(parms?.get("Colors")) as? Long)?.toInt() ?: 1
        val bpc = (resolve(parms?.get("BitsPerComponent")) as? Long)?.toInt() ?: 8
        val bpp = maxOf(1, colors * bpc / 8)
        val rowLen = (columns * colors * bpc + 7) / 8
        val out = ByteArrayOutputStream(bytes.size)
        var prev = ByteArray(rowLen)
        var pos = 0
        while (pos + 1 + rowLen <= bytes.size + 0 && pos < bytes.size) {
            val type = bytes[pos].toInt()
            val row = bytes.copyOfRange(pos + 1, minOf(bytes.size, pos + 1 + rowLen)).copyOf(rowLen)
            for (x in 0 until rowLen) {
                val a = if (x >= bpp) row[x - bpp].toInt() and 0xFF else 0
                val b = prev[x].toInt() and 0xFF
                val c = if (x >= bpp) prev[x - bpp].toInt() and 0xFF else 0
                val v = row[x].toInt() and 0xFF
                row[x] = when (type) {
                    1 -> v + a
                    2 -> v + b
                    3 -> v + (a + b) / 2
                    4 -> {
                        val p = a + b - c
                        val pa = abs(p - a)
                        val pb = abs(p - b)
                        val pc = abs(p - c)
                        v + if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                    }
                    else -> v
                }.toByte()
            }
            out.write(row)
            prev = row
            pos += 1 + rowLen
        }
        return out.toByteArray()
    }

    private fun asciiHex(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var hi = -1
        for (b in src) {
            if (b.toInt() == '>'.code) break
            val v = Character.digit(b.toInt() and 0xFF, 16)
            if (v < 0) continue
            if (hi < 0) hi = v else { out.write(hi * 16 + v); hi = -1 }
        }
        if (hi >= 0) out.write(hi * 16)
        return out.toByteArray()
    }

    private fun ascii85(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val group = IntArray(5)
        var n = 0
        var i = 0
        if (src.size >= 2 && src[0].toInt() == '<'.code && src[1].toInt() == '~'.code) i = 2
        while (i < src.size) {
            val c = src[i++].toInt() and 0xFF
            if (c == '~'.code) break
            if (isWsByte(c.toByte())) continue
            if (c == 'z'.code && n == 0) { out.write(ByteArray(4)); continue }
            if (c < '!'.code || c > 'u'.code) continue
            group[n++] = c - '!'.code
            if (n == 5) {
                var v = 0L
                for (k in 0 until 5) v = v * 85 + group[k]
                for (k in 3 downTo 0) out.write(((v shr (8 * k)) and 0xFF).toInt())
                n = 0
            }
        }
        if (n > 1) {
            for (k in n until 5) group[k] = 84
            var v = 0L
            for (k in 0 until 5) v = v * 85 + group[k]
            for (k in 3 downTo (4 - (n - 1))) out.write(((v shr (8 * k)) and 0xFF).toInt())
        }
        return out.toByteArray()
    }

    // ---------- fontes ----------

    private fun fontInfo(fontDict: Map<String, Any?>): FontInfo = fonts.getOrPut(fontDict) {
        val subtype = (resolve(fontDict["Subtype"]) as? PName)?.v
        var toUni: Map<Int, String>? = null
        val width = intArrayOf(0)
        (resolve(fontDict["ToUnicode"]) as? PStream)?.let { s -> decode(s)?.let { toUni = FontInfo.parseToUnicode(it, width) } }
        if (subtype == "Type0") {
            val desc = dictOf(asList(fontDict["DescendantFonts"])?.firstOrNull())
            val dw = (resolve(desc?.get("DW")) as? Number)?.toDouble() ?: 1000.0
            val w = HashMap<Int, Double>()
            val arr = asList(desc?.get("W"))?.map { resolve(it) }
            if (arr != null) {
                var i = 0
                while (i < arr.size) {
                    val first = (arr[i] as? Number)?.toInt() ?: break
                    val second = arr.getOrNull(i + 1)
                    if (second is List<*>) {
                        for ((k, v) in second.withIndex()) (resolve(v) as? Number)?.let { w[first + k] = it.toDouble() }
                        i += 2
                    } else {
                        val last = (second as? Number)?.toInt() ?: break
                        val value = (resolve(arr.getOrNull(i + 2)) as? Number)?.toDouble() ?: break
                        if (last - first <= 70000) for (c in first..last) w[c] = value
                        i += 3
                    }
                }
            }
            FontInfo(twoByte = width[0] != 1, toUnicode = toUni, simple = null, width = { c -> w[c] ?: dw })
        } else {
            var base: String? = null
            var diffs: List<Any?>? = null
            when (val enc = resolve(fontDict["Encoding"])) {
                is PName -> base = enc.v
                is Map<*, *> -> {
                    @Suppress("UNCHECKED_CAST") val e = enc as Map<String, Any?>
                    base = (resolve(e["BaseEncoding"]) as? PName)?.v
                    diffs = asList(e["Differences"])?.map { resolve(it) }
                }
            }
            val first = (resolve(fontDict["FirstChar"]) as? Number)?.toInt() ?: 0
            val widths = asList(fontDict["Widths"])?.map { (resolve(it) as? Number)?.toDouble() ?: 0.0 }
            val missing = (resolve(dictOf(fontDict["FontDescriptor"])?.get("MissingWidth")) as? Number)?.toDouble() ?: 500.0
            FontInfo(
                twoByte = false,
                toUnicode = toUni,
                simple = FontInfo.simpleTable(base, diffs),
                width = { c -> if (widths != null && c - first in widths.indices) widths[c - first] else missing },
            )
        }
    }

    // ---------- conteúdo da página ----------

    private val pageCache = HashMap<Int, String>()

    /** Texto da página [index] (0 = primeira). Vazio se a página não tem texto legível. */
    fun pageText(index: Int): String {
        if (index !in pages.indices) return ""
        return pageCache.getOrPut(index) {
            try {
                extract(pages[index])
            } catch (e: Exception) {
                ""
            } catch (e: StackOverflowError) {
                ""
            }
        }
    }

    private fun extract(page: Pair<Map<String, Any?>, Map<String, Any?>?>): String {
        val (dict, resources) = page
        val contents = when (val c = resolve(dict["Contents"])) {
            is PStream -> listOf(c)
            is List<*> -> c.mapNotNull { resolve(it) as? PStream }
            else -> emptyList()
        }
        val interp = Interp()
        val joined = ByteArrayOutputStream()
        for (s in contents) {
            decode(s)?.let { joined.write(it); joined.write(10) }
        }
        interp.run(joined.toByteArray(), resources, 0)
        return clean(interp.out.toString())
    }

    private fun clean(raw: String): String {
        val text = raw.replace("ﬀ", "ff").replace("ﬁ", "fi").replace("ﬂ", "fl").replace("ﬃ", "ffi").replace("ﬄ", "ffl")
            .replace(' ', ' ').replace("\u0000", "")
        val lines = text.split('\n').map { it.replace(Regex("[ \t]+"), " ").trim() }
        val out = ArrayList<String>()
        for (l in lines) if (l.isNotEmpty() || (out.isNotEmpty() && out.last().isNotEmpty())) out += l
        return out.joinToString("\n").trim()
    }

    private inner class Interp {
        val out = StringBuilder()
        private var font: FontInfo? = null
        private var fontSize = 1.0
        private var leading = 0.0
        private var scaleX = 1.0
        private var scaleY = 1.0
        private var lineX = 0.0
        private var lineY = 0.0
        private var penX = 0.0
        private var lastEndX = Double.NaN
        private var lastY = Double.NaN
        private var moved = true
        private var charSpace = 0.0
        private var wordSpace = 0.0
        private var hScale = 1.0
        private val saved = ArrayList<Triple<FontInfo?, Double, Double>>()

        private fun num(x: Any?): Double = (x as? Number)?.toDouble() ?: 0.0

        private fun tolerance(): Double = maxOf(1.0, abs(fontSize * (if (scaleY != 0.0) scaleY else scaleX)) * 0.3)

        private fun beforeShow() {
            if (out.isEmpty()) { lastY = lineY; moved = false; return }
            if (!lastY.isNaN() && abs(lineY - lastY) > tolerance()) {
                if (out.last() != '\n') out.append('\n')
            } else if (moved && out.last() != ' ' && out.last() != '\n') {
                // Mesma linha, texto começando noutro ponto: só é espaço se sobrou um vão de verdade entre as palavras.
                val gap = penX - lastEndX
                val em = abs(fontSize * scaleX)
                if (lastEndX.isNaN() || gap > em * 0.12) out.append(' ')
            }
            lastY = lineY
            moved = false
        }

        private fun show(s: PStr) {
            val f = font ?: return
            beforeShow()
            f.decode(s.b, out)
            penX += f.measure(s.b, wordSpace, charSpace, fontSize) * hScale * scaleX
            lastEndX = penX
        }

        private fun place(x: Double, y: Double) {
            lineX = x
            lineY = y
            penX = x
            moved = true
        }

        fun run(content: ByteArray, resources: Map<String, Any?>?, depth: Int) {
            if (depth > 6) return
            val lx = PdfLexer(content)
            val args = ArrayList<Any?>()
            while (true) {
                val o = lx.readObject(allowRefs = false)
                if (o === PEof) break
                if (o !is PKeyword) {
                    args += o
                    if (args.size > 200) args.removeAt(0)
                    continue
                }
                when (o.v) {
                    "BI" -> lx.skipInlineImage()
                    "BT" -> { place(0.0, 0.0); scaleX = 1.0; scaleY = 1.0 }
                    "ET" -> {}
                    "q" -> saved += Triple(font, fontSize, leading)
                    "Q" -> if (saved.isNotEmpty()) saved.removeAt(saved.lastIndex).let { font = it.first; fontSize = it.second; leading = it.third }
                    "Tf" -> if (args.size >= 2) {
                        val name = (args[args.size - 2] as? PName)?.v
                        fontSize = num(args.last())
                        val fontDict = name?.let { dictOf(dictOf(resources?.get("Font"))?.get(it)) }
                        if (fontDict != null) font = fontInfo(fontDict)
                    }
                    "TL" -> if (args.isNotEmpty()) leading = num(args.last())
                    "Tc" -> if (args.isNotEmpty()) charSpace = num(args.last())
                    "Tw" -> if (args.isNotEmpty()) wordSpace = num(args.last())
                    "Tz" -> if (args.isNotEmpty()) hScale = num(args.last()) / 100.0
                    "Td" -> if (args.size >= 2) place(lineX + num(args[args.size - 2]) * scaleX, lineY + num(args.last()) * scaleY)
                    "TD" -> if (args.size >= 2) {
                        leading = -num(args.last())
                        place(lineX + num(args[args.size - 2]) * scaleX, lineY + num(args.last()) * scaleY)
                    }
                    "Tm" -> if (args.size >= 6) {
                        val a = num(args[args.size - 6])
                        val d = num(args[args.size - 3])
                        scaleX = if (a != 0.0) a else 1.0
                        scaleY = if (d != 0.0) d else scaleX
                        place(num(args[args.size - 2]), num(args.last()))
                    }
                    "T*" -> place(lineX, lineY - leading * scaleY)
                    "Tj" -> (args.lastOrNull() as? PStr)?.let { show(it) }
                    "'" -> { place(lineX, lineY - leading * scaleY); (args.lastOrNull() as? PStr)?.let { show(it) } }
                    "\"" -> { place(lineX, lineY - leading * scaleY); (args.lastOrNull() as? PStr)?.let { show(it) } }
                    "TJ" -> (args.lastOrNull() as? List<*>)?.let { arr ->
                        for (e in arr) {
                            when (e) {
                                is PStr -> show(e)
                                is Number -> {
                                    val k = e.toDouble()
                                    penX -= k / 1000.0 * fontSize * hScale * scaleX
                                    if (k < -200 && out.isNotEmpty() && out.last() != ' ' && out.last() != '\n') out.append(' ')
                                }
                            }
                        }
                    }
                    "Do" -> {
                        val name = (args.lastOrNull() as? PName)?.v
                        val x = name?.let { resolve(dictOf(resources?.get("XObject"))?.get(it)) } as? PStream
                        if (x != null && (resolve(x.dict["Subtype"]) as? PName)?.v == "Form") {
                            val bytes = decode(x)
                            if (bytes != null) {
                                val saveFont = font
                                val saveSize = fontSize
                                run(bytes, dictOf(x.dict["Resources"]) ?: resources, depth + 1)
                                font = saveFont
                                fontSize = saveSize
                            }
                        }
                    }
                }
                args.clear()
            }
        }
    }

    companion object {
        const val MAX_BYTES = 80_000_000

        /** Abre o PDF para ler o texto. Lança [PdfTextException] se tiver senha, for grande demais ou não for PDF. */
        fun open(bytes: ByteArray): PdfText {
            if (bytes.size > MAX_BYTES) throw PdfTextException("Arquivo grande demais para buscar")
            return PdfText(bytes)
        }
    }
}

/** Resultado da busca: página (0 = primeira), quantas vezes aparece nela e um trecho em volta da primeira. */
class PdfHit(val page: Int, val count: Int, val snippet: String)

object PdfSearch {
    /** Procura [query] (sem diferenciar maiúscula nem acento) em [pageTexts]. */
    fun find(pageTexts: List<String>, query: String, limit: Int = 500): List<PdfHit> {
        val q = DocParsers.fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<PdfHit>()
        for ((i, raw) in pageTexts.withIndex()) {
            if (raw.isEmpty()) continue
            val folded = DocParsers.fold(raw)
            var at = folded.indexOf(q)
            if (at < 0) continue
            var count = 0
            var from = at
            while (from >= 0) {
                count++
                from = folded.indexOf(q, from + q.length)
            }
            val start = maxOf(0, at - 35)
            val end = minOf(raw.length, at + q.length + 55)
            val snippet = (if (start > 0) "…" else "") + raw.substring(start, end).replace('\n', ' ') + (if (end < raw.length) "…" else "")
            hits += PdfHit(i, count, snippet)
            if (hits.size >= limit) break
        }
        return hits
    }
}
