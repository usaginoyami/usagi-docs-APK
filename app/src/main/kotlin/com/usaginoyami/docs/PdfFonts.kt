package com.usaginoyami.docs

import java.nio.charset.Charset
import java.text.Normalizer

/** Nomes de glifos do PDF ("aacute", "ccedilla", "uni00E7"...) para texto. */
internal object GlyphNames {
    private val simple = mapOf(
        "space" to " ", "exclam" to "!", "quotedbl" to "\"", "numbersign" to "#", "dollar" to "$", "percent" to "%",
        "ampersand" to "&", "quotesingle" to "'", "parenleft" to "(", "parenright" to ")", "asterisk" to "*", "plus" to "+",
        "comma" to ",", "hyphen" to "-", "minus" to "-", "period" to ".", "slash" to "/", "colon" to ":", "semicolon" to ";",
        "less" to "<", "equal" to "=", "greater" to ">", "question" to "?", "at" to "@", "bracketleft" to "[",
        "backslash" to "\\", "bracketright" to "]", "asciicircum" to "^", "underscore" to "_", "grave" to "`",
        "braceleft" to "{", "bar" to "|", "braceright" to "}", "asciitilde" to "~",
        "zero" to "0", "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6",
        "seven" to "7", "eight" to "8", "nine" to "9",
        "bullet" to "•", "endash" to "–", "emdash" to "—", "quoteleft" to "‘", "quoteright" to "’", "quotedblleft" to "“",
        "quotedblright" to "”", "quotesinglbase" to "‚", "quotedblbase" to "„", "guillemotleft" to "«",
        "guillemotright" to "»", "guilsinglleft" to "‹", "guilsinglright" to "›", "ellipsis" to "…", "copyright" to "©",
        "registered" to "®", "trademark" to "™", "degree" to "°", "section" to "§", "paragraph" to "¶", "Euro" to "€",
        "sterling" to "£", "yen" to "¥", "cent" to "¢", "currency" to "¤", "multiply" to "×", "divide" to "÷",
        "plusminus" to "±", "onequarter" to "¼", "onehalf" to "½", "threequarters" to "¾", "ordfeminine" to "ª",
        "ordmasculine" to "º", "exclamdown" to "¡", "questiondown" to "¿", "germandbls" to "ß", "ae" to "æ", "AE" to "Æ",
        "oe" to "œ", "OE" to "Œ", "oslash" to "ø", "Oslash" to "Ø", "eth" to "ð", "Eth" to "Ð", "thorn" to "þ",
        "Thorn" to "Þ", "dotlessi" to "ı", "fi" to "fi", "fl" to "fl", "ff" to "ff", "ffi" to "ffi", "ffl" to "ffl",
        "periodcentered" to "·", "mu" to "µ", "nbspace" to " ", "nonbreakingspace" to " ", "sfthyphen" to "-",
        "fraction" to "/", "dagger" to "†", "daggerdbl" to "‡", "perthousand" to "‰", "florin" to "ƒ",
        "logicalnot" to "¬", "brokenbar" to "¦", "macron" to "¯", "acute" to "´", "dieresis" to "¨", "cedilla" to "¸",
        "twosuperior" to "²", "threesuperior" to "³", "onesuperior" to "¹",
    )

    private val accents = mapOf(
        "grave" to '̀', "acute" to '́', "circumflex" to '̂', "tilde" to '̃', "dieresis" to '̈',
        "ring" to '̊', "cedilla" to '̧', "caron" to '̌', "macron" to '̄', "breve" to '̆',
        "ogonek" to '̨', "dotaccent" to '̇', "hungarumlaut" to '̋',
    )

    fun toUnicode(name: String): String? {
        simple[name]?.let { return it }
        if (name.length == 1) return name
        if (name.startsWith("uni") && name.length >= 7) {
            val cp = name.substring(3, 7).toIntOrNull(16)
            if (cp != null) return String(Character.toChars(cp))
        }
        if (name.startsWith("u") && name.length in 5..7) {
            val cp = name.substring(1).toIntOrNull(16)
            if (cp != null && cp in 1..0x10FFFF) return String(Character.toChars(cp))
        }
        // "aacute" = a + acute, "Ccedilla" = C + cedilla...
        for ((accent, mark) in accents) {
            if (name.length == accent.length + 1 && name.endsWith(accent) && name[0].isLetter()) {
                return Normalizer.normalize(name[0].toString() + mark, Normalizer.Form.NFC)
            }
        }
        // Variações com sufixo: "a.alt", "f_i"
        val dot = name.indexOf('.')
        if (dot > 0) return toUnicode(name.substring(0, dot))
        if (name.contains('_')) {
            val parts = name.split('_').map { toUnicode(it) }
            if (parts.all { it != null }) return parts.joinToString("")
        }
        return null
    }
}

