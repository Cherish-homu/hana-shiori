package io.github.hanashiori.reader.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Toc
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.hanashiori.reader.ReaderViewModel
import io.github.hanashiori.reader.MainActivity
import io.github.hanashiori.reader.data.Book
import io.github.hanashiori.reader.data.BookFormat
import io.github.hanashiori.reader.data.FixedFit
import io.github.hanashiori.reader.data.ReaderSettings
import io.github.hanashiori.reader.data.ReaderFont
import io.github.hanashiori.reader.data.ReaderFontStore
import io.github.hanashiori.reader.data.ReaderTheme
import io.github.hanashiori.reader.data.ReadingMode
import io.github.hanashiori.reader.data.ReadingPosition
import io.github.hanashiori.reader.data.TocTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private sealed interface ReaderLoadState {
    data object Loading : ReaderLoadState
    data class Ready(val doc: LoadedDocument) : ReaderLoadState
    data class Failure(val message: String) : ReaderLoadState
}

@Composable
fun ReaderScreen(
    bookId: String,
    vm: ReaderViewModel,
    onBack: () -> Unit,
    onSaveBook: (Book) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val book = vm.books.firstOrNull { it.id == bookId }
    if (book == null) {
        Box(Modifier.fillMaxSize().background(Cream), contentAlignment = Alignment.Center) {
            Text("这本书已不在书架上。", color = Ink)
        }
        BackHandler { onBack() }
        return
    }

    val layoutPrefs = remember(context) { context.getSharedPreferences("epub-layout", 0) }
    var simple by remember(book.id) {
        mutableStateOf(book.format == BookFormat.EPUB && layoutPrefs.getBoolean(book.id, false))
    }
    var readium by remember(book.id) {
        mutableStateOf(book.format == BookFormat.EPUB && layoutPrefs.getBoolean("readium-" + book.id, false))
    }
    var loadState by remember(book.id, simple, readium) { mutableStateOf<ReaderLoadState>(ReaderLoadState.Loading) }
    fun legacyPage(page: Int, spine: Int, fraction: Float) =
        book.format == io.github.hanashiori.reader.data.BookFormat.EPUB &&
            io.github.hanashiori.reader.data.wasFixedPage(book.pageCount, page, spine, fraction)
    var position by remember(book.id) { mutableStateOf(book.progress) }
    val latestPosition by rememberUpdatedState(position)
    var toolbarVisible by rememberSaveable(book.id) { mutableStateOf(false) }
    var showToc by rememberSaveable(book.id) { mutableStateOf(false) }
    var showProgress by rememberSaveable(book.id) { mutableStateOf(false) }
    var showSettings by rememberSaveable(book.id) { mutableStateOf(false) }
    var jumpRequest by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val textHandle = remember(book.id, simple, readium) { TextReaderHandle() }
    val settings = vm.readerSettings

    ImmersiveReading()
    BackHandler {
        vm.saveProgress(book.id, latestPosition)
        onBack()
    }

    fun changeLayout(enabled: Boolean, useReadium: Boolean) {
        showSettings = false
        toolbarVisible = false
        jumpRequest = null
        layoutPrefs.edit().putBoolean(book.id, enabled).putBoolean("readium-" + book.id, useReadium).apply()
        readium = useReadium
        simple = enabled
    }

    LaunchedEffect(book.id, simple, readium) {
        val loaded = runCatching {
            if (readium) openReadium(context, book, vm.originalFile(book))
            else loadDocument(book, vm.originalFile(book), context, simple)
        }
        loadState = loaded.fold(
            onSuccess = { ReaderLoadState.Ready(it) },
            onFailure = { ReaderLoadState.Failure(it.localizedMessage ?: "无法打开这本书") },
        )
    }

    val readyDoc = (loadState as? ReaderLoadState.Ready)?.doc
    DisposableEffect(readyDoc) {
        onDispose { readyDoc?.close() }
    }
    DisposableEffect(book.id) {
        onDispose {
            vm.saveProgress(book.id, latestPosition)
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, book.id) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) vm.saveProgress(book.id, latestPosition)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(position, book.id) {
        delay(500)
        if (position != book.progress) vm.saveProgress(book.id, position)
    }

    when (val state = loadState) {
        ReaderLoadState.Loading -> {
            Box(Modifier.fillMaxSize().background(Cream), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.material3.CircularProgressIndicator(color = LavenderDeep)
                    Spacer(Modifier.height(14.dp))
                    Text("正在打开《${book.title}》…", color = InkMuted)
                }
            }
        }
        is ReaderLoadState.Failure -> {
            Column(
                Modifier.fillMaxSize().background(Cream).padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("打不开这本书", style = MaterialTheme.typography.headlineMedium, color = Ink)
                Spacer(Modifier.height(10.dp))
                Text(state.message, color = InkMuted, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(20.dp))
                if (book.format == BookFormat.EPUB) {
                    if (!readium) Button(onClick = { changeLayout(false, true) }) { Text("用 Readium 打开") }
                    Button(onClick = { changeLayout(!simple && !readium, false) }) {
                        Text(if (simple || readium) "恢复花栞排版" else "尝试简化排版")
                    }
                }
                Button(onClick = onBack) { Text("返回书架") }
            }
        }
        is ReaderLoadState.Ready -> {
            val doc = state.doc
            val controls = remember(doc) { (doc as? LoadedDocument.Text)?.publication?.let { ReadiumControls(it) } }
            val pageMode = doc !is LoadedDocument.Text
            val totalPages = when (doc) {
                is LoadedDocument.Fixed -> doc.source.pages.size
                is LoadedDocument.Pdf -> doc.pdf.pageCount
                else -> 0
            }
            val initialPage = when {
                totalPages <= 0 -> 0
                doc is LoadedDocument.Fixed -> position.spine.coerceIn(0, totalPages - 1)
                position.page in 0 until totalPages -> position.page
                else -> (position.fraction * (totalPages - 1)).roundToInt().coerceIn(0, totalPages - 1)
            }
            val background = when (doc) {
                is LoadedDocument.Text -> Color(readerColors(settings.theme).first)
                else -> Color.Black
            }
            val pageRightToLeft = when (doc) {
                is LoadedDocument.Fixed -> book.readingRtl ?: doc.source.pkg.rightToLeft
                is LoadedDocument.Text -> book.readingRtl ?: doc.rightToLeft
                else -> false
            }
            val isBookmarked = book.bookmarks.any {
                if (doc is LoadedDocument.Fixed) it.spine == position.spine else if (pageMode) it.page == position.page else abs(it.fraction - position.fraction) < 0.004f
            }

            val activity = context.findActivity() as? MainActivity
            val volumeAction by rememberUpdatedState<(Int) -> Unit> { delta ->
                toolbarVisible = false
                if (pageMode) {
                    if (jumpRequest == null) jumpRequest = (position.page + delta).coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                } else if (delta > 0) textHandle.nextPage() else textHandle.prevPage()
            }
            val volumeEnabled = settings.volumeKeyPaging && !showSettings && !showToc && !showProgress
            DisposableEffect(activity, book.id, volumeEnabled) {
                val handler: ((Int) -> Unit)? = if (volumeEnabled) { delta -> volumeAction(delta) } else null
                activity?.readerVolumeKeyHandler = handler
                onDispose { if (activity?.readerVolumeKeyHandler === handler) activity?.readerVolumeKeyHandler = null }
            }

            BoxWithConstraints(Modifier.fillMaxSize().background(background)) {
                // Match the requested reading band on every horizontal page.
                // Constrain both the WebView and curl layer, so columns reflow
                // inside the band and link hit regions use the same viewport.
                val topInset = if (settings.mode == ReadingMode.HORIZONTAL) maxHeight * 0.08f else 16.dp
                val bottomInset = if (settings.mode == ReadingMode.HORIZONTAL) maxHeight * 0.08f else 16.dp
                val readingViewport = Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset).clipToBounds()
                Box(readingViewport) {
                if (!pageMode) {
                    val text = doc as LoadedDocument.Text
                    val tapReader: (Float) -> Unit = { x ->
                            if (toolbarVisible) {
                                toolbarVisible = false
                            } else if (settings.mode == ReadingMode.HORIZONTAL &&
                                (if (pageRightToLeft) x > RIGHT_EDGE else x < LEFT_EDGE)
                            ) {
                                textHandle.prevPage()
                            } else if (settings.mode == ReadingMode.HORIZONTAL &&
                                (if (pageRightToLeft) x < LEFT_EDGE else x > RIGHT_EDGE)
                            ) {
                                textHandle.nextPage()
                            } else {
                                toolbarVisible = true
                            }
                    }
                    if (controls != null && activity != null) {
                        ReadiumView(activity, text, settings, position, controls, textHandle, tapReader) { position = it }
                    } else TextReaderView(
                        contentDir = text.contentDir,
                        settings = settings,
                        initialFraction = position.fraction,
                        initialSpine = position.spine,
                        initialPage = position.page,
                        initialSpineFraction = if (position.spineFraction < 0f &&
                            legacyPage(position.page, position.spine, position.fraction)
                        ) 0f else position.spineFraction,
                        rightToLeft = pageRightToLeft,
                        handle = textHandle,
                        modifier = Modifier.fillMaxSize(),
                        onTap = tapReader,
                        onPosition = { position = it },
                    )
                } else {
                    val tapModifier = Modifier.readerTaps {
                        toolbarVisible = !toolbarVisible
                    }
                    when (doc) {
                        is LoadedDocument.Fixed -> {
                            FixedReaderContent(
                                pages = doc.source.pages,
                                contentDir = doc.source.contentDir,
                                mode = settings.mode,
                                fit = settings.fixedFit,
                                pageCurl = settings.pageCurl,
                                rightToLeft = pageRightToLeft,
                                initialPage = position.spine,
                                jumpRequest = jumpRequest,
                                onJumpHandled = { jumpRequest = null },
                                onCenterTap = { toolbarVisible = !toolbarVisible },
                                onPosition = { position = it },
                                modifier = Modifier.fillMaxSize().then(
                                    if (settings.mode == ReadingMode.VERTICAL) tapModifier else Modifier,
                                ),
                            )
                        }
                        is LoadedDocument.Pdf -> {
                            PdfReaderContent(
                                pdf = doc.pdf,
                                animated = settings.pageCurl,
                                mode = settings.mode,
                                initialPage = initialPage,
                                jumpRequest = jumpRequest,
                                onJumpHandled = { jumpRequest = null },
                                onPosition = { position = it },
                                onCenterTap = { toolbarVisible = !toolbarVisible },
                                modifier = Modifier.fillMaxSize().then(
                                    if (settings.mode == ReadingMode.VERTICAL) tapModifier else Modifier,
                                ),
                            )
                        }
                        else -> Unit
                    }
                }

                }
                // Keep the reading band unchanged but allow thumb gestures in both margins.
                if (settings.mode == ReadingMode.HORIZONTAL && !toolbarVisible) {
                    val margins = Modifier.fillMaxWidth().pointerInput(book.id, pageRightToLeft) {
                        pageGestures(pageRightToLeft, false, { toolbarVisible = true }) { volumeAction(it) }
                    }
                    Spacer(margins.align(Alignment.TopCenter).height(topInset))
                    Spacer(margins.align(Alignment.BottomCenter).height(bottomInset))
                }
                if (pageMode && !toolbarVisible && totalPages > 0) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 12.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.Black.copy(alpha = 0.52f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            "${(position.page + 1).coerceIn(1, totalPages)} / $totalPages",
                            color = Color.White.copy(alpha = 0.9f),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                AnimatedVisibility(
                    visible = toolbarVisible,
                    enter = fadeIn() + slideInVertically { -it / 3 },
                    exit = fadeOut() + slideOutVertically { -it / 3 },
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    ReaderTopBar(
                        book = book,
                        chapter = position.label,
                        bookmarked = isBookmarked,
                        onBack = {
                            vm.saveProgress(book.id, latestPosition)
                            onBack()
                        },
                        onBookmark = {
                            val wasBookmarked = isBookmarked
                            vm.toggleBookmark(
                                book.id,
                                position,
                                position.label.ifBlank { if (pageMode) "第 ${position.page + 1} 页" else "阅读位置" },
                            )
                            Toast.makeText(
                                context,
                                if (wasBookmarked) "已移除书签" else "已添加书签",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onShare = {
                            if (!shareOriginal(context, book, vm.originalFile(book))) {
                                Toast.makeText(context, "原文件不可用", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onSave = { onSaveBook(book) },
                    )
                }

                AnimatedVisibility(
                    visible = toolbarVisible,
                    enter = fadeIn() + slideInVertically { it / 3 },
                    exit = fadeOut() + slideOutVertically { it / 3 },
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    ReaderBottomBar(
                        progressLabel = progressSummary(doc, position, totalPages),
                        onContents = { showToc = true },
                        onProgress = { showProgress = true },
                        onSettings = { showSettings = true },
                    )
                }
            }

            if (showToc) {
                TocSheet(
                    book = book,
                    doc = doc,
                    position = position,
                    onDismiss = { showToc = false },
                    onJumpToc = { target ->
                        if (pageMode) {
                            val page = target.spine.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                            jumpRequest = page
                        } else {
                            if (controls != null) controls.jump(target.spine, 0f, target.anchor)
                            else if (target.anchor != null) textHandle.goLink(target.spine, target.anchor)
                            else textHandle.goChapter(target.spine)
                        }
                        showToc = false
                    },
                    onJumpBookmark = { bookmark ->
                        if (doc is LoadedDocument.Fixed) jumpRequest = bookmark.spine
                        else if (pageMode) jumpRequest = bookmark.page
                        else if (controls != null) controls.jump(bookmark.spine, bookmark.spineFraction.coerceAtLeast(0f))
                        else if (bookmark.spineFraction >= 0f) textHandle.goPosition(bookmark.spine, bookmark.spineFraction)
                        else if (legacyPage(bookmark.page, bookmark.spine, bookmark.fraction))
                            textHandle.goPosition(bookmark.spine, 0f)
                        else textHandle.goPercent(bookmark.fraction)
                        showToc = false
                    },
                    onDeleteBookmark = { vm.removeBookmark(book.id, it.id) },
                )
            }
            if (showProgress) {
                ProgressSheet(
                    doc = doc,
                    position = position,
                    totalPages = totalPages,
                    onDismiss = { showProgress = false },
                    onJumpPage = { page ->
                        jumpRequest = page
                        showProgress = false
                    },
                    onJumpFraction = {
                        if (controls != null) controls.percent(it) else textHandle.goPercent(it)
                        showProgress = false
                    },
                )
            }
            if (showSettings) {
                SettingsSheet(
                    simple = simple,
                    onLayout = if (book.format == BookFormat.EPUB) ::changeLayout else null,
                    settings = settings,
                    doc = doc,
                    rightToLeft = pageRightToLeft,
                    onDismiss = { showSettings = false },
                    onChange = { vm.updateSettings(it) },
                    onDirection = { vm.setReadingDirection(book.id, it) },
                )
            }
        }
    }
}

private fun progressSummary(doc: LoadedDocument, position: ReadingPosition, totalPages: Int): String {
    return when (doc) {
        is LoadedDocument.Text ->
            "${(position.fraction * 100).roundToInt()}%${position.label.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}"
        else -> "${(position.page + 1).coerceAtMost(totalPages)} / $totalPages"
    }
}

@Composable
private fun ReaderTopBar(
    book: Book,
    chapter: String,
    bookmarked: Boolean,
    onBack: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        color = Cream.copy(alpha = 0.97f),
        contentColor = Ink,
        shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.statusBarsPadding().height(64.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回书架")
            }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    book.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = Ink,
                )
                if (chapter.isNotBlank()) {
                    Text(
                        chapter,
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onBookmark, modifier = Modifier.size(48.dp)) {
                Icon(
                    if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = if (bookmarked) "移除书签" else "添加书签",
                    tint = LavenderDeep,
                )
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "更多")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Cream) {
                    DropdownMenuItem(
                        text = { Text("分享原文件") },
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                        onClick = { menu = false; onShare() },
                    )
                    DropdownMenuItem(
                        text = { Text("保存原文件") },
                        leadingIcon = { Icon(Icons.Outlined.SaveAlt, contentDescription = null) },
                        onClick = { menu = false; onSave() },
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderBottomBar(
    progressLabel: String,
    onContents: () -> Unit,
    onProgress: () -> Unit,
    onSettings: () -> Unit,
) {
    Surface(
        color = Cream.copy(alpha = 0.97f),
        contentColor = Ink,
        shape = RoundedCornerShape(26.dp),
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
    ) {
        Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
            Text(
                progressLabel,
                modifier = Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.labelMedium,
                color = InkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ReaderAction("目录", Icons.Outlined.Toc, onContents)
                ReaderAction("进度", Icons.Outlined.FormatListNumbered, onProgress)
                ReaderAction("设置", Icons.Outlined.Tune, onSettings)
            }
        }
    }
}

@Composable
private fun ReaderAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = LavenderDeep, modifier = Modifier.size(25.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Ink)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TocSheet(
    book: Book,
    doc: LoadedDocument,
    position: ReadingPosition,
    onDismiss: () -> Unit,
    onJumpToc: (TocTarget) -> Unit,
    onJumpBookmark: (io.github.hanashiori.reader.data.Bookmark) -> Unit,
    onDeleteBookmark: (io.github.hanashiori.reader.data.Bookmark) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    val toc = when (doc) {
        is LoadedDocument.Text -> doc.toc
        is LoadedDocument.Fixed -> doc.toc
        else -> emptyList()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Cream) {
        Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).navigationBarsPadding()) {
            Text(
                "目录与书签",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
            )
            TabRow(
                selectedTabIndex = tab,
                containerColor = Cream,
                contentColor = LavenderDeep,
            ) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("目录") })
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text("书签 ${if (book.bookmarks.isEmpty()) "" else "· ${book.bookmarks.size}"}") },
                )
            }
            if (tab == 0) {
                if (toc.isEmpty()) {
                    Text(
                        if (book.format == BookFormat.PDF) "这份 PDF 没有内置大纲，请用「进度」按页码跳转。" else "没有可用的目录。",
                        color = InkMuted,
                        modifier = Modifier.padding(24.dp),
                    )
                } else {
                    LazyColumn(Modifier.fillMaxWidth()) {
                        items(toc) { target ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onJumpToc(target) }
                                    .padding(horizontal = 22.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    target.label.ifBlank { "第 ${target.spine + 1} 节" },
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (target.spine == position.spine) LavenderDeep else Ink,
                                )
                                if (target.spine == position.spine) {
                                    Text("当前位置", style = MaterialTheme.typography.labelMedium, color = LavenderDeep)
                                }
                            }
                            HorizontalDivider(color = OutlineSoft.copy(alpha = 0.5f))
                        }
                    }
                }
            } else {
                if (book.bookmarks.isEmpty()) {
                    Text("还没有书签。点阅读界面顶部的书签图标即可添加。", color = InkMuted, modifier = Modifier.padding(24.dp))
                } else {
                    LazyColumn(Modifier.fillMaxWidth()) {
                        items(book.bookmarks) { bookmark ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .clickable { onJumpBookmark(bookmark) }
                                        .padding(start = 22.dp, top = 14.dp, bottom = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Bookmark, contentDescription = null, tint = LavenderDeep, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(bookmark.label, color = Ink, style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            if (book.format == BookFormat.PDF) "第 ${bookmark.page + 1} 页"
                                            else "${(bookmark.fraction * 100).roundToInt()}%",
                                            color = InkMuted,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                                IconButton(onClick = { onDeleteBookmark(bookmark) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除书签", tint = InkMuted)
                                }
                            }
                            HorizontalDivider(color = OutlineSoft.copy(alpha = 0.5f))
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProgressSheet(
    doc: LoadedDocument,
    position: ReadingPosition,
    totalPages: Int,
    onDismiss: () -> Unit,
    onJumpPage: (Int) -> Unit,
    onJumpFraction: (Float) -> Unit,
) {
    val textMode = doc is LoadedDocument.Text
    var value by remember { mutableFloatStateOf(if (textMode) position.fraction else position.page.toFloat()) }
    var pageText by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Cream) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp)) {
            Text("阅读进度", style = MaterialTheme.typography.titleLarge, color = Ink)
            Spacer(Modifier.height(10.dp))

            if (textMode) {
                Text(
                    "${(value * 100).roundToInt()}%${position.label.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}",
                    color = InkMuted,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Slider(
                    value = value,
                    onValueChange = { value = it },
                    onValueChangeFinished = { onJumpFraction(value) },
                    valueRange = 0f..1f,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("开头", color = InkMuted, style = MaterialTheme.typography.labelMedium)
                    Text("结尾", color = InkMuted, style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Text(
                    "第 ${(value.roundToInt() + 1).coerceIn(1, totalPages.coerceAtLeast(1))} / $totalPages 页",
                    color = InkMuted,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Slider(
                    value = value,
                    onValueChange = { value = it },
                    onValueChangeFinished = { onJumpPage(value.roundToInt()) },
                    valueRange = 0f..(totalPages - 1).coerceAtLeast(1).toFloat(),
                )
                if (doc is LoadedDocument.Pdf) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = pageText,
                            onValueChange = { pageText = it.filter(Char::isDigit).take(5) },
                            label = { Text("跳到页码") },
                            placeholder = { Text("当前第 ${position.page + 1} 页") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(10.dp))
                        Button(onClick = {
                            pageText.toIntOrNull()?.let { onJumpPage((it - 1).coerceIn(0, totalPages - 1)) }
                        }) { Text("跳转") }
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    simple: Boolean,
    onLayout: ((Boolean, Boolean) -> Unit)?,
    settings: ReaderSettings,
    doc: LoadedDocument,
    rightToLeft: Boolean,
    onDismiss: () -> Unit,
    onChange: (ReaderSettings) -> Unit,
    onDirection: (Boolean) -> Unit,
) {
    val textMode = doc is LoadedDocument.Text
    val fixedEpub = doc is LoadedDocument.Fixed
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var customFonts by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) { customFonts = ReaderFontStore.list(context) }
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { ReaderFontStore.import(context, uri) }
                .onSuccess { name ->
                    customFonts = ReaderFontStore.list(context)
                    onChange(settings.copy(customFontFile = name))
                }
                .onFailure { error ->
                    Toast.makeText(context, error.localizedMessage ?: "导入字体失败", Toast.LENGTH_LONG).show()
                }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Cream) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            Text("阅读设置", style = MaterialTheme.typography.titleLarge, color = Ink)
            val readium = (doc as? LoadedDocument.Text)?.publication != null
            if (onLayout != null) {
                Text("本书排版", style = MaterialTheme.typography.titleMedium, color = Ink)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!readium && !simple, { onLayout(false, false) }, { Text("花栞") })
                    FilterChip(readium, { onLayout(false, true) }, { Text("Readium") })
                    FilterChip(simple, { onLayout(true, false) }, { Text("简化") })
                }
                Text(when {
                    readium -> "按原书分章加载，支持滑动翻章。自定义字体和仿真卷页请用花栞。"
                    simple -> "忽略原书主要样式，适合文字被遮挡或截断的书。"
                    else -> "连续滚动和漫画缩放。复杂排版可切换至 Readium。"
                }, style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
            Spacer(Modifier.height(14.dp))
            Text("阅读方式", style = MaterialTheme.typography.titleMedium, color = Ink)
            Spacer(Modifier.height(7.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = settings.mode == ReadingMode.VERTICAL,
                    onClick = { onChange(settings.copy(mode = ReadingMode.VERTICAL)) },
                    label = { Text("纵向滚动") },
                )
                FilterChip(
                    selected = settings.mode == ReadingMode.HORIZONTAL,
                    onClick = { onChange(settings.copy(mode = ReadingMode.HORIZONTAL)) },
                    label = { Text("横向翻页") },
                )
            }

            if (!readium && settings.mode == ReadingMode.HORIZONTAL) {
                val curlAvailable = textMode || (doc is LoadedDocument.Fixed && doc.source.pages.all { it.simpleImage != null })
                Row(
                    Modifier.fillMaxWidth().clickable { onChange(settings.copy(pageCurl = !settings.pageCurl)) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (curlAvailable) "仿真卷页" else "滑动动画", color = Ink)
                        Text(if (settings.pageCurl) "关闭后可快速连续翻页" else "已使用快速翻页",
                            color = InkMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(checked = settings.pageCurl, onCheckedChange = { onChange(settings.copy(pageCurl = it)) })
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clickable { onChange(settings.copy(volumeKeyPaging = !settings.volumeKeyPaging)) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("音量键翻页", color = Ink)
                    Text("下键下一页，上键上一页", color = Ink, style = MaterialTheme.typography.bodyMedium)
                }
                Switch(checked = settings.volumeKeyPaging, onCheckedChange = { onChange(settings.copy(volumeKeyPaging = it)) })
            }

            if (textMode) {
                Spacer(Modifier.height(18.dp))
                Text("主题", style = MaterialTheme.typography.titleMedium, color = Ink)
                Spacer(Modifier.height(7.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ThemeChoice("纸白", ReaderTheme.PAPER, Color(0xFFFFFBF2), settings.theme) {
                            onChange(settings.copy(theme = ReaderTheme.PAPER))
                        }
                        ThemeChoice("暖纸", ReaderTheme.WARM, Color(0xFFF7ECD9), settings.theme) {
                            onChange(settings.copy(theme = ReaderTheme.WARM))
                        }
                        ThemeChoice("蜜桃", ReaderTheme.PEACH, Color(0xFFFFF2EB), settings.theme) {
                            onChange(settings.copy(theme = ReaderTheme.PEACH))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ThemeChoice("薄荷", ReaderTheme.MINT, Color(0xFFEDF7EF), settings.theme) {
                            onChange(settings.copy(theme = ReaderTheme.MINT))
                        }
                        ThemeChoice("深色", ReaderTheme.DARK, Color(0xFF18161D), settings.theme) {
                            onChange(settings.copy(theme = ReaderTheme.DARK))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("字体", style = MaterialTheme.typography.titleMedium, color = Ink)
                Spacer(Modifier.height(7.dp))
                val builtInFonts = listOf(
                    "思源黑体" to ReaderFont.NOTO_SANS,
                    "系统黑体" to ReaderFont.SYSTEM_SANS,
                    "系统宋体" to ReaderFont.SERIF,
                    "霞鹜文楷" to ReaderFont.LXGW_WENKAI,
                    "粉圆体" to ReaderFont.OPEN_HUNINN,
                    "得意黑" to ReaderFont.SMILEY_SANS,
                    "小薇宋体" to ReaderFont.ZCOOL_XIAOWEI,
                    "马善政毛笔" to ReaderFont.MA_SHAN_ZHENG,
                    "朱雀仿宋·预览" to ReaderFont.ZHUQUE_FANGSONG,
                    "窄体" to ReaderFont.SANS_CONDENSED,
                    "等宽（拉丁）" to ReaderFont.MONOSPACE,
                )
                builtInFonts.chunked(3).forEach { rowFonts ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowFonts.forEach { (label, font) ->
                            FilterChip(
                                selected = (readium || settings.customFontFile == null) && settings.font == font,
                                onClick = { onChange(settings.copy(font = font, customFontFile = null)) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
                if (!readium && customFonts.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(customFonts, key = { it }) { name ->
                            FilterChip(
                                selected = settings.customFontFile == name,
                                onClick = { onChange(settings.copy(customFontFile = name)) },
                                label = { Text(name.substringBeforeLast('.'), modifier = Modifier.widthIn(max = 160.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
                if (!readium) TextButton(onClick = { fontPicker.launch(arrayOf("*/*")) }) {
                    Text("从本机导入字体（TTF / OTF / TTC）")
                }
                Spacer(Modifier.height(18.dp))
                Text("字号", style = MaterialTheme.typography.titleMedium, color = Ink)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { onChange(settings.copy(fontSize = (settings.fontSize - 1f).coerceAtLeast(10f))) }) {
                        Text("A−", style = MaterialTheme.typography.titleMedium)
                    }
                    Text("${settings.fontSize.roundToInt()} sp", color = InkMuted)
                    TextButton(onClick = { onChange(settings.copy(fontSize = (settings.fontSize + 1f).coerceAtMost(56f))) }) {
                        Text("A+", style = MaterialTheme.typography.titleMedium)
                    }
                }
                Text("行距", style = MaterialTheme.typography.titleMedium, color = Ink)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { onChange(settings.copy(lineHeight = (settings.lineHeight - 0.1f).coerceAtLeast(0.8f))) }) {
                        Text("更紧")
                    }
                    Text(String.format("%.1f", settings.lineHeight), color = InkMuted)
                    TextButton(onClick = { onChange(settings.copy(lineHeight = (settings.lineHeight + 0.1f).coerceAtMost(3.5f))) }) {
                        Text("更松")
                    }
                }
                Text(
                    "漫画图片里的字不会随字体或字号变化；小说和文字 EPUB 会即时排版。内置字体缺少的字会回退到思源黑体。",
                    color = InkMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (fixedEpub) {
                Spacer(Modifier.height(18.dp))
                Text("固定版式画面", style = MaterialTheme.typography.titleMedium, color = Ink)
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = settings.fixedFit == FixedFit.WIDTH,
                        onClick = { onChange(settings.copy(fixedFit = FixedFit.WIDTH)) },
                        label = { Text("适宽") },
                    )
                    FilterChip(
                        selected = settings.fixedFit == FixedFit.PAGE,
                        onClick = { onChange(settings.copy(fixedFit = FixedFit.PAGE)) },
                        label = { Text("整页") },
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text("阅读方向", style = MaterialTheme.typography.titleMedium, color = Ink)
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = !rightToLeft,
                        onClick = { onDirection(false) },
                        label = { Text("左起") },
                    )
                    FilterChip(
                        selected = rightToLeft,
                        onClick = { onDirection(true) },
                        label = { Text("右起") },
                    )
                }
            }
            Spacer(Modifier.height(26.dp))
        }
    }
}

@Composable
private fun ThemeChoice(
    label: String,
    theme: ReaderTheme,
    color: Color,
    selected: ReaderTheme,
    onClick: () -> Unit,
) {
    val isSelected = selected == theme
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(color)
                .then(
                    if (isSelected) Modifier.background(Lavender.copy(alpha = 0.28f)) else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (isSelected) Text("✓", color = if (theme == ReaderTheme.DARK) Color.White else LavenderDeep, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (isSelected) LavenderDeep else InkMuted)
    }
}

@Composable
private fun ImmersiveReading() {
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        if (activity == null) return@DisposableEffect onDispose { }
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun Modifier.readerTaps(onTap: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var moved = false
        var last = down.position
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            last = change.position
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
            if (!change.pressed) break
        }
        if (!moved && last != Offset.Unspecified) onTap()
    }
}
