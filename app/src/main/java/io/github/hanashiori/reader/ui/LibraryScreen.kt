package io.github.hanashiori.reader.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hanashiori.reader.ReaderViewModel
import io.github.hanashiori.reader.data.Book
import io.github.hanashiori.reader.data.Series
import io.github.hanashiori.reader.data.naturalBookOrder
import io.github.hanashiori.reader.data.naturalCompare
import kotlin.math.roundToInt

private data class SeriesGroup(val series: Series, val volumes: List<Book>, val progress: Float)

@Composable
fun LibraryScreen(
    vm: ReaderViewModel,
    onOpenBook: (String) -> Unit,
    onOpenSeries: (String) -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onSaveBook: (Book) -> Unit,
    onMessage: (String) -> Unit,
) {
    var forum by remember { mutableStateOf(false) }
    if (forum) ForumDialog(vm, { forum = false }, onOpenBook)
    val books = vm.books
    val series = vm.series
    var menuOpen by remember { mutableStateOf(false) }
    var showStorage by remember { mutableStateOf(false) }
    var selectedBook by remember { mutableStateOf<Book?>(null) }

    val groups = remember(books, series) {
        series.mapNotNull { s ->
            val vols = books.filter { it.seriesId == s.id }.sortedWith(::naturalBookOrder)
            if (vols.isEmpty()) null else SeriesGroup(
                series = s,
                volumes = vols,
                progress = vols.map { it.fraction }.average().toFloat(),
            )
        }.sortedWith { a, b -> naturalCompare(a.series.name, b.series.name) }
    }
    val seriesIds = groups.map { it.series.id }.toSet()
    val standalone = remember(books, seriesIds) {
        books.filter { it.seriesId == null || it.seriesId !in seriesIds }
            .sortedWith { a, b -> naturalCompare(a.title, b.title) }
    }
    val continueBook = remember(books) {
        books.filter { it.lastOpenedAt > 0 }.maxByOrNull { it.lastOpenedAt }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(116.dp),
        modifier = Modifier.fillMaxSize().background(Cream),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 0.dp, bottom = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            LibraryHeader(
                menuOpen = menuOpen,
                onMenuOpen = { menuOpen = true },
                onStorage = { showStorage = true },
                onForum = { menuOpen = false; forum = true },
                onMenuDismiss = { menuOpen = false },
                onImportFiles = { menuOpen = false; onImportFiles() },
                onImportFolder = { menuOpen = false; onImportFolder() },
            )
        }

        if (vm.loading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    Modifier.fillMaxWidth().height(180.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = LavenderDeep) }
            }
        } else {
            if (continueBook != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ContinueReadingCard(
                        book = continueBook,
                        cover = vm.coverFile(continueBook),
                        onClick = { onOpenBook(continueBook.id) },
                    )
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                SectionHeading(
                    title = if (books.isEmpty()) "书架" else "书架 · ${books.size} 本",
                    trailing = if (books.isNotEmpty()) {
                        {
                            TextButton(onClick = onImportFiles) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("导入")
                            }
                        }
                    } else null,
                )
            }

            if (books.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyShelf(onImportFiles = onImportFiles, onImportFolder = onImportFolder)
                }
            } else {
                groups.forEach { group ->
                    item(key = "series-${group.series.id}") {
                        SeriesCard(
                            title = group.series.name,
                            count = group.volumes.size,
                            cover = vm.coverFile(group.volumes.first()),
                            progress = group.progress,
                            onClick = { onOpenSeries(group.series.id) },
                        )
                    }
                }
                items(standalone, key = { it.id }) { book ->
                    BookCard(
                        book = book,
                        cover = vm.coverFile(book),
                        subtitle = progressLabel(book),
                        onClick = { onOpenBook(book.id) },
                        onLongClick = { selectedBook = book },
                    )
                }
            }
        }
    }

    if (showStorage) StorageDialog(onDismiss = { showStorage = false })

    selectedBook?.let { book ->
        BookActionsSheet(
            book = book,
            series = series,
            vm = vm,
            onDismiss = { selectedBook = null },
            onSave = onSaveBook,
            onMessage = onMessage,
        )
    }
}

@Composable
private fun LibraryHeader(
    menuOpen: Boolean,
    onMenuOpen: () -> Unit,
    onStorage: () -> Unit,
    onForum: () -> Unit,
    onMenuDismiss: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
) {
    Column(Modifier.statusBarsPadding().padding(top = 22.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("花栞", style = MaterialTheme.typography.displaySmall, color = Ink, modifier = Modifier.weight(1f))
            TextButton(onClick = onStorage) { Text("空间", color = LavenderDeep) }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            "本地漫画与小说，安静地读",
            style = MaterialTheme.typography.bodyMedium,
            color = InkMuted,
        )
        Spacer(Modifier.height(18.dp))
        Box {
            Button(
                onClick = onMenuOpen,
                colors = ButtonDefaults.buttonColors(
                    containerColor = LavenderDeep,
                    contentColor = Color.White,
                ),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("导入", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(5.dp))
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "选择导入方式")
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = onMenuDismiss,
                containerColor = Cream,
            ) {
                DropdownMenuItem(
                    text = { Text("导入文件（可多选）") },
                    leadingIcon = { Icon(Icons.Outlined.UploadFile, contentDescription = null) },
                    onClick = onImportFiles,
                )
                DropdownMenuItem(
                    text = { Text("导入文件夹") },
                    leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) },
                    onClick = onImportFolder,
                )
                DropdownMenuItem(
                    text = { Text("百合会链接 → EPUB") },
                    onClick = onForum,
                )
            }
        }
    }
}

@Composable
private fun ContinueReadingCard(book: Book, cover: java.io.File?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Lavender)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            file = cover,
            title = book.title,
            modifier = Modifier.width(76.dp).aspectRatio(2f / 3f),
            radius = 10,
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("继续阅读", style = MaterialTheme.typography.labelLarge, color = LavenderDeep)
            Spacer(Modifier.height(5.dp))
            Text(
                book.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = Ink,
            )
            if (book.author.isNotBlank()) {
                Text(book.author, style = MaterialTheme.typography.bodyMedium, color = InkMuted, maxLines = 1)
            }
            Spacer(Modifier.height(10.dp))
            if (book.fraction > 0f) {
                LinearProgressIndicator(
                    progress = { book.fraction },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                    color = LavenderDeep,
                    trackColor = Cream.copy(alpha = 0.7f),
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    "${(book.fraction * 100).roundToInt()}%${book.progress.label.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkMuted,
                    maxLines = 1,
                )
            } else {
                Text("打开第 1 页", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            }
        }
        Spacer(Modifier.width(10.dp))
        Icon(Icons.Outlined.AutoStories, contentDescription = null, tint = LavenderDeep, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun EmptyShelf(onImportFiles: () -> Unit, onImportFolder: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Mint.copy(alpha = 0.6f))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.AutoStories,
            contentDescription = null,
            tint = MintDeep,
            modifier = Modifier.size(52.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text("书架还是空的", style = MaterialTheme.typography.headlineMedium, color = Ink)
        Spacer(Modifier.height(6.dp))
        Text(
            "从微信、QQ、文件管理器或网盘选择文件；也可以直接导入整个文件夹。",
            style = MaterialTheme.typography.bodyMedium,
            color = InkMuted,
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onImportFiles) { Text("导入文件") }
            FilledTonalButton(onClick = onImportFolder) { Text("导入文件夹") }
        }
    }
}
