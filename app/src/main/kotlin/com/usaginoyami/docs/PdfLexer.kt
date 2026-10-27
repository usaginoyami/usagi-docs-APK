package com.usaginoyami.docs

/** Peças básicas de um PDF, usadas pelo leitor de texto ([PdfText]). */
internal class PName(val v: String)
internal class PStr(val b: ByteArray)
internal class PRef(val num: Int, val gen: Int)
internal class PKeyword(val v: String)
internal class PStream(val dict: Map<String, Any?>, val start: Int, val length: Int)
internal object PEof

/** Leitor de objetos PDF (números, nomes, textos, listas, dicionários) e de operadores de conteúdo. */
internal class PdfLexer(val d: ByteArray, var pos: Int = 0, val end: Int = d.size) {

    private fun isWs(c: Int) = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
    private fun isDelim(c: Int) = c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code || c == '['.code ||
        c == ']'.code || c == '{'.code || c == '}'.code || c == '/'.code || c == '%'.code

    fun skipWs() {
        while (pos < end) {
            val c = d[pos].toInt() and 0xFF
            if (isWs(c)) {
                pos++
            } else if (c == '%'.code) {
                while (pos < end && d[pos].toInt() != 10 && d[pos].toInt() != 13) pos++
            } else {
                break
            }
        }
    }

    /** Próximo objeto; [PEof] no fim; operadores e fechamentos (] >>) voltam como [PKeyword]. */
    fun readObject(allowRefs: Boolean = true, depth: Int = 0): Any? {
        skipWs()
        if (pos >= end) return PEof
        if (depth > 40) { pos = end; return PEof }
        val c = d[pos].toInt() and 0xFF
        when (c) {
            '<'.code -> {
                if (pos + 1 < end && d[pos + 1].toInt() == '<'.code) {
                    pos += 2
                    return readDict(allowRefs, depth)
                }
                return readHex()
            }
            '('.code -> return readLiteral()
            '['.code -> {
                pos++
                val list = ArrayList<Any?>()
                while (true) {
                    val o = readObject(allowRefs, depth + 1)
                    if (o === PEof) break
                    if (o is PKeyword) {
                        if (o.v == "]") break
                        continue
                    }
                    list += o
                }
                return list
            }
            ']'.code -> { pos++; return PKeyword("]") }
            '>'.code -> {
                if (pos + 1 < end && d[pos + 1].toInt() == '>'.code) { pos += 2; return PKeyword(">>") }
                pos++
                return PKeyword(">")
            }
            '{'.code, '}'.code, ')'.code -> { pos++; return PKeyword(c.toChar().toString()) }
            '/'.code -> { pos++; return PName(readName()) }
        }
        val start = pos
        while (pos < end) {
            val b = d[pos].toInt() and 0xFF
            if (isWs(b) || isDelim(b)) break
            pos++
        }
        if (pos == start) { pos++; return PKeyword("?") }
        val token = String(d, start, pos - start, Charsets.ISO_8859_1)
        val first = token[0]
        if (first.isDigit() || first == '+' || first == '-' || first == '.') {
            val number = parseNumber(token)
            if (number != null) {
                if (allowRefs && number is Long && number >= 0 && token.all { it.isDigit() }) {
                    val save = pos
                    val ref = tryRef(number)
                    if (ref != null) return ref
                    pos = save
                }
                return number
            }
        }
        return when (token) {
            "true" -> true
            "false" -> false
            "null" -> null
            else -> PKeyword(token)
        }
    }

    private fun parseNumber(t: String): Any? {
        t.toLongOrNull()?.let { return it }
        // "--5" e "1.2.3" aparecem em PDFs ruins: usa o que for número.
        return t.toDoubleOrNull() ?: t.replace("--", "-").toDoubleOrNull()
    }

