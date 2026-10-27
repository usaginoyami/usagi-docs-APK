package com.usaginoyami.docs

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class RecentDoc(val uri: String, val name: String, val kind: DocKind, val openedMs: Long)

/** Lista de recentes, em Kotlin puro (testável). */
object RecentLogic {
    const val MAX = 30

    /** O mais novo vai pro começo; o mesmo arquivo não aparece duas vezes. */
    fun push(list: List<RecentDoc>, item: RecentDoc): List<RecentDoc> =
        (listOf(item) + list.filter { it.uri != item.uri }).take(MAX)

    fun remove(list: List<RecentDoc>, uri: String): List<RecentDoc> = list.filter { it.uri != uri }

    fun encode(list: List<RecentDoc>): String =
        list.joinToString("\n") { listOf(it.uri, it.name, it.kind.name, it.openedMs.toString()).joinToString("\t") { f -> f.replace('\t', ' ').replace('\n', ' ') } }

    fun decode(text: String): List<RecentDoc> =
        text.lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 4) return@mapNotNull null
            val kind = DocKind.values().firstOrNull { it.name == p[2] } ?: return@mapNotNull null
            val time = p[3].toLongOrNull() ?: return@mapNotNull null
            if (p[0].isBlank()) null else RecentDoc(p[0], p[1], kind, time)
        }.take(MAX)
}

class RecentStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("usagi_docs", Context.MODE_PRIVATE)

    var items by mutableStateOf<List<RecentDoc>>(emptyList())
        private set

    init {
        items = RecentLogic.decode(prefs.getString("recents", "").orEmpty())
    }

    fun add(doc: RecentDoc) = save(RecentLogic.push(items, doc))

    fun remove(uri: String) = save(RecentLogic.remove(items, uri))

    fun clear() = save(emptyList())

    private fun save(next: List<RecentDoc>) {
        items = next
        prefs.edit().putString("recents", RecentLogic.encode(next)).apply()
    }
}

/** Documentos fixados na prateleira (guardados pelo caminho do arquivo). */
class FavoriteStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("usagi_docs", Context.MODE_PRIVATE)

    var items by mutableStateOf<Set<String>>(emptySet())
        private set

    init {
        items = prefs.getStringSet("favorites", emptySet()).orEmpty().toSet()
    }

    fun toggle(path: String) {
        val next = if (path in items) items - path else items + path
        items = next
        prefs.edit().putStringSet("favorites", next).apply()
    }
}
