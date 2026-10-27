package com.usaginoyami.docs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocParsersTest {

    @Test
    fun detectsKindsByNameThenMime() {
        assertEquals(DocKind.PDF, DocParsers.kindOf("a.PDF", null))
        assertEquals(DocKind.DOCX, DocParsers.kindOf("a.docx", null))
        assertEquals(DocKind.DOC, DocParsers.kindOf("a.doc", null))
        assertEquals(DocKind.SHEET, DocParsers.kindOf("a.csv", null))
        assertEquals(DocKind.TEXT, DocParsers.kindOf("a.json", null))
        assertEquals(DocKind.TEXT, DocParsers.kindOf("semextensao", "text/plain"))
        assertEquals(DocKind.UNKNOWN, DocParsers.kindOf("a.bin", "application/octet-stream"))
    }

    @Test
    fun decodesUtf8Utf16AndWindows1252() {
        assertEquals("ação", DocParsers.decodeText("ação".toByteArray(Charsets.UTF_8)))
        assertEquals("ação", DocParsers.decodeText("ação".toByteArray(charset("windows-1252"))))
        assertEquals("oi ç", DocParsers.decodeText(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "oi ç".toByteArray(Charsets.UTF_16LE)))
    }

    @Test
    fun htmlBecomesReadableText() {
        val text = DocParsers.extract(
            DocKind.HTML,
            "<html><head><title>x</title><style>p{}</style></head><body><h1>Oi</h1><p>A &amp; B</p><ul><li>um</li></ul></body></html>".toByteArray(),
            "a.html",
        )
        assertEquals("${HEADING_MARK}Oi\nA & B\n• um", text)
    }

    @Test
    fun rtfKeepsAccentsAndDropsControlWords() {
        val rtf = "{\\rtf1\\ansi{\\fonttbl{\\f0 Arial;}}\\pard Relat\\'f3rio \\u231?\\par segundo\\par}"
        assertEquals("Relatório ç\nsegundo", DocParsers.extract(DocKind.RTF, rtf.toByteArray(), "a.rtf"))
    }

    @Test
    fun markdownHeadings() {
        assertEquals("${HEADING_MARK}Oi\n\ntexto", DocParsers.extract(DocKind.TEXT, "# Oi\n\n\n\ntexto\n".toByteArray(), "a.md"))
    }

    @Test
    fun wordControlCharacters() {
        // campo HYPERLINK: some o código, fica o resultado; \u0007 duplo termina a linha da tabela
        val raw = "Veja \u0013 HYPERLINK \"x\" \u0014aqui\u0015.\r" + "a\u0007b\u0007\u0007"
        assertEquals("Veja aqui.\na | b\n", DocBinary.cleanWordText(raw))
    }

    @Test
    fun searchIgnoresAccentsAndCase() {
        val m = DocParsers.findMatches(listOf("Coração", "nada", "CORAÇÃO e coracao"), "coracao")
        assertEquals(3, m.size)
        assertEquals(10, m[2].start)
    }

    @Test
    fun recentsAreDeduplicatedAndLimited() {
        var list = emptyList<RecentDoc>()
        for (i in 0 until 40) list = RecentLogic.push(list, RecentDoc("u$i", "n$i", DocKind.PDF, i.toLong()))
        list = RecentLogic.push(list, RecentDoc("u35", "n35", DocKind.PDF, 99))
        assertEquals(RecentLogic.MAX, list.size)
        assertEquals("u35", list[0].uri)
        assertEquals(1, list.count { it.uri == "u35" })
        assertEquals(list, RecentLogic.decode(RecentLogic.encode(list)))
        assertTrue(RecentLogic.remove(list, "u35").none { it.uri == "u35" })
    }
}
