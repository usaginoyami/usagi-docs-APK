package com.usaginoyami.docs

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.usaginoyami.theme.LocalUsagiPalette
import com.usaginoyami.theme.UsagiChip
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usaginoyami.theme.UsagiColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** PdfRenderer só abre uma página por vez: o mutex serializa, e o cache evita renderizar de novo. */
private class PdfPages(val renderer: PdfRenderer, val pfd: ParcelFileDescriptor) {
    val count: Int = renderer.pageCount
    private val mutex = Mutex()
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(96L * 1024 * 1024).toInt(),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Proporção (altura/largura) da primeira página, usada como reserva de espaço enquanto as outras carregam. */
    var firstRatio: Float = 1.414f

    init {
        if (count > 0) {
            renderer.openPage(0).use { page -> firstRatio = page.height.toFloat() / page.width.coerceAtLeast(1) }
        }
    }

    suspend fun render(index: Int, widthPx: Int): Bitmap = withContext(Dispatchers.IO) {
        mutex.withLock {
            val key = "$index@$widthPx"
            cache.get(key) ?: renderer.openPage(index).use { page ->
                val h = (widthPx.toFloat() * page.height / page.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(AndroidColor.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                cache.put(key, bmp)
                bmp
            }
        }
    }

    fun close() {
        try {
            renderer.close()
            pfd.close()
        } catch (e: Exception) {
            // já fechado
        }
    }
}

private sealed interface PdfState {
    data object Loading : PdfState
    class Ready(val pages: PdfPages) : PdfState
    class Failed(val message: String) : PdfState
}

private val InvertColors = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** Texto de todas as páginas, para a busca. */
private sealed interface PdfIndex {
    data object Idle : PdfIndex
    class Working(val done: Int, val total: Int) : PdfIndex
    class Ready(val texts: List<String>) : PdfIndex
    class Unavailable(val message: String) : PdfIndex
}

private fun buildIndex(context: android.content.Context, uri: android.net.Uri, onProgress: (Int, Int) -> Unit): PdfIndex {
    return try {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > PdfText.MAX_BYTES) return PdfIndex.Unavailable("PDF grande demais para buscar.")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: return PdfIndex.Unavailable("Não consegui ler o texto deste PDF.")
        val pdf = PdfText.open(bytes)
        val texts = ArrayList<String>(pdf.pageCount)
        for (i in 0 until pdf.pageCount) {
            texts += pdf.pageText(i)
            if (i % 5 == 0) onProgress(i, pdf.pageCount)
        }
        if (texts.all { it.isBlank() }) {
            PdfIndex.Unavailable("Este PDF parece ser só imagem (escaneado): não há texto para buscar.")
        } else {
            PdfIndex.Ready(texts)
        }
    } catch (e: PdfTextException) {
        PdfIndex.Unavailable(if (e.message?.contains("senha") == true) "PDF com senha: a busca não funciona nele." else "Não consegui ler o texto deste PDF.")
    } catch (e: OutOfMemoryError) {
        PdfIndex.Unavailable("PDF grande demais para buscar.")
    } catch (e: Exception) {
        PdfIndex.Unavailable("Não consegui ler o texto deste PDF.")
    }
}

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 4f

/** Leitor de PDF: rola na vertical; zoom com pinça (ou − / +), com rolagem lateral; modo noturno; ir para página; lembra onde parou; busca. */
@Composable
fun PdfReader(doc: Opened.Pdf, progress: ProgressStore, onBack: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalUsagiPalette.current
    val scope = rememberCoroutineScope()
    var zoom by rememberSaveable { mutableStateOf(MIN_ZOOM) }
    var night by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var showGoto by remember { mutableStateOf(false) }
    var index by remember { mutableStateOf<PdfIndex>(PdfIndex.Idle) }
    var hits by remember { mutableStateOf<List<PdfHit>>(emptyList()) }
    var current by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }

    val state by produceState<PdfState>(PdfState.Loading, doc.uri) {
        value = withContext(Dispatchers.IO) {
            try {
                val pfd = context.contentResolver.openFileDescriptor(doc.uri, "r")
                    ?: return@withContext PdfState.Failed("Não consegui abrir o PDF.")
                try {
                    PdfState.Ready(PdfPages(PdfRenderer(pfd), pfd))
                } catch (e: SecurityException) {
                    pfd.close()
                    PdfState.Failed("Este PDF está protegido por senha. Ainda não consigo abrir PDFs com senha.")
                } catch (e: Exception) {
                    pfd.close()
                    PdfState.Failed("Este PDF está corrompido ou em um formato que o Android não abre.")
                }
            } catch (e: Exception) {
                PdfState.Failed("Não consegui abrir o PDF.")
            }
        }
    }
    DisposableEffect(state) {
        // Guarda o valor agora: no onDispose, "state" já pode ser outro.
        val ready = state as? PdfState.Ready
        onDispose { ready?.pages?.close() }
    }

    // O texto das páginas só é lido quando a pessoa abre a busca (em segundo plano).
    LaunchedEffect(searching) {
        if (searching) {
            focus.requestFocus()
            if (index is PdfIndex.Idle) {
                index = PdfIndex.Working(0, 0)
                index = withContext(Dispatchers.IO) { buildIndex(context, doc.uri) { done, total -> index = PdfIndex.Working(done, total) } }
            }
        }
    }
    LaunchedEffect(query, index) {
        val ready = index as? PdfIndex.Ready
        if (ready == null || query.isBlank()) {
            hits = emptyList()
        } else {
            delay(250)
            hits = withContext(Dispatchers.Default) { PdfSearch.find(ready.texts, query) }
            current = 0
        }
    }

