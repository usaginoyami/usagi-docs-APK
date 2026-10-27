package com.usaginoyami.docs

import android.content.Context

data class PdfProgress(val uri: String, val page: Int)

/** Em que página de cada PDF você parou. Kotlin puro (testável). */
object ProgressLogic {
    const val MAX = 100

    /** O mais novo vai pro começo. Página 0 (início) apaga o registro: não há o que lembrar. */
    fun put(list: List<PdfProgress>, item: PdfProgress): List<PdfProgress> {
        val rest = list.filter { it.uri != item.uri }
        return (if (item.page <= 0) rest else listOf(item) + rest).take(MAX)
    }

    fun pageOf(list: List<PdfProgress>, uri: String): Int? = list.firstOrNull { it.uri == uri }?.page

    fun encode(list: List<PdfProgress>): String = list.joinToString("\n") { it.uri.replace('\t', ' ').replace('\n', ' ') + "\t" + it.page }

    fun decode(text: String): List<PdfProgress> = text.lines().mapNotNull { line ->
        val p = line.split('\t')
        val page = p.getOrNull(1)?.toIntOrNull()
        if (p.size != 2 || p[0].isBlank() || page == null) null else PdfProgress(p[0], page)
    }.take(MAX)
}

class ProgressStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("usagi_docs", Context.MODE_PRIVATE)

    fun pageOf(uri: String): Int? = ProgressLogic.pageOf(ProgressLogic.decode(prefs.getString("pdf_pages", "").orEmpty()), uri)

    fun save(uri: String, page: Int) {
        val next = ProgressLogic.put(ProgressLogic.decode(prefs.getString("pdf_pages", "").orEmpty()), PdfProgress(uri, page))
        prefs.edit().putString("pdf_pages", ProgressLogic.encode(next)).apply()
    }
}
