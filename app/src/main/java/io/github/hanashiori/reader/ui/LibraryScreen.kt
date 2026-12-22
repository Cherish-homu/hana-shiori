package io.github.hanashiori.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.Icons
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
import io.github.hanashiori.reader.data.NaturalOrder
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

    var tab by rememberSaveable { mutableStateOf(0) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var list by rememberSaveable { mutableStateOf(false) }
    fun clearSearch() { searching = false; query = "" }
    BackHandler(searching) { clearSearch() }
    val groups = remember(books, series) {
        val order = NaturalOrder()
        val volumes = books.groupBy { it.seriesId }
        series.mapNotNull { group ->
            val sorted = volumes[group.id]?.sortedWith(order.byBook) ?: return@mapNotNull null
            SeriesGroup(group, sorted, sorted.map { it.fraction }.average().toFloat())
        }.sortedWith { a, b -> order.compare(a.series.name, b.series.name) }
    }
    val recent = remember(books) { books.filter { it.lastOpenedAt > 0 }.sortedByDescending { it.lastOpenedAt } }
    val results = remember(books, groups, tab, query) {
        val ids = groups.map { it.series.id }.toSet()
        val term = query.trim()
        when {
            term.isNotEmpty() -> books.filter { book ->
                listOf(book.title, book.author, book.originalName, book.seriesName.orEmpty(), book.format.name)
                    .any { it.contains(term, ignoreCase = true) }
            }.sortedByDescending { it.lastOpenedAt }
            tab == 1 -> recent
            tab == 2 -> emptyList()
            else -> books.filter { it.seriesId !in ids }.sortedWith(compareBy(NaturalOrder()) { it.title })
        }
    }
    val focus = vm.shelfFocus
    val picked = books.firstOrNull { it.id == focus?.bookId }
    val grid = androidx.compose.runtime.key(tab, query, list) { rememberLazyGridState() }
    LaunchedEffect(focus, tab, query, grid) {
        if (focus == null) return@LaunchedEffect
        if (tab != 0 || query.isNotEmpty()) {
            tab = 0
            clearSearch()
        } else {
            clearSearch()
            grid.scrollToItem(0)
        }
    }
    val compact = list || tab == 1 || query.isNotBlank()
    Box(Modifier.fillMaxSize().background(Cream).statusBarsPadding().navigationBarsPadding()) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (searching) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text("书名、作者或格式") },
                        shape = CircleShape, modifier = Modifier.weight(1f).focusRequester(focus),
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    )
                    TextButton(onClick = { clearSearch() }) { Text("取消") }
                } else {
                    Icon(Icons.Outlined.AutoStories, null, tint = LavenderDeep,
                        modifier = Modifier.padding(start = 6.dp, end = 9.dp).size(27.dp))
                    Text("花栞", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.dismissShelfFocus(); searching = true }) { Icon(Icons.Outlined.Search, "搜索书架", tint = Ink) }
                    IconButton(onClick = { showStorage = true }) { Icon(Icons.Outlined.DonutLarge, "存储空间", tint = Ink) }
                }
            }
            if (query.isBlank()) {
                Row(Modifier.fillMaxWidth()) {
                    listOf("书架", "最近阅读", "系列").forEachIndexed { index, name ->
                        val active = index == tab
                        Column(
                            Modifier.weight(1f).clickable { vm.dismissShelfFocus(); tab = index }.height(48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                Text(name, color = if (active) Ink else InkMuted,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                            }
                            Spacer(Modifier.width(34.dp).height(4.dp).background(if (active) LavenderDeep else Color.Transparent, CircleShape))
                        }
                    }
                }
            }
            HorizontalDivider(color = OutlineSoft.copy(alpha = .55f), thickness = .5.dp)
            LazyVerticalGrid(
                state = grid,
                columns = if (compact) GridCells.Fixed(1) else GridCells.Adaptive(98.dp),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 102.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
            ) {
                if (vm.loading) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = LavenderDeep)
                        }
                    }
                } else {
                    val resume = picked ?: recent.firstOrNull()
                    if (tab == 0 && resume != null && query.isBlank()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            val label = when {
                                picked == null -> "继续阅读"
                                (focus?.imported ?: 0) > 0 -> "刚刚导入"
                                else -> "已在书架"
                            }
                            ContinueReadingCard(resume, vm.coverFile(resume), label) { onOpenBook(resume.id) }
                        }
                    }
                    val showGroups = tab != 1 && query.isBlank()
                    val count = if (showGroups) (if (tab == 2) groups.size else books.size) else results.size
                    if (count > 0) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val label = when {
                                    query.isNotBlank() -> "找到 $count 本书"
                                    tab == 1 -> "最近读过 · $count 本"
                                    tab == 2 -> "我的系列 · $count 个"
                                    else -> "全部藏书 · $count 本"
                                }
                                Text(label, Modifier.weight(1f), color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                                if (showGroups) IconButton(onClick = { list = !list }) {
                                    Icon(if (list) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
                                        if (list) "网格视图" else "列表视图", tint = InkMuted)
                                }
                            }
                        }
                    } else item(span = { GridItemSpan(maxLineSpan) }) {
                        when {
                            query.isNotBlank() -> ShelfHint("没找到匹配的书", "试试作者名或文件格式，例如 EPUB。")
                            tab == 1 -> ShelfHint("还没有阅读记录", "打开书架上的书后，就能在这里接着读。")
                            tab == 2 -> ShelfHint("还没有系列", "长按书籍可移入系列，也可以导入分卷文件夹。")
                            else -> EmptyShelf(onImportFiles, onImportFolder)
                        }
                    }
                    if (showGroups) items(groups, key = { "series-" + it.series.id }) { group ->
                        val cover = vm.coverFile(group.volumes.first())
                        val click = { onOpenSeries(group.series.id) }
                        if (compact) ShelfRow(group.series.name, "系列 · ${group.volumes.size} 卷", cover, group.progress, click)
                        else SeriesCard(group.series.name, group.volumes.size, cover, group.progress, click)
                    }
                    items(results, key = { it.id }) { book ->
                        val click = { onOpenBook(book.id) }
                        val longClick = { selectedBook = book }
                        if (compact) ShelfRow(book.title,
                            listOf(book.author, book.format.name, if (book.fraction > 0f) progressLabel(book) else "未读").filter { it.isNotBlank() }.joinToString(" · "),
                            vm.coverFile(book), book.fraction, click, longClick)
                        else BookCard(book, vm.coverFile(book), progressLabel(book), click, longClick)
                    }
                }
            }
        }
        if (!searching) Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)) {
            FloatingActionButton(onClick = { menuOpen = true }, shape = CircleShape,
                containerColor = LavenderDeep, contentColor = Color.White) {
                Icon(Icons.Outlined.Add, "导入", modifier = Modifier.size(28.dp))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = Cream) {
                DropdownMenuItem(text = { Text("导入文件（可多选）") }, leadingIcon = { Icon(Icons.Outlined.UploadFile, null) },
                    onClick = { menuOpen = false; onImportFiles() })
                DropdownMenuItem(text = { Text("导入文件夹") }, leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                    onClick = { menuOpen = false; onImportFolder() })
                DropdownMenuItem(text = { Text("百合会链接 → EPUB") }, leadingIcon = { Icon(Icons.Outlined.Link, null) },
                    onClick = { menuOpen = false; forum = true })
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
private fun ShelfHint(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.AutoStories, null, tint = LavenderDeep, modifier = Modifier.size(38.dp))
        Text(title, Modifier.padding(vertical = 10.dp), fontWeight = FontWeight.Bold)
        Text(detail, color = InkMuted, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ShelfRow(title: String, info: String, cover: java.io.File?, progress: Float,
                     enter: () -> Unit, actions: (() -> Unit)? = null) {
    Column {
        Row(Modifier.fillMaxWidth().combinedClickable(onClick = enter, onLongClick = actions).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CoverImage(cover, title, Modifier.width(54.dp).aspectRatio(2f / 3f), radius = 7)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text(info, Modifier.padding(vertical = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = InkMuted, style = MaterialTheme.typography.bodySmall)
                if (progress > 0) ShelfProgress(progress)
            }
            if (actions != null) IconButton(onClick = actions) { Icon(Icons.Outlined.MoreHoriz, "书籍操作") }
            else Icon(Icons.Outlined.ChevronRight, null, tint = InkMuted)
        }
        HorizontalDivider(Modifier.padding(top = 6.dp), color = OutlineSoft.copy(alpha = .55f), thickness = .5.dp)
    }
}

@Composable
private fun ContinueReadingCard(book: Book, cover: java.io.File?, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Lavender, Peach.copy(alpha = .72f))))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            file = cover,
            title = book.title,
            modifier = Modifier.width(67.dp).aspectRatio(2f / 3f),
            radius = 10,
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = LavenderDeep, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = LavenderDeep, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.height(5.dp))
            Text(
                book.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = Ink,
            )
            if (book.author.isNotBlank()) {
                Text(book.author, style = MaterialTheme.typography.bodyMedium, color = InkMuted, maxLines = 1)
            }
            Spacer(Modifier.height(10.dp))
            if (book.fraction > 0f) {
                ShelfProgress(book.fraction, Cream.copy(alpha = .8f))
                Spacer(Modifier.height(5.dp))
                Text(
                    "${(book.fraction * 100).roundToInt().coerceAtLeast(1)}%${book.progress.label.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkMuted,
                    maxLines = 1,
                )
            } else {
                Text("打开第 1 页", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            }
        }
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
