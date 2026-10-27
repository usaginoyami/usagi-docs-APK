package com.usaginoyami.docs

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usaginoyami.theme.LocalUsagiPalette
import com.usaginoyami.theme.UsagiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val PaperBg = Color(0xFFF4EEDC)
private val PaperFg = Color(0xFF222222)

/** Leitor de texto: tamanho da letra, modo papel/escuro, busca e seleção para copiar. */
@Composable
fun TextReader(doc: Opened.Text, onBack: () -> Unit) {
    val palette = LocalUsagiPalette.current
    var fontSp by rememberSaveable { mutableIntStateOf(17) }
    var paper by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var current by remember { mutableIntStateOf(0) }
    var matches by remember { mutableStateOf<List<DocParsers.Match>>(emptyList()) }
    val listState = rememberLazyListState()
    val focus = remember { FocusRequester() }

    val bg = if (paper) PaperBg else UsagiColors.Background
    val fg = if (paper) PaperFg else UsagiColors.Silver
    val lower = doc.name.lowercase()
    val mono = doc.kind == DocKind.TEXT &&
        !(lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".markdown") || lower.endsWith(".srt") || lower.endsWith(".vtt"))

    LaunchedEffect(query, doc) {
        if (query.isBlank()) {
            matches = emptyList()
        } else {
            delay(250)
            matches = withContext(Dispatchers.Default) { DocParsers.findMatches(doc.lines.map { if (it.startsWith(IMAGE_MARK)) "" else it }, query) }
            current = 0
        }
    }
    LaunchedEffect(matches, current) {
        matches.getOrNull(current)?.let { listState.animateScrollToItem(it.line) }
    }
    LaunchedEffect(searching) { if (searching) focus.requestFocus() }
    val byLine = remember(matches) { matches.withIndex().groupBy { it.value.line } }

    // Faixa escura em volta (status e navegação), leitura no meio.
    Column(Modifier.fillMaxSize().background(UsagiColors.Background).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize().background(bg)) {
            ReaderBar(doc.name, onBack, fg) {
                BarText("🔍", fg) { searching = !searching; if (!searching) query = "" }
                BarText("A−", fg) { fontSp = (fontSp - 2).coerceAtLeast(11) }
                BarText("A+", fg) { fontSp = (fontSp + 2).coerceAtMost(34) }
                BarText(if (paper) "🌙" else "☀", fg) { paper = !paper }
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
                        textStyle = TextStyle(color = fg, fontSize = 16.sp),
                        cursorBrush = SolidColor(palette.glow),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (paper) Color(0x14000000) else UsagiColors.Surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .focusRequester(focus),
                        decorationBox = { inner ->
                            if (query.isEmpty()) Text("Buscar no documento", color = fg.copy(alpha = 0.5f), fontSize = 16.sp)
                            inner()
                        },
                    )
                    Text(
                        if (query.isBlank()) "" else if (matches.isEmpty()) "0" else "${current + 1}/${matches.size}",
                        color = fg.copy(alpha = 0.7f),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    BarText("▲", fg) { if (matches.isNotEmpty()) current = (current - 1 + matches.size) % matches.size }
                    BarText("▼", fg) { if (matches.isNotEmpty()) current = (current + 1) % matches.size }
                }
            }
            if (doc.note != null) {
                Text(
                    doc.note,
                    color = fg.copy(alpha = 0.55f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
            SelectionContainer(Modifier.weight(1f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
                ) {
                    itemsIndexed(doc.lines) { index, raw ->
                        if (raw.startsWith(IMAGE_MARK)) {
                            val data = raw.substring(1).trim().toIntOrNull()?.let { doc.images.getOrNull(it) }
                            if (data != null) InlineImage(data)
                            return@itemsIndexed
                        }
                        LineText(
                            raw = raw,
                            fontSp = fontSp,
                            fg = fg,
                            mono = mono,
                            hits = byLine[index],
                            current = current,
                            hitBg = if (paper) Color(0xFFFFE08A) else palette.accent.copy(alpha = 0.45f),
                            currentBg = palette.glow,
                        )
                    }
                }
            }
        }
    }
}

/** Imagem do documento, reduzida na leitura para não estourar a memória. */
@Composable
private fun InlineImage(data: ByteArray) {
    val bmp by produceState<ImageBitmap?>(null, data) {
        value = withContext(Dispatchers.Default) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
                BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        }
    }
    bmp?.let {
        Image(
            bitmap = it,
            contentDescription = "Imagem do documento",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
    }
}

@Composable
private fun LineText(
    raw: String,
    fontSp: Int,
    fg: Color,
    mono: Boolean,
    hits: List<IndexedValue<DocParsers.Match>>?,
    current: Int,
    hitBg: Color,
    currentBg: Color,
) {
    val heading = raw.startsWith(HEADING_MARK)
    val text = if (heading) raw.substring(1) else raw
    if (text.isEmpty()) {
        Spacer(Modifier.height((fontSp * 0.8f).dp))
        return
    }
    val shift = if (heading) 1 else 0
    val annotated = if (hits == null) {
        AnnotatedString(text)
    } else {
        buildAnnotatedString {
            append(text)
            for ((i, m) in hits) {
                val s = (m.start - shift).coerceAtLeast(0)
                val e = (s + m.length).coerceAtMost(text.length)
                if (s < e) {
                    addStyle(
                        SpanStyle(background = if (i == current) currentBg else hitBg, color = if (i == current) Color.White else fg),
                        s,
                        e,
                    )
                }
            }
        }
    }
    val size = if (heading) fontSp * 1.3f else fontSp.toFloat()
    Text(
        annotated,
        color = fg,
        fontSize = size.sp,
        lineHeight = (size * 1.45f).sp,
        fontWeight = if (heading) FontWeight.Bold else FontWeight.Normal,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        modifier = Modifier.padding(top = if (heading) 12.dp else 0.dp, bottom = if (heading) 2.dp else 0.dp),
    )
}
