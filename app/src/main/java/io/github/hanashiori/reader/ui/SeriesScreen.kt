package io.github.hanashiori.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hanashiori.reader.ReaderViewModel
import io.github.hanashiori.reader.data.Book
import io.github.hanashiori.reader.data.naturalBookOrder
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesScreen(
    seriesId: String,
    vm: ReaderViewModel,
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    onSaveBook: (Book) -> Unit,
    onMessage: (String) -> Unit,
) {
    val series = vm.series.firstOrNull { it.id == seriesId }
    val volumes = remember(vm.books, seriesId) {
        vm.books.filter { it.seriesId == seriesId }.sortedWith(::naturalBookOrder)
    }
    var selectedBook by remember { mutableStateOf<Book?>(null) }
    val progress = volumes.map { it.fraction }.average().toFloat().takeIf { volumes.isNotEmpty() } ?: 0f

    Scaffold(
        containerColor = Cream,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        series?.name ?: "系列",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Cream,
                    titleContentColor = Ink,
                    navigationIconContentColor = Ink,
                ),
            )
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(116.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Lavender)
                        .padding(18.dp),
                ) {
                    Text(
                        series?.name ?: "系列",
                        style = MaterialTheme.typography.headlineMedium,
                        color = Ink,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${volumes.size} 卷 · 每卷独立保存进度",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                    )
                    if (progress > 0f) {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                            color = LavenderDeep,
                            trackColor = Cream,
                        )
                        Spacer(Modifier.height(5.dp))
                        Text("系列平均进度 ${(progress * 100).roundToInt()}%", color = InkMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("卷册", style = MaterialTheme.typography.titleLarge, color = Ink)
                    Text("按卷号自然排序", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
                }
            }
            items(volumes, key = { it.id }) { book ->
                BookCard(
                    book = book,
                    cover = vm.coverFile(book),
                    subtitle = book.volumeLabel ?: progressLabel(book),
                    onClick = { onOpenBook(book.id) },
                    onLongClick = { selectedBook = book },
                )
            }
            if (volumes.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("这个系列还没有可读的卷册。", color = InkMuted)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(12.dp)) }
        }
    }

    selectedBook?.let { book ->
        BookActionsSheet(
            book = book,
            series = vm.series,
            vm = vm,
            onDismiss = { selectedBook = null },
            onSave = onSaveBook,
            onMessage = onMessage,
        )
    }
}
