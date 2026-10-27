package com.usaginoyami.docs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocFormatsTest {

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun s(text: String) = text.toByteArray(Charsets.UTF_8)

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
    private val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9, 9)

    // ---------- planilhas ----------

    @Test fun csvHandlesQuotesAndDelimiters() {
        val rows = SheetParsers.csv("nome;valor;obs\n\"Silva; João\";1,5;\"linha1\nlinha2\"\nAna;2,25;\"aspas \"\"x\"\"\"\n")
        assertEquals(3, rows.size)
        assertEquals(listOf("Silva; João", "1,5", "linha1\nlinha2"), rows[1])
        assertEquals("aspas \"x\"", rows[2][2])
        assertEquals('\t', SheetParsers.detectDelimiter("a\tb\tc\n1\t2\t3\n"))
        assertEquals(',', SheetParsers.detectDelimiter("só uma coluna\nsem separador\n"))
    }

    @Test fun xlsxSharedStringsDatesPercentAndDecimals() {
        val serial = ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), LocalDate.of(2026, 10, 16))
        val xlsx = zip(
            "xl/workbook.xml" to s("""<workbook xmlns:r="x"><sheets><sheet name="Vendas &amp; Cia" sheetId="1" r:id="rId1"/></sheets></workbook>"""),
            "xl/_rels/workbook.xml.rels" to s("""<Relationships><Relationship Id="rId1" Type="t" Target="worksheets/sheet1.xml"/></Relationships>"""),
            "xl/sharedStrings.xml" to s("""<sst><si><t>Produto</t></si><si><r><t>Café </t></r><r><t>ação</t></r></si></sst>"""),
            "xl/styles.xml" to s(
                """<styleSheet><numFmts count="1"><numFmt numFmtId="164" formatCode="&quot;R$&quot; #,##0.00"/></numFmts>
                <cellXfs count="4"><xf numFmtId="0"/><xf numFmtId="14"/><xf numFmtId="9"/><xf numFmtId="164"/></cellXfs></styleSheet>""",
            ),
            "xl/worksheets/sheet1.xml" to s(
                """<worksheet><sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1"><v>0.30000000000000004</v></c></row>
                <row r="2"><c r="A2" t="s"><v>1</v></c><c r="C2" s="1"><v>$serial</v></c><c r="D2" s="2"><v>0.15</v></c><c r="E2" s="3"><v>1234.5</v></c><c r="F2" t="b"><v>1</v></c></row>
                <row r="4"><c r="B4" t="inlineStr"><is><t>fim</t></is></c></row>
                </sheetData></worksheet>""",
            ),
        )
        val sheets = SheetParsers.xlsx(xlsx)
        assertEquals(1, sheets.size)
        assertEquals("Vendas & Cia", sheets[0].name)
        val rows = sheets[0].rows
        assertEquals(listOf("Produto", "0,3"), rows[0])
        assertEquals(listOf("Café ação", "", "16/10/2026", "15%", "R$ 1.234,50", "VERDADEIRO"), rows[1])
        assertEquals(listOf("", "fim"), rows[3])
        assertEquals(4, rows.size)
    }

    @Test fun odsRepeatsAndEmptyTrailingCells() {
        val content = """<office:document-content><office:body><office:spreadsheet>
            <table:table table:name="Aba1">
              <table:table-row><table:table-cell office:value-type="string"><text:p>Nome</text:p></table:table-cell>
                <table:table-cell office:value-type="float" office:value="3"><text:p>3,00</text:p></table:table-cell>
                <table:table-cell table:number-columns-repeated="1000"/></table:table-row>
              <table:table-row table:number-rows-repeated="1000000"><table:table-cell table:number-columns-repeated="1024"/></table:table-row>
            </table:table></office:spreadsheet></office:body></office:document-content>"""
        val sheets = SheetParsers.ods(zip("content.xml" to s(content)))
        assertEquals("Aba1", sheets[0].name)
        assertEquals(listOf(listOf("Nome", "3,00")), sheets[0].rows)
        assertEquals(false, sheets[0].truncated)
    }

    // ---------- imagens e EPUB ----------

    @Test fun imageSinkOnlyKeepsSupportedImages() {
        val sink = ImageSink()
        assertEquals(0, sink.add(png))
        assertEquals(0, sink.add(png)) // a mesma imagem não entra duas vezes
        assertEquals(1, sink.add(jpg))
        assertEquals(null, sink.add(byteArrayOf(1, 2, 3, 4)))
    }

    @Test fun docxImagesAppearWhereTheyAre() {
        val doc = """<w:document xmlns:w="w" xmlns:r="r" xmlns:a="a"><w:body>
            <w:p><w:r><w:t>Antes</w:t></w:r></w:p>
            <w:p><w:r><w:drawing><a:blip r:embed="rId5"/></w:drawing></w:r></w:p>
            <w:p><w:r><w:t>Depois</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>x</w:t></w:r><w:r><w:drawing><a:blip r:embed="rId6"/></w:drawing></w:r></w:p></w:tc></w:tr></w:tbl>
            </w:body></w:document>"""
        val rels = """<Relationships><Relationship Id="rId5" Target="media/a.png"/><Relationship Id="rId6" Target="media/b.jpg"/></Relationships>"""
        val bytes = zip("word/document.xml" to s(doc), "word/_rels/document.xml.rels" to s(rels), "word/media/a.png" to png, "word/media/b.jpg" to jpg)
        val rich = DocParsers.extractRich(DocKind.DOCX, bytes, "a.docx")
        assertEquals("Antes\n${IMAGE_MARK}0\nDepois\nx\n\n${IMAGE_MARK}1", rich.text)
        assertEquals(2, rich.images.size)
        // Sem pedir imagens, o texto sai limpo como antes.
        assertEquals("Antes\n\nDepois\nx", DocParsers.extract(DocKind.DOCX, bytes, "a.docx").replace("\n\n\n", "\n\n"))
    }

    @Test fun odtImages() {
        val content = """<office:document-content xmlns:xlink="x"><office:body><office:text>
            <text:p>Foto:</text:p>
            <text:p><draw:frame><draw:image xlink:href="Pictures/p1.png"/></draw:frame></text:p>
            <text:p>Fim</text:p></office:text></office:body></office:document-content>"""
        val rich = DocParsers.extractRich(DocKind.ODT, zip("content.xml" to s(content), "Pictures/p1.png" to png), "a.odt")
        assertEquals("Foto:\n${IMAGE_MARK}0\nFim", rich.text)
        assertEquals(1, rich.images.size)
    }

    @Test fun epubFollowsSpineAndResolvesImages() {
        val container = """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>"""
        val opf = """<package><metadata><dc:title>Livro</dc:title></metadata><manifest>
            <item id="b" href="text/b.xhtml"/><item id="a" href="text/a.xhtml"/></manifest>
            <spine><itemref idref="a"/><itemref idref="b"/></spine></package>"""
        val a = """<html><body><h1>Um</h1><p>Texto A</p><img src="../img/x.png"/></body></html>"""
        val b = """<html><body><h1>Dois</h1><p>Texto B</p></body></html>"""
        val bytes = zip(
            "META-INF/container.xml" to s(container), "OEBPS/content.opf" to s(opf),
            "OEBPS/text/a.xhtml" to s(a), "OEBPS/text/b.xhtml" to s(b), "OEBPS/img/x.png" to png,
        )
        val rich = DocParsers.extractRich(DocKind.EPUB, bytes, "a.epub")
        assertEquals("${HEADING_MARK}Livro\n\n${HEADING_MARK}Um\nTexto A\n${IMAGE_MARK}0\n\n${HEADING_MARK}Dois\nTexto B", rich.text)
        assertEquals(1, rich.images.size)
    }

    @Test fun kindsForNewFormats() {
        assertEquals(DocKind.SHEET, DocParsers.kindOf("a.xlsx", null))
        assertEquals(DocKind.SHEET, DocParsers.kindOf("a.csv", null))
        assertEquals(DocKind.SHEET, DocParsers.kindOf("sem", "text/csv"))
        assertEquals(DocKind.EPUB, DocParsers.kindOf("livro.epub", null))
    }

    // ---------- PDF ----------

    private fun pdf(content: ByteArray, streamDict: String = "", font: String = HELVETICA, extra: String = ""): ByteArray {
        val out = ByteArrayOutputStream()
        fun w(t: String) = out.write(t.toByteArray(Charsets.ISO_8859_1))
        w("%PDF-1.4\n")
        w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        w("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n")
        w("3 0 obj\n<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n")
        w("4 0 obj\n$font\nendobj\n")
        w("5 0 obj\n<< /Length ${content.size} $streamDict >>\nstream\n")
        out.write(content)
        w("\nendstream\nendobj\n")
        w(extra)
        return out.toByteArray()
    }

    private fun pdfText(content: String, font: String = HELVETICA, extra: String = "") =
        PdfText.open(pdf(content.toByteArray(Charsets.ISO_8859_1), font = font, extra = extra)).pageText(0)

    @Test fun pdfPlainTextWithAccentsAndLines() {
        val t = pdfText("BT /F1 12 Tf 50 700 Td (Relat\\363rio de cora\\347\\343o) Tj 0 -14 Td (segunda linha) Tj ET")
        assertEquals("Relatório de coração\nsegunda linha", t)
    }

    @Test fun pdfKerningNumbersAndSpaces() {
        assertEquals("Olá mundo", pdfText("BT /F1 12 Tf 50 700 Td [(Ol) -20 (\\341) -400 (mundo)] TJ ET"))
    }

    @Test fun pdfMovesOnSameLineUseGlyphWidths() {
        val font = "<< /Type /Font /Subtype /Type1 /BaseFont /X /Encoding /WinAnsiEncoding /FirstChar 32 /LastChar 126 /Widths [" +
            List(95) { "500" }.joinToString(" ") + "] >>"
        // "V" mede 6 (500 × 12 / 1000). Começar o resto 6,5 adiante é a mesma palavra; 12 adiante é outra.
        assertEquals("Você", pdfText("BT /F1 12 Tf 50 700 Td (V) Tj 6.5 0 Td (oc\\352) Tj ET", font))
        assertEquals("V oc", pdfText("BT /F1 12 Tf 50 700 Td (V) Tj 12 0 Td (oc) Tj ET", font))
    }

    @Test fun pdfCompressedContentAndType0ToUnicode() {
        val content = "BT /F1 12 Tf 50 700 Td <0001000200030004> Tj 0 -14 Td <001000110012> Tj ET".toByteArray()
        val deflated = ByteArrayOutputStream()
        val d = Deflater()
        d.setInput(content)
        d.finish()
        val buf = ByteArray(1024)
        while (!d.finished()) deflated.write(buf, 0, d.deflate(buf))
        val cmap = "/CIDInit /ProcSet findresource begin 12 dict begin begincmap\n" +
            "1 begincodespacerange <0000> <FFFF> endcodespacerange\n" +
            "4 beginbfchar <0001> <0063> <0002> <006F> <0003> <00E7> <0004> <00E3> endbfchar\n" +
            "1 beginbfrange <0010> <0012> <0041> endbfrange endcmap"
        val font = "<< /Type /Font /Subtype /Type0 /BaseFont /X /Encoding /Identity-H /ToUnicode 6 0 R " +
            "/DescendantFonts [<< /Type /Font /Subtype /CIDFontType2 /DW 600 >>] >>"
        val extra = "6 0 obj\n<< /Length ${cmap.length} >>\nstream\n$cmap\nendstream\nendobj\n"
        val t = PdfText.open(pdf(deflated.toByteArray(), "/Filter /FlateDecode", font, extra)).pageText(0)
        assertEquals("coçã\nABC", t)
    }

    @Test fun pdfWithObjectStream() {
        // Catálogo, páginas e página moram dentro de um fluxo de objetos (como nos PDFs modernos).
        val o1 = "<< /Type /Catalog /Pages 2 0 R >>"
        val o2 = "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"
        val o3 = "<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>"
        val bodies = listOf(o1, o2, o3)
        var off = 0
        val header = StringBuilder()
        for ((i, b) in bodies.withIndex()) { header.append("${i + 1} $off "); off += b.length + 1 }
        val stream = header.toString() + bodies.joinToString("\n")
        val content = "BT /F1 12 Tf 50 700 Td (no object stream) Tj ET"
        val file = "%PDF-1.5\n" +
            "6 0 obj\n<< /Type /ObjStm /N 3 /First ${header.length} /Length ${stream.length} >>\nstream\n$stream\nendstream\nendobj\n" +
            "4 0 obj\n$HELVETICA\nendobj\n" +
            "5 0 obj\n<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n"
        val pdf = PdfText.open(file.toByteArray(Charsets.ISO_8859_1))
        assertEquals(1, pdf.pageCount)
        assertEquals("no object stream", pdf.pageText(0))
    }

    @Test fun pdfGarbageFailsCleanly() {
        for (bytes in listOf(ByteArray(0), "isto não é um pdf".toByteArray(), ByteArray(5000) { (it * 31).toByte() }, "%PDF-1.4\n1 0 obj\n<< /Type /Catalog".toByteArray())) {
            try {
                PdfText.open(bytes)
                fail("esperava PdfTextException")
            } catch (e: PdfTextException) {
                // ok
            }
        }
    }

    @Test fun pdfSearchIgnoresAccentsAndCountsPerPage() {
        val pages = listOf("O Coração bate", "nada aqui", "CORAÇÃO e coracao, de novo o coração")
        val hits = PdfSearch.find(pages, "coracao")
        assertEquals(listOf(0, 2), hits.map { it.page })
        assertEquals(listOf(1, 3), hits.map { it.count })
        assertTrue(hits[0].snippet.contains("Coração"))
        assertEquals(emptyList<PdfHit>(), PdfSearch.find(pages, "   "))
    }

    // ---------- onde parou ----------

    @Test fun pdfProgressKeepsNewestAndLimits() {
        var list = emptyList<PdfProgress>()
        for (i in 0 until 150) list = ProgressLogic.put(list, PdfProgress("u$i", i))
        list = ProgressLogic.put(list, PdfProgress("u100", 7))
        assertEquals(ProgressLogic.MAX, list.size)
        assertEquals(7, ProgressLogic.pageOf(list, "u100"))
        assertEquals(null, ProgressLogic.pageOf(list, "u0"))
        assertEquals(list, ProgressLogic.decode(ProgressLogic.encode(list)))
        // Página 0 não precisa ser guardada: apaga o registro.
        assertEquals(null, ProgressLogic.pageOf(ProgressLogic.put(list, PdfProgress("u100", 0)), "u100"))
    }

    private companion object {
        const val HELVETICA = "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"
    }
}
