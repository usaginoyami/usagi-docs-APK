package com.usaginoyami.docs

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usaginoyami.theme.LocalUsagiPalette
import com.usaginoyami.theme.UsagiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private class CellHit(val row: Int, val col: Int)

/** Leitor de planilhas: abas, tabela com rolagem nos dois sentidos, busca, tamanho da letra e toque para copiar. */
@Composable
fun SheetReader(doc: Opened.Table, onBack: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalUsagiPalette.current
    val tint = UsagiColors.Silver
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var fontSp by rememberSaveable { mutableIntStateOf(14) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var current by remember { mutableIntStateOf(0) }
    var hits by remember { mutableStateOf<List<CellHit>>(emptyList()) }
    val focus = remember { FocusRequester() }
    val sheet = doc.sheets.getOrNull(tab.coerceIn(0, (doc.sheets.size - 1).coerceAtLeast(0)))

    Column(Modifier.fillMaxSize().background(UsagiColors.Background).statusBarsPadding().navigationBarsPadding()) {
        ReaderBar(doc.name, onBack, tint) {
            BarText("🔍", tint) { searching = !searching; if (!searching) query = "" }
            BarText("A−", tint) { fontSp = (fontSp - 2).coerceAtLeast(9) }
            BarText("A+", tint) { fontSp = (fontSp + 2).coerceAtMost(26) }
        }
        if (doc.sheets.size > 1) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                doc.sheets.forEachIndexed { i, s ->
                    Text(
                        s.name,
                        color = if (i == tab) Color.White else tint.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                        fontWeight = if (i == tab) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (i == tab) palette.accent else UsagiColors.Surface)
                            .clickable { tab = i; current = 0 }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        if (searching) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = tint, fontSize = 16.sp),
                    cursorBrush = SolidColor(palette.glow),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(UsagiColors.Surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .focusRequester(focus),
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text("Buscar nesta aba", color = tint.copy(alpha = 0.5f), fontSize = 16.sp)
                        inner()
                    },
                )
                Text(
                    if (query.isBlank()) "" else if (hits.isEmpty()) "0" else "${current + 1}/${hits.size}",
                    color = tint.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                BarText("▲", tint) { if (hits.isNotEmpty()) current = (current - 1 + hits.size) % hits.size }
                BarText("▼", tint) { if (hits.isNotEmpty()) current = (current + 1) % hits.size }
            }
        }
        if (doc.note != null) {
            Text(doc.note, color = tint.copy(alpha = 0.55f), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
        }
        if (sheet == null || sheet.rows.isEmpty()) {
            Hint("Planilha vazia.")
            return@Column
        }

        val listState = rememberLazyListState()
        val hScroll = rememberScrollState()
        val density = LocalDensity.current

        // Largura de cada coluna, pelo maior texto das primeiras linhas.
        val widths: List<Dp> = remember(sheet, fontSp) {
            val chars = IntArray(sheet.columns)
            for (r in sheet.rows.take(300)) for ((c, v) in r.withIndex()) chars[c] = maxOf(chars[c], v.length)
            chars.map { (it.coerceIn(3, 32) * fontSp * 0.62f + 20f).dp }
        }
        val numberWidth = (fontSp * 3.2f).dp

        LaunchedEffect(query, sheet) {
            if (query.isBlank()) {
                hits = emptyList()
            } else {
                delay(250)
                hits = withContext(Dispatchers.Default) {
                    val q = DocParsers.fold(query)
                    val found = ArrayList<CellHit>()
                    loop@ for ((r, row) in sheet.rows.withIndex()) {
                        for ((c, v) in row.withIndex()) {
                            if (v.isNotEmpty() && DocParsers.fold(v).contains(q)) {
                                found += CellHit(r, c)
                                if (found.size >= 2000) break@loop
                            }
                        }
                    }
                    found
                }
                current = 0
            }
        }
        LaunchedEffect(searching) { if (searching) focus.requestFocus() }
        LaunchedEffect(hits, current) {
            hits.getOrNull(current)?.let { hit ->
                listState.animateScrollToItem(hit.row)
                val left = with(density) { widths.take(hit.col).fold(0.dp) { a, b -> a + b }.roundToPx() }
                hScroll.animateScrollTo(left)
            }
        }
        val hitSet = remember(hits) { hits.mapIndexed { i, h -> (h.row.toLong() shl 20 or h.col.toLong()) to i }.toMap() }

        Box(Modifier.fillMaxSize().horizontalScroll(hScroll)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxHeight().width(numberWidth + widths.fold(0.dp) { a, b -> a + b } + 12.dp)) {
                itemsIndexed(sheet.rows) { r, row ->
                    val header = r == 0
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (header) palette.accent.copy(alpha = 0.35f) else if (r % 2 == 0) Color(0x14FFFFFF) else Color.Transparent),
                    ) {
                        Text(
                            "${r + 1}",
                            color = tint.copy(alpha = 0.45f),
                            fontSize = (fontSp - 2).sp,
                            maxLines = 1,
                            modifier = Modifier.width(numberWidth).padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                        for (c in 0 until sheet.columns) {
                            val value = row.getOrElse(c) { "" }
                            val hitIndex = hitSet[(r.toLong() shl 20) or c.toLong()]
                            Text(
                                value,
                                color = if (hitIndex == current && hitIndex != null) Color.White else tint,
                                fontSize = fontSp.sp,
                                fontWeight = if (header) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .width(widths[c])
                                    .background(
                                        when {
                                            hitIndex == null -> Color.Transparent
                                            hitIndex == current -> palette.glow
                                            else -> palette.accent.copy(alpha = 0.45f)
                                        },
                                    )
                                    .clickable(enabled = value.isNotEmpty()) {
                                        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("célula", value))
                                        Toast.makeText(context, "Copiado", Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