    val listState = rememberLazyListState()
    val tint = UsagiColors.Silver
    LaunchedEffect(hits, current) {
        hits.getOrNull(current)?.let { listState.animateScrollToItem(it.page) }
    }

    Column(Modifier.fillMaxSize().background(UsagiColors.Background).statusBarsPadding().navigationBarsPadding()) {
        ReaderBar(doc.name, onBack, tint) {
            BarText("🔍", tint) { searching = !searching; if (!searching) query = "" }
            BarText("−", tint) { zoom = (zoom - 0.5f).coerceAtLeast(MIN_ZOOM) }
            BarText("+", tint) { zoom = (zoom + 0.5f).coerceAtMost(MAX_ZOOM) }
            BarText(if (night) "☀" else "🌙", tint) { night = !night }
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
                        if (query.isEmpty()) Text("Buscar no PDF", color = tint.copy(alpha = 0.5f), fontSize = 16.sp)
                        inner()
                    },
                )
                Text(
                    when {
                        query.isBlank() || index !is PdfIndex.Ready -> ""
                        hits.isEmpty() -> "0"
                        else -> "${current + 1}/${hits.size}"
                    },
                    color = tint.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                BarText("▲", tint) { if (hits.isNotEmpty()) current = (current - 1 + hits.size) % hits.size }
                BarText("▼", tint) { if (hits.isNotEmpty()) current = (current + 1) % hits.size }
            }
            val info = when (val ix = index) {
                is PdfIndex.Working -> if (ix.total > 0) "Lendo o texto do PDF… ${ix.done}/${ix.total}" else "Lendo o texto do PDF…"
                is PdfIndex.Unavailable -> ix.message
                is PdfIndex.Ready -> hits.getOrNull(current)?.let { "Pág. ${it.page + 1} (${it.count}×): ${it.snippet}" }
                    ?: if (query.isNotBlank()) "Nada encontrado." else "As páginas com a palavra aparecem pela ordem; use ▲ ▼."
                PdfIndex.Idle -> null
            }
            if (info != null) {
                Text(
                    info,
                    color = tint.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
            }
        }
        when (val s = state) {
            PdfState.Loading -> Hint("Abrindo PDF…")
            is PdfState.Failed -> Hint(s.message)
            is PdfState.Ready -> {
                val pages = s.pages
                if (pages.count == 0) {
                    Hint("Este PDF não tem páginas.")
                } else {
                    val uriKey = doc.uri.toString()
                    var restored by remember(uriKey) { mutableStateOf(false) }
                    // Volta para a página onde você parou.
                    LaunchedEffect(pages) {
                        progress.pageOf(uriKey)?.let { listState.scrollToItem(it.coerceIn(0, pages.count - 1)) }
                        restored = true
                    }
                    val firstVisible by remember { derivedStateOf { listState.firstVisibleItemIndex } }
                    LaunchedEffect(firstVisible, restored) {
                        if (restored) {
                            delay(700)
                            progress.save(uriKey, firstVisible)
                        }
                    }

                    BoxWithConstraints(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                // Pinça com dois dedos amplia; um dedo continua rolando.
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (event.changes.count { it.pressed } >= 2) {
                                            val change = event.calculateZoom()
                                            if (change != 1f) {
                                                zoom = (zoom * change).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            },
                    ) {
                        val density = LocalDensity.current
                        val pageWidth = maxWidth * zoom
                        // Só pede imagem nova quando o zoom muda de meio em meio passo; no meio do caminho, estica a atual.
                        val renderZoom = Math.round(zoom * 2f) / 2f
                        val renderPx = with(density) { (maxWidth * renderZoom).toPx() }.toInt().coerceIn(200, 2400)

                        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.width(pageWidth),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(pages.count) { index ->
                                    PdfPage(pages, index, renderPx, night)
                                }
                            }
                        }
                        Text(
                            "${firstVisible + 1} / ${pages.count} ▾",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xAA000000))
                                .clickable { showGoto = true }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                    if (showGoto) {
                        GotoDialog(
                            total = pages.count,
                            onDismiss = { showGoto = false },
                            onGo = { page ->
                                showGoto = false
                                scope.launch { listState.scrollToItem((page - 1).coerceIn(0, pages.count - 1)) }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GotoDialog(total: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    val palette = LocalUsagiPalette.current
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val number = text.toIntOrNull()
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(UsagiColors.Surface)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Ir para a página (1 a $total)", color = UsagiColors.Silver, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            BasicTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(6) },
                singleLine = true,
                textStyle = TextStyle(color = UsagiColors.Silver, fontSize = 22.sp),
                cursorBrush = SolidColor(palette.glow),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(UsagiColors.Background)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .focusRequester(focus),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UsagiChip("IR", { if (number != null && number in 1..total) onGo(number) })
                UsagiChip("CANCELAR", onDismiss)
            }
        }
    }
}

@Composable
private fun PdfPage(pages: PdfPages, index: Int, widthPx: Int, night: Boolean) {
    // A imagem anterior fica na tela até a nova (do zoom novo) ficar pronta: nada de piscar em branco.
    var bitmap by remember(index) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(index, widthPx) {
        val next = try {
            pages.render(index, widthPx)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (next != null) bitmap = next
    }
    val bmp = bitmap
    val ratio = if (bmp != null) bmp.width.toFloat() / bmp.height else 1f / pages.firstRatio
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).background(if (night) Color.Black else Color.White)) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Página ${index + 1}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                colorFilter = if (night) InvertColors else null,
            )
        }
    }
}
