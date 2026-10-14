package com.usaginoyami.docs

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Image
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

private val ZoomSteps = listOf(1f, 1.5f, 2f, 3f)

/** Leitor de PDF: rola na vertical, zoom em passos (com rolagem lateral), modo noturno (cores invertidas). */
@Composable
fun PdfReader(doc: Opened.Pdf, onBack: () -> Unit) {
    val context = LocalContext.current
    var zoomIndex by rememberSaveable { mutableIntStateOf(0) }
    var night by rememberSaveable { mutableStateOf(false) }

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

    val listState = rememberLazyListState()
    val tint = UsagiColors.Silver

    Column(Modifier.fillMaxSize().background(UsagiColors.Background).statusBarsPadding().navigationBarsPadding()) {
        ReaderBar(doc.name, onBack, tint) {
            BarText("−", tint) { zoomIndex = (zoomIndex - 1).coerceAtLeast(0) }
            BarText("+", tint) { zoomIndex = (zoomIndex + 1).coerceAtMost(ZoomSteps.lastIndex) }
            BarText(if (night) "☀" else "🌙", tint) { night = !night }
        }
        when (val s = state) {
            PdfState.Loading -> Hint("Abrindo PDF…")
            is PdfState.Failed -> Hint(s.message)
            is PdfState.Ready -> {
                val pages = s.pages
                if (pages.count == 0) {
                    Hint("Este PDF não tem páginas.")
                } else {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val density = LocalDensity.current
                        val zoom = ZoomSteps[zoomIndex]
                        val pageWidth = maxWidth * zoom
                        val renderPx = with(density) { pageWidth.toPx() }.toInt().coerceIn(200, 2400)
                        val firstVisible by remember { derivedStateOf { listState.firstVisibleItemIndex } }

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
                            "${firstVisible + 1} / ${pages.count}",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xAA000000))
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPage(pages: PdfPages, index: Int, widthPx: Int, night: Boolean) {
    var bitmap by remember(index, widthPx) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(index, widthPx) {
        bitmap = try {
            pages.render(index, widthPx)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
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
