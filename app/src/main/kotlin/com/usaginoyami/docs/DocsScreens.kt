package com.usaginoyami.docs

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usaginoyami.theme.LocalUsagiPalette
import com.usaginoyami.theme.UsagiChip
import com.usaginoyami.theme.UsagiColors
import java.time.Instant
import java.time.ZoneId

@Composable
fun DocsApp(vm: DocsViewModel, onPick: () -> Unit, onCyclePalette: () -> Unit, onAskAccess: () -> Unit) {
    val opened = vm.opened
    BackHandler(enabled = opened != null) { vm.close() }

    Box(Modifier.fillMaxSize().background(UsagiColors.Background)) {
        when (opened) {
            is Opened.Text -> TextReader(opened, onBack = vm::close)
            is Opened.Table -> SheetReader(opened, onBack = vm::close)
            is Opened.Pdf -> PdfReader(opened, vm.progress, onBack = vm::close)
            null -> Home(vm, onPick, onCyclePalette, onAskAccess)
        }
        if (vm.loading) {
            Box(Modifier.fillMaxSize().background(UsagiColors.Background.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                Text("Abrindo…", color = UsagiColors.Silver, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
        vm.error?.let { message ->
            val palette = LocalUsagiPalette.current
            Box(Modifier.fillMaxSize().background(UsagiColors.Background.copy(alpha = 0.8f)).clickable { vm.dismissError() }, contentAlignment = Alignment.Center) {
                Column(
                    Modifier
                        .padding(28.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(UsagiColors.Surface)
                        .border(1.dp, palette.accent, RoundedCornerShape(16.dp))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(message, color = UsagiColors.Silver, fontSize = 15.sp, textAlign = TextAlign.Center)
                    UsagiChip("OK", { vm.dismissError() })
                }
            }
        }
    }
}

private fun emojiFor(kind: DocKind) = when (kind) {
    DocKind.PDF -> "📕"
    DocKind.DOC, DocKind.DOCX, DocKind.ODT, DocKind.RTF -> "📘"
    DocKind.HTML -> "🌐"
    DocKind.SHEET -> "📊"
    DocKind.EPUB -> "📗"
    else -> "📄"
}

private fun emojiFor(tab: ShelfTab) = when (tab) {
    ShelfTab.PDF -> "📕"
    ShelfTab.TEXT -> "📘"
    ShelfTab.SHEET -> "📊"
    ShelfTab.BOOK -> "📗"
    ShelfTab.ALL -> "📄"
    ShelfTab.FAV -> "⭐"
}

@Composable
private fun Home(vm: DocsViewModel, onPick: () -> Unit, onCyclePalette: () -> Unit, onAskAccess: () -> Unit) {
    // 0 = Recentes; 1.. = abas da prateleira (Tudo, PDF, Textos, Planilhas, Livros)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val palette = LocalUsagiPalette.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.mascote_usaginoyami),
                contentDescription = null,
                modifier = Modifier.size(34.dp).clip(CircleShape),
                contentScale = ContentScale.Crop,
            )
            Text(
                "Usagi Docs",
                color = UsagiColors.Silver,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 10.dp),
            )
            Text(
                "🎨",
                fontSize = 20.sp,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onCyclePalette).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            UsagiChip("ABRIR ARQUIVO", onPick)
            Text(
                "PDF, DOCX, ODT, EPUB, planilhas, TXT…",
                color = UsagiColors.Silver.copy(alpha = 0.6f),
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 12.dp),
            )
        }

        val labels = listOf("Recentes") + ShelfTab.values().map { t ->
            if (!vm.shelfAccess) t.label else "${t.label} ${Shelf.filter(vm.shelf, t, vm.favorites.items).size}"
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(labels.size) { i ->
                val selected = i == tab
                val shape = RoundedCornerShape(50)
                Text(
                    labels[i],
                    color = UsagiColors.Silver,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) palette.accent else UsagiColors.Surface)
                        .border(1.dp, palette.accent.copy(alpha = if (selected) 1f else 0.45f), shape)
                        .clickable { tab = i }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }

        if (tab == 0) {
            RecentsList(vm)
        } else {
            ShelfGrid(vm, ShelfTab.values()[tab - 1], onAskAccess)
        }
    }
}

@Composable
private fun RecentsList(vm: DocsViewModel) {
    val recents = vm.recents.items
    if (recents.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("Os arquivos que você abrir aparecem aqui.", color = UsagiColors.Silver.copy(alpha = 0.7f), fontSize = 15.sp, textAlign = TextAlign.Center)
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Recentes", color = LocalUsagiPalette.current.glow, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(
            "LIMPAR",
            color = UsagiColors.Silver.copy(alpha = 0.6f),
            fontSize = 12.sp,
            modifier = Modifier.clickable { vm.recents.clear() }.padding(8.dp),
        )
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(recents, key = { it.uri }) { doc ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.open(Uri.parse(doc.uri)) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(emojiFor(doc.kind), fontSize = 26.sp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(doc.name, color = UsagiColors.Silver, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        formatWhen(doc.openedMs),
                        color = UsagiColors.Silver.copy(alpha = 0.55f),
                        fontSize = 12.sp,
                    )
                }
                Text(
                    "✕",
                    color = UsagiColors.Silver.copy(alpha = 0.6f),
                    fontSize = 16.sp,
                    modifier = Modifier.clickable { vm.recents.remove(doc.uri) }.padding(10.dp),
                )
            }
        }
    }
}

