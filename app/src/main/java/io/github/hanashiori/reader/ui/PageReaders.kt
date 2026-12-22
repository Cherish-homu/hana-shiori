package io.github.hanashiori.reader.ui

import android.view.View
import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewClientCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import coil.compose.AsyncImage
import coil.imageLoader
import eu.wewox.pagecurl.ExperimentalPageCurlApi
import eu.wewox.pagecurl.config.PageCurlConfig
import eu.wewox.pagecurl.config.rememberPageCurlConfig
import eu.wewox.pagecurl.page.PageCurl
import eu.wewox.pagecurl.page.rememberPageCurlState
import io.github.hanashiori.reader.data.ASSETS_PATH
import io.github.hanashiori.reader.data.BOOK_ASSET_PATH
import io.github.hanashiori.reader.data.FixedFit
import io.github.hanashiori.reader.data.FixedPage
import io.github.hanashiori.reader.data.PdfBook
import io.github.hanashiori.reader.data.ReadingMode
import io.github.hanashiori.reader.data.ReadingPosition
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalPageCurlApi::class)
@Composable
fun FixedReaderContent(
    pages: List<FixedPage>,
    contentDir: File,
    mode: ReadingMode,
    pageCurl: Boolean,
    fit: FixedFit,
    rightToLeft: Boolean,
    initialPage: Int,
    jumpRequest: Int?,
    onJumpHandled: () -> Unit,
    onCenterTap: () -> Unit,
    onPosition: (ReadingPosition) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (pages.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Text("这本书没有可显示的页面", color = Color.White)
        }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun targetFor(path: String): Int = pages.indexOfFirst { it.path == path }.also {
        if (it < 0) android.widget.Toast.makeText(context, "链接目标不在本书的阅读页序中", android.widget.Toast.LENGTH_SHORT).show()
    }
    val start = initialPage.coerceIn(0, pages.lastIndex)
    var visiblePage by remember(contentDir) { mutableStateOf(start) }
    val imageLoader = context.imageLoader
    val display = context.resources.displayMetrics
    // Keep overlapping requests alive when the window advances. The pager
    // already composes the adjacent pages, so warm only the next outer pair.
    val pagerMode = mode == ReadingMode.HORIZONTAL && (!pageCurl || remember(pages) { pages.any { it.simpleImage == null } })
    val offsets = if (pagerMode) listOf(-2, 2, 3) else listOf(-1, 1, 2)
    for (offset in offsets) {
        val file = pages.getOrNull(visiblePage + offset)?.simpleImage ?: continue
        key(visiblePage + offset) {
            DisposableEffect(file, display.widthPixels, display.heightPixels) {
                val request = imageLoader.enqueue(pageRequest(context, file, display.widthPixels, display.heightPixels))
                onDispose { request.dispose() }
            }
        }
    }
    // A native WebView cannot share PageCurl's overlapping canvas pages: the
    // visible clipped page and Android's touch target can be different views.
    val centerTap by rememberUpdatedState(onCenterTap)
    if (pagerMode) {
        val pager = rememberPagerState(initialPage = start, pageCount = { pages.size })
        LaunchedEffect(pager) {
            snapshotFlow { pager.settledPage }.collect { index ->
                visiblePage = index
                onPosition(ReadingPosition(
                    fraction = if (pages.size <= 1) 0f else index.toFloat() / (pages.size - 1),
                    page = index, spine = pages[index].spineIndex, label = pages[index].label,
                ))
            }
        }
        LaunchedEffect(jumpRequest) {
            val target = jumpRequest ?: return@LaunchedEffect
            if (target in pages.indices) pager.scrollToPage(target)
            onJumpHandled()
        }
        HorizontalPager(
            state = pager, reverseLayout = rightToLeft, beyondViewportPageCount = 1,
            userScrollEnabled = pageCurl || pages[pager.settledPage].simpleImage == null,
            modifier = modifier.fillMaxSize().quickSwipe(pager, rightToLeft,
                !pageCurl && pages[pager.settledPage].simpleImage != null) { centerTap() },
        ) { index ->
            val taps = if (!pageCurl || pages[index].simpleImage == null) Modifier else Modifier.pointerInput(pager, rightToLeft) {
                detectTapGestures { point ->
                    val x = point.x / size.width.coerceAtLeast(1)
                    if (x in LEFT_EDGE..RIGHT_EDGE) centerTap()
                    else scope.launch {
                        val delta = if ((x > RIGHT_EDGE) != rightToLeft) 1 else -1
                        val target = pager.currentPage + delta
                        if (target in pages.indices) pager.scrollToPage(target)
                    }
                }
            }
            Box(Modifier.fillMaxSize().then(taps)) {
                FixedPageView(
                    page = pages[index], contentDir = contentDir,
                    onTap = { x ->
                        val step = tapStep(x) * (if (rightToLeft) -1 else 1)
                        val target = index + step
                        if (step == 0) centerTap()
                        else if (target in pages.indices && index == pager.currentPage) {
                            scope.launch { pager.scrollToPage(target) }
                        }
                    },
                    onNavigate = { path -> val target = targetFor(path); if (target >= 0) scope.launch { pager.scrollToPage(target) } },
                )
            }
        }
    } else if (mode == ReadingMode.HORIZONTAL) {
        key(rightToLeft) {
            val stableStart = remember(pages.size, rightToLeft) { start }
            val curl = rememberPageCurlState(initialCurrent = stableStart)
            val rtlForward = PageCurlConfig.StartEndDragInteraction.Config(
                start = Rect(0f, 0f, 0.5f, 1f),
                end = Rect(0.5f, 0f, 1f, 1f),
            )
            val rtlBackward = PageCurlConfig.StartEndDragInteraction.Config(
                start = Rect(0.5f, 0f, 1f, 1f),
                end = Rect(0f, 0f, 0.5f, 1f),
            )
            val leftTap = PageCurlConfig.TargetTapInteraction.Config(Rect(0f, 0f, LEFT_EDGE, 1f))
            val rightTap = PageCurlConfig.TargetTapInteraction.Config(Rect(RIGHT_EDGE, 0f, 1f, 1f))
            val curlConfig = rememberPageCurlConfig(
                backPageColor = Color.White,
                shadowAlpha = 0.34f,
                tapCustomEnabled = true,
                onCustomTap = { size, point ->
                    if (point.x / size.width.coerceAtLeast(1) in LEFT_EDGE..RIGHT_EDGE) {
                        onCenterTap()
                        true
                    } else {
                        false
                    }
                },
                tapInteraction = if (rightToLeft) {
                    PageCurlConfig.TargetTapInteraction(forward = leftTap, backward = rightTap)
                } else {
                    PageCurlConfig.TargetTapInteraction(forward = rightTap, backward = leftTap)
                },
                dragInteraction = if (rightToLeft) {
                    PageCurlConfig.StartEndDragInteraction(forward = rtlForward, backward = rtlBackward)
                } else {
                    PageCurlConfig.StartEndDragInteraction()
                },
            )
            LaunchedEffect(curl) {
                snapshotFlow { curl.current }.collect { index ->
                    visiblePage = index
                    onPosition(
                        ReadingPosition(
                            fraction = if (pages.size <= 1) 0f else index.toFloat() / (pages.size - 1),
                            page = index,
                            spine = pages[index].spineIndex,
                            label = pages[index].label,
                        ),
                    )
                }
            }
            LaunchedEffect(jumpRequest) {
                val target = jumpRequest ?: return@LaunchedEffect
                if (target in pages.indices) curl.snapTo(target)
                onJumpHandled()
            }
            PageCurl(
                count = pages.size,
                state = curl,
                config = curlConfig,
                modifier = modifier.fillMaxSize(),
            ) { index ->
                FixedPageView(
                    page = pages[index],
                    contentDir = contentDir,
                    onTap = { onCenterTap() },
                    onNavigate = { path -> val target = targetFor(path); if (target >= 0) scope.launch { curl.snapTo(target) } },
                )
            }
        }
    } else {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = start)
        LaunchedEffect(listState) {
            snapshotFlow { listState.firstVisibleItemIndex }.collect { index ->
                val ix = index.coerceIn(0, pages.lastIndex)
                visiblePage = ix
                onPosition(
                    ReadingPosition(
                        fraction = if (pages.size <= 1) 0f else ix.toFloat() / (pages.size - 1),
                        page = ix,
                        spine = pages[ix].spineIndex,
                        label = pages[ix].label,
                    ),
                )
            }
        }
        LaunchedEffect(jumpRequest) {
            val target = jumpRequest ?: return@LaunchedEffect
            if (target in pages.indices) listState.animateScrollToItem(target)
            onJumpHandled()
        }
        LazyColumn(state = listState, modifier = modifier.fillMaxSize().background(Color.Black)) {
            itemsIndexed(pages, key = { _, p -> p.spineIndex }) { _, page ->
                Box(Modifier.fillMaxWidth().aspectRatio(page.aspect)) {
                    FixedPageView(
                        page = page,
                        contentDir = contentDir,
                        onNavigate = { path -> val target = targetFor(path); if (target >= 0) scope.launch { listState.animateScrollToItem(target) } },
                    )
                }
            }
        }
    }
}