    private fun tryRef(num: Long): PRef? {
        skipWs()
        val s = pos
        while (pos < end && d[pos].toInt() in 48..57) pos++
        if (pos == s || pos - s > 6) return null
        val gen = String(d, s, pos - s, Charsets.ISO_8859_1).toInt()
        skipWs()
        if (pos < end && d[pos].toInt() == 'R'.code) {
            val after = if (pos + 1 < end) d[pos + 1].toInt() and 0xFF else 32
            if (isWs(after) || isDelim(after)) {
                pos++
                if (num > Int.MAX_VALUE) return null
                return PRef(num.toInt(), gen)
            }
        }
        return null
    }

    private fun readDict(allowRefs: Boolean, depth: Int): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        while (true) {
            val key = readObject(allowRefs, depth + 1)
            if (key === PEof) break
            if (key is PKeyword) {
                if (key.v == ">>") break
                continue
            }
            if (key !is PName) continue
            val value = readObject(allowRefs, depth + 1)
            if (value === PEof) break
            if (value is PKeyword) {
                if (value.v == ">>") { map[key.v] = null; break }
                map[key.v] = null
                continue
            }
            map[key.v] = value
        }
        return map
    }

    private fun readName(): String {
        val sb = StringBuilder()
        while (pos < end) {
            val b = d[pos].toInt() and 0xFF
            if (isWs(b) || isDelim(b)) break
            if (b == '#'.code && pos + 2 < end) {
                val v = String(d, pos + 1, 2, Charsets.ISO_8859_1).toIntOrNull(16)
                if (v != null) { sb.append(v.toChar()); pos += 3; continue }
            }
            sb.append(b.toChar())
            pos++
        }
        return sb.toString()
    }

    private fun readHex(): PStr {
        pos++
        val out = java.io.ByteArrayOutputStream()
        var hi = -1
        while (pos < end) {
            val b = d[pos++].toInt() and 0xFF
            if (b == '>'.code) break
            val v = Character.digit(b, 16)
            if (v < 0) continue
            if (hi < 0) hi = v else { out.write(hi * 16 + v); hi = -1 }
        }
        if (hi >= 0) out.write(hi * 16)
        return PStr(out.toByteArray())
    }

    private fun readLiteral(): PStr {
        pos++
        val out = java.io.ByteArrayOutputStream()
        var depth = 1
        while (pos < end) {
            val b = d[pos++].toInt() and 0xFF
            when (b) {
                '('.code -> { depth++; out.write(b) }
                ')'.code -> { depth--; if (depth == 0) return PStr(out.toByteArray()); out.write(b) }
                '\\'.code -> {
                    if (pos >= end) break
                    val e = d[pos++].toInt() and 0xFF
                    when (e) {
                        'n'.code -> out.write(10)
                        'r'.code -> out.write(13)
                        't'.code -> out.write(9)
                        'b'.code -> out.write(8)
                        'f'.code -> out.write(12)
                        13 -> if (pos < end && d[pos].toInt() == 10) pos++
                        10 -> {}
                        in '0'.code..'7'.code -> {
                            var v = e - '0'.code
                            var n = 1
                            while (n < 3 && pos < end && d[pos].toInt() in '0'.code..'7'.code) {
                                v = v * 8 + (d[pos].toInt() - '0'.code)
                                pos++
                                n++
                            }
                            out.write(v and 0xFF)
                        }
                        else -> out.write(e)
                    }
                }
                else -> out.write(b)
            }
        }
        return PStr(out.toByteArray())
    }

    /** Depois do operador BI: pula os dados da imagem embutida até o EI. */
    fun skipInlineImage() {
        // Procura "ID" + espaço, depois "EI" cercado de espaço.
        var i = pos
        while (i + 2 < end && !(d[i].toInt() == 'I'.code && d[i + 1].toInt() == 'D'.code && isWs(d[i + 2].toInt() and 0xFF))) i++
        i += 3
        while (i + 1 < end) {
            if (d[i].toInt() == 'E'.code && d[i + 1].toInt() == 'I'.code &&
                (i == 0 || isWs(d[i - 1].toInt() and 0xFF)) && (i + 2 >= end || isWs(d[i + 2].toInt() and 0xFF))
            ) {
                pos = i + 2
                return
            }
            i++
        }
        pos = end
    }
}