/** Prateleira: grade com os documentos do celular, do mais novo para o mais velho. */
@Composable
private fun ShelfGrid(vm: DocsViewModel, tab: ShelfTab, onAskAccess: () -> Unit) {
    val palette = LocalUsagiPalette.current
    if (!vm.shelfAccess) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        ) {
            Text("📚", fontSize = 40.sp)
            Text(
                "Para mostrar os documentos do celular aqui, o Usagi Docs precisa de acesso aos arquivos. Ele só lê, nada sai do aparelho.",
                color = UsagiColors.Silver.copy(alpha = 0.8f),
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
            UsagiChip("DAR ACESSO", onAskAccess)
        }
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    var sortIndex by rememberSaveable { mutableIntStateOf(0) }
    val sort = ShelfSort.values()[sortIndex]
    val favorites = vm.favorites.items

    // Busca + ordenação
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(50)
        Row(
            Modifier
                .weight(1f)
                .clip(shape)
                .background(UsagiColors.Surface)
                .border(1.dp, palette.accent.copy(alpha = 0.45f), shape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("🔍", fontSize = 14.sp)
            Box(Modifier.weight(1f).padding(start = 8.dp)) {
                if (query.isEmpty()) Text("Buscar pelo nome", color = UsagiColors.Silver.copy(alpha = 0.45f), fontSize = 14.sp)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = UsagiColors.Silver, fontSize = 14.sp),
                    cursorBrush = SolidColor(palette.glow),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Text("✕", color = UsagiColors.Silver.copy(alpha = 0.6f), fontSize = 14.sp, modifier = Modifier.clickable { query = "" }.padding(start = 8.dp))
            }
        }
        UsagiChip(
            sort.label,
            { sortIndex = (sortIndex + 1) % ShelfSort.values().size },
            modifier = Modifier.padding(start = 8.dp),
        )
    }

    val docs = Shelf.arrange(vm.shelf, tab, query, sort, favorites)
    if (docs.isEmpty()) {
        Hint(
            when {
                vm.shelfScanning && vm.shelf.isEmpty() -> "Procurando documentos…"
                query.isNotBlank() -> "Nada encontrado para “${query.trim()}”."
                tab == ShelfTab.FAV -> "Segure um documento para fixar aqui."
                else -> "Nenhum documento encontrado nesta aba."
            },
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        gridItems(docs, key = { it.path }) { doc ->
            ShelfCard(doc, favorite = doc.path in favorites, onOpen = { vm.openFile(doc.path) }, onToggleFavorite = { vm.favorites.toggle(doc.path) })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfCard(doc: ShelfDoc, favorite: Boolean, onOpen: () -> Unit, onToggleFavorite: () -> Unit) {
    val palette = LocalUsagiPalette.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .clip(shape)
            .background(UsagiColors.Surface)
            .border(1.dp, if (favorite) palette.glow else palette.accent.copy(alpha = 0.45f), shape)
            .combinedClickable(onClick = onOpen, onLongClick = onToggleFavorite)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().height(104.dp), contentAlignment = Alignment.Center) {
            val context = LocalContext.current.applicationContext
            val thumb = if (doc.tab == ShelfTab.PDF) {
                produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, doc.path, doc.modifiedMs) {
                    value = PdfThumbs.load(context, doc.path, doc.modifiedMs)?.asImageBitmap()
                }.value
            } else {
                null
            }
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                )
            } else {
                Text(emojiFor(doc.tab), fontSize = 34.sp)
            }
            if (favorite) {
                Text("⭐", fontSize = 14.sp, modifier = Modifier.align(Alignment.TopEnd).padding(2.dp))
            }
        }
        Text(
            doc.name,
            color = UsagiColors.Silver,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            Shelf.sizeLabel(doc.size),
            color = UsagiColors.Silver.copy(alpha = 0.5f),
            fontSize = 11.sp,
        )
    }
}

private fun formatWhen(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val today = java.time.LocalDate.now()
    val day = t.toLocalDate()
    val time = String.format(java.util.Locale.ROOT, "%02d:%02d", t.hour, t.minute)
    return when {
        day == today -> "Hoje, $time"
        day == today.minusDays(1) -> "Ontem, $time"
        else -> String.format(java.util.Locale.ROOT, "%02d/%02d/%d", day.dayOfMonth, day.monthValue, day.year)
    }
}

/** Barra de cima dos leitores. */
@Composable
fun ReaderBar(title: String, onBack: () -> Unit, tint: androidx.compose.ui.graphics.Color, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        BarText("←", tint, onBack)
        Text(title, color = tint, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        content()
    }
}

@Composable
fun BarText(label: String, tint: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        label,
        color = tint,
        fontSize = 19.sp,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 8.dp),
    )
}

@Composable
fun Hint(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = UsagiColors.Silver.copy(alpha = 0.75f), fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}