// Use the same size and cache identity for prefetch and display. A different
// viewport constraint otherwise starts a second decode while turning the page.
private fun pageRequest(context: android.content.Context, file: File, width: Int, height: Int) =
    coil.request.ImageRequest.Builder(context).data(file)
        .size(width, height).scale(coil.size.Scale.FIT)
        .precision(coil.size.Precision.EXACT).crossfade(false).build()

@Composable
private fun FixedPageView(
    page: FixedPage,
    contentDir: File,
    onNavigate: (String) -> Unit,
    onTap: ((Float) -> Unit)? = null,
) {
    val file = page.simpleImage
    val zoom = remember(page.path) { ZoomState() }
    if (file != null) {
        val context = LocalContext.current
        val display = context.resources.displayMetrics
        val model = remember(file, display.widthPixels, display.heightPixels) {
            pageRequest(context, file, display.widthPixels, display.heightPixels)
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black).clipToBounds(),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = model,
                contentDescription = page.label,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom.scale
                        scaleY = zoom.scale
                        translationX = zoom.offset.x
                        translationY = zoom.offset.y
                    }
                    .pinchZoom(zoom),
            )
        }
    } else {
        FixedWebPage(page, contentDir, onNavigate, onTap)
    }
}

// Wait for the zoom handler to consume multi-touch and pan gestures.
// Commit once on release so a flick never redraws two full-size pages per frame.
private fun Modifier.quickSwipe(pager: PagerState, rtl: Boolean, enabled: Boolean, tapsOnly: Boolean = false, center: () -> Unit): Modifier {
    if (!enabled) return this
    return pointerInput(pager, rtl, tapsOnly) {
        kotlinx.coroutines.coroutineScope {
            pageGestures(rtl, tapsOnly, center) { step ->
                launch {
                    val target = pager.currentPage + step
                    if (target in 0 until pager.pageCount) pager.scrollToPage(target)
                }
            }
        }
    }
}

internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.pageGestures(
    rtl: Boolean, tapsOnly: Boolean, center: () -> Unit, onStep: (Int) -> Unit,
) {
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false)
        var moved = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.singleOrNull() ?: break
            if (change.id != first.id || (change.pressed && change.isConsumed)) break
            val delta = change.position - first.position
            if (delta.getDistance() > viewConfiguration.touchSlop) moved = true
            if (!change.pressed) {
                val elapsed = change.uptimeMillis - first.uptimeMillis
                val swipe = swipeStep(delta.x, delta.y, size.width.toFloat(), density, elapsed)
                val step = when {
                    !tapsOnly && swipe != 0 -> swipe
                    moved || elapsed >= viewConfiguration.longPressTimeoutMillis -> 0
                    else -> tapStep(first.position.x / size.width.coerceAtLeast(1)).also { if (it == 0) center() }
                }
                if (step != 0) onStep(if (rtl) -step else step)
            }
        } while (change.pressed)
    }
}

private class ZoomState {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
}

private fun Modifier.pinchZoom(zoom: ZoomState): Modifier = pointerInput(zoom) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var transforming = zoom.scale > 1f
        do {
            val event = awaitPointerEvent()
            val pressed = event.changes.count { it.pressed }
            if (pressed >= 2) {
                val newScale = (zoom.scale * event.calculateZoom()).coerceIn(1f, 4f)
                val pan = event.calculatePan()
                val maxX = ((newScale - 1f) * size.width / 2f).coerceAtLeast(0f)
                val maxY = ((newScale - 1f) * size.height / 2f).coerceAtLeast(0f)
                zoom.scale = newScale
                zoom.offset = if (newScale <= 1.001f) {
                    Offset.Zero
                } else {
                    Offset(
                        (zoom.offset.x + pan.x).coerceIn(-maxX, maxX),
                        (zoom.offset.y + pan.y).coerceIn(-maxY, maxY),
                    )
                }
                event.changes.forEach { it.consume() }
                transforming = true
            } else if (transforming && zoom.scale > 1f) {
                val pan = event.calculatePan()
                val maxX = ((zoom.scale - 1f) * size.width / 2f).coerceAtLeast(0f)
                val maxY = ((zoom.scale - 1f) * size.height / 2f).coerceAtLeast(0f)
                zoom.offset = Offset(
                    (zoom.offset.x + pan.x).coerceIn(-maxX, maxX),
                    (zoom.offset.y + pan.y).coerceIn(-maxY, maxY),
                )
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

@Composable
private fun FixedWebPage(page: FixedPage, contentDir: File, onNavigate: (String) -> Unit, onTap: ((Float) -> Unit)?) {
    val context = LocalContext.current
    val currentTap by rememberUpdatedState(onTap)
    val loader = remember(contentDir) {
        WebViewAssetLoader.Builder()
            .addPathHandler(BOOK_ASSET_PATH, WebViewAssetLoader.InternalStoragePathHandler(context, contentDir))
            .addPathHandler(ASSETS_PATH, WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }
    AndroidView(
        factory = {
            WebView(context).apply {
                settings.blockNetworkLoads = true
                // Fixed HTML pages must render inside the pager's clipping
                // bounds, including when a neighbour is being composed.
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                setBackgroundColor(android.graphics.Color.BLACK)
                overScrollMode = View.OVER_SCROLL_NEVER
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                }
                if (page.viewportWidth > 0) {
                    val width = context.resources.displayMetrics.widthPixels
                    setInitialScale((width * 100f / page.viewportWidth).roundToInt().coerceAtLeast(1))
                }
                onTap?.let { addJavascriptInterface(FixedPageTapBridge(this) { x -> currentTap?.invoke(x) }, "HanaFixedTap") }
                webViewClient = object : WebViewClientCompat() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        if (onTap != null) view.evaluateJavascript("""
                            if (!window.hanaTapBound) {
                                window.hanaTapBound = true;
                                document.addEventListener('click', e => {
                                    if (e.defaultPrevented || e.target.closest?.('a[href],button,input,select,textarea')) return;
                                    if (window.getSelection()?.isCollapsed === false) return;
                                    const v = window.visualViewport;
                                    const x = v ? (e.clientX - v.offsetLeft) / v.width : e.clientX / innerWidth;
                                    HanaFixedTap.tap(x);
                                });
                            }
                        """.trimIndent(), null)
                    }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        loader.shouldInterceptRequest(request.url) ?: WebResourceResponse("text/plain", "UTF-8", null)
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame) return false
                        val url = request.url.toString()
                        if (url.startsWith(io.github.hanashiori.reader.data.ASSET_HOST + BOOK_ASSET_PATH)) {
                            val path = request.url.path.orEmpty().removePrefix(BOOK_ASSET_PATH)
                            if (path == page.path) return false
                            onNavigate(path)
                        } else if (request.hasGesture()) openReaderLink(context, url)
                        return true
                    }
                }
                loadUrl(io.github.hanashiori.reader.data.EpubParser.assetUrl(page.path))
            }
        },
        modifier = Modifier.fillMaxSize().clipToBounds(),
        onRelease = { it.removeJavascriptInterface("HanaFixedTap"); it.stopLoading(); it.destroy() },
    )
}