/** Como converter os bytes de um texto do PDF em letras, para uma fonte. */
internal class FontInfo(
    val twoByte: Boolean,
    private val toUnicode: Map<Int, String>?,
    private val simple: Array<String?>?,
    /** Largura de cada código, em milésimos do tamanho da fonte. */
    private val width: (Int) -> Double = { 500.0 },
) {
    /** Largura do texto em milésimos de tamanho de fonte, e quantos caracteres tem (para espaçamento Tc/Tw). */
    fun measure(bytes: ByteArray, wordSpacing: Double, charSpacing: Double, fontSize: Double): Double {
        var total = 0.0
        if (twoByte) {
            var i = 0
            while (i + 1 < bytes.size) {
                val code = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
                total += width(code) / 1000.0 * fontSize + charSpacing
                i += 2
            }
        } else {
            for (b in bytes) {
                val code = b.toInt() and 0xFF
                total += width(code) / 1000.0 * fontSize + charSpacing + (if (code == 32) wordSpacing else 0.0)
            }
        }
        return total
    }

    fun decode(bytes: ByteArray, out: StringBuilder) {
        if (twoByte) {
            var i = 0
            while (i + 1 < bytes.size) {
                val code = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
                toUnicode?.get(code)?.let { out.append(it) }
                i += 2
            }
        } else {
            for (b in bytes) {
                val code = b.toInt() and 0xFF
                val s = toUnicode?.get(code) ?: simple?.get(code)
                if (s != null) out.append(s) else if (code in 32..126) out.append(code.toChar()) else if (code >= 160) out.append(cp1252(code))
            }
        }
    }

    private fun cp1252(code: Int): String = String(byteArrayOf(code.toByte()), CP1252)

    companion object {
        val CP1252: Charset = Charset.forName("windows-1252")

        /** Tabela de 256 posições para uma fonte simples a partir de /Encoding. */
        fun simpleTable(baseName: String?, differences: List<Any?>?): Array<String?> {
            val t = arrayOfNulls<String>(256)
            for (c in 32..126) t[c] = c.toChar().toString()
            if (baseName != "StandardEncoding") {
                for (c in 128..255) t[c] = String(byteArrayOf(c.toByte()), CP1252).takeIf { it != "�" }
            }
            if (differences != null) {
                var code = 0
                for (item in differences) {
                    when (item) {
                        is Long -> code = item.toInt()
                        is Double -> code = item.toInt()
                        is PName -> {
                            if (code in 0..255) GlyphNames.toUnicode(item.v)?.let { t[code] = it }
                            code++
                        }
                    }
                }
            }
            return t
        }

        /** Lê um CMap "ToUnicode": pares <código> <texto> e faixas. [widthOut] recebe 1 ou 2 (bytes por código). */
        fun parseToUnicode(data: ByteArray, widthOut: IntArray): Map<Int, String> {
            val map = HashMap<Int, String>()
            val lx = PdfLexer(data)
            val stack = ArrayList<Any?>()
            var mode = ""
            fun text(s: PStr): String {
                val b = s.b
                return if (b.size >= 2) String(b, Charsets.UTF_16BE) else if (b.size == 1) (b[0].toInt() and 0xFF).toChar().toString() else ""
            }
            fun code(s: PStr): Int {
                var v = 0
                for (x in s.b) v = (v shl 8) or (x.toInt() and 0xFF)
                return v
            }
            while (true) {
                val o = lx.readObject(allowRefs = false)
                if (o === PEof) break
                if (o is PKeyword) {
                    when (o.v) {
                        "beginbfchar" -> { mode = "char"; stack.clear() }
                        "beginbfrange" -> { mode = "range"; stack.clear() }
                        "begincodespacerange" -> { mode = "space"; stack.clear() }
                        "endbfchar", "endbfrange", "endcodespacerange" -> { mode = ""; stack.clear() }
                    }
                    continue
                }
                when (mode) {
                    "char" -> {
                        stack += o
                        if (stack.size == 2) {
                            val a = stack[0]
                            val b = stack[1]
                            if (a is PStr && b is PStr) map[code(a)] = text(b)
                            stack.clear()
                        }
                    }
                    "range" -> {
                        stack += o
                        if (stack.size == 3) {
                            val lo = stack[0]
                            val hi = stack[1]
                            val dst = stack[2]
                            if (lo is PStr && hi is PStr) {
                                val a = code(lo)
                                val z = minOf(code(hi), a + 0xFFFF)
                                if (dst is PStr) {
                                    val base = text(dst)
                                    if (base.isNotEmpty()) {
                                        val head = base.dropLast(1)
                                        val last = base.last().code
                                        for (c in a..z) map[c] = head + (last + (c - a)).toChar()
                                    }
                                } else if (dst is List<*>) {
                                    for ((i, e) in dst.withIndex()) if (e is PStr && a + i <= z) map[a + i] = text(e)
                                }
                            }
                            stack.clear()
                        }
                    }
                    "space" -> {
                        if (o is PStr && o.b.isNotEmpty()) widthOut[0] = maxOf(widthOut[0], o.b.size)
                    }
                }
            }
            return map
        }
    }
}
