package com.usaginoyami.docs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ShelfTest {

    private fun file(root: File, path: String, bytes: Int = 10, modified: Long = 1000) {
        val f = File(root, path)
        f.parentFile.mkdirs()
        f.writeBytes(ByteArray(bytes) { 1 })
        f.setLastModified(modified)
    }

    @Test
    fun classifiesByExtension() {
        assertEquals(ShelfTab.PDF, Shelf.tabOf("a.PDF"))
        assertEquals(ShelfTab.TEXT, Shelf.tabOf("a.docx"))
        assertEquals(ShelfTab.SHEET, Shelf.tabOf("a.csv"))
        assertEquals(ShelfTab.BOOK, Shelf.tabOf("a.epub"))
        assertNull(Shelf.tabOf("a.jpg"))
        assertNull(Shelf.tabOf(".oculto.pdf"))
        assertNull(Shelf.tabOf("~\$temp.docx"))
        assertNull(Shelf.tabOf("semextensao"))
    }

    @Test
    fun scanFindsSortsAndSkips() {
        val root = Files.createTempDirectory("shelf").toFile()
        try {
            file(root, "Download/velho.pdf", modified = 1_000_000)
            file(root, "Documents/novo.docx", modified = 9_000_000)
            file(root, "Download/planilha.xlsx", modified = 5_000_000)
            file(root, "Android/data/app/segredo.pdf")
            file(root, ".trash/lixo.pdf")
            file(root, "Download/vazio.pdf", bytes = 0)
            file(root, "Download/foto.jpg")
            val docs = Shelf.scan(root)
            assertEquals(listOf("novo.docx", "planilha.xlsx", "velho.pdf"), docs.map { it.name })
            assertEquals(listOf("velho.pdf"), Shelf.filter(docs, ShelfTab.PDF).map { it.name })
            assertEquals(3, Shelf.filter(docs, ShelfTab.ALL).size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sizeLabels() {
        assertEquals("500 B", Shelf.sizeLabel(500))
        assertEquals("2 KB", Shelf.sizeLabel(2048))
        assertEquals("1.5 MB", Shelf.sizeLabel(1_572_864))
    }
}