@Composable
fun PdfReaderContent(
    pdf: PdfBook,
    mode: ReadingMode,
    animated: Boolean,
    onCenterTap: () -> Unit,
    initialPage: Int,
    jumpRequest: Int?,
    onJumpHandled: () -> Unit,
    onPosition: (ReadingPosition) -> Unit,
    modifier: Modifier = Modifier,
) {
    val start = initialPage.coerceIn(0, (pdf.pageCount - 1).coerceAtLeast(0))
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val widthPx = with(density) { configuration.screenWidthDp.dp.toPx() }.toInt().coerceIn(720, 1600)
    if (mode == ReadingMode.HORIZONTAL) {
        val centerTap by rememberUpdatedState(onCenterTap)
        val pager = rememberPagerState(initialPage = start, pageCount = { pdf.pageCount })
        LaunchedEffect(pager) {
            snapshotFlow { pager.settledPage }.collect { index ->
                onPosition(pagePosition(index, pdf.pageCount))
            }
        }
        LaunchedEffect(jumpRequest) {
            val target = jumpRequest ?: return@LaunchedEffect
            if (target in 0 until pdf.pageCount) pager.scrollToPage(target)
            onJumpHandled()
        }
        HorizontalPager(
            state = pager,
            userScrollEnabled = animated,
            modifier = modifier.fillMaxSize().quickSwipe(pager, false, true, tapsOnly = animated) { centerTap() },
            beyondViewportPageCount = 1,
            pageSpacing = 0.dp,
        ) { index ->
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                PdfPageBitmap(
                    pdf = pdf,
                    index = index,
                    widthPx = widthPx,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
        }
    } else {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = start)
        LaunchedEffect(listState) {
            snapshotFlow { listState.firstVisibleItemIndex }.collect { index ->
                onPosition(pagePosition(index.coerceIn(0, (pdf.pageCount - 1).coerceAtLeast(0)), pdf.pageCount))
            }
        }
        LaunchedEffect(jumpRequest) {
            val target = jumpRequest ?: return@LaunchedEffect
            if (target in 0 until pdf.pageCount) listState.animateScrollToItem(target)
            onJumpHandled()
        }
        LazyColumn(state = listState, modifier = modifier.fillMaxSize().background(Color.Black)) {
            items(pdf.pageCount) { index ->
                PdfPageBitmap(
                    pdf = pdf,
                    index = index,
                    widthPx = widthPx,
                    modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.FillWidth,
                )
            }
        }
    }
}

private fun pagePosition(index: Int, count: Int) = ReadingPosition(
    fraction = if (count <= 1) 0f else index.toFloat() / (count - 1),
    page = index,
    spine = index,
    label = "第 ${index + 1} 页",
)

@Composable
private fun PdfPageBitmap(
    pdf: PdfBook,
    index: Int,
    widthPx: Int,
    modifier: Modifier,
    contentScale: ContentScale,
) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, pdf, index, widthPx) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            pdf.render(index, widthPx)?.asImageBitmap()
        }
    }
    val current = bitmap
    if (current == null) {
        val loading = if (contentScale == ContentScale.FillWidth) modifier.aspectRatio(1f / 1.4f) else modifier
        Box(loading.background(Color.Black), contentAlignment = Alignment.Center) {
            androidx.compose.material3.CircularProgressIndicator(
                color = Color(0xFFC7B5FF),
                modifier = Modifier.width(28.dp).height(28.dp),
            )
        }
    } else {
        Image(
            bitmap = current,
            contentDescription = "第 ${index + 1} 页",
            modifier = modifier,
            contentScale = contentScale,
        )
    }
}

private class FixedPageTapBridge(private val view: WebView, private val onTap: (Float) -> Unit) {
    @android.webkit.JavascriptInterface
    fun tap(x: Float) { if (x in 0f..1f) view.post { onTap(x) } }
}
