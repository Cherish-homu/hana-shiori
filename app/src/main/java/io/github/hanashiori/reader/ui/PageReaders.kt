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
    // Decode neighbours at the same bounded size used by AsyncImage. Retain
    // only a small window, and cancel abandoned requests on jumps/book changes.
    DisposableEffect(contentDir, visiblePage, display.widthPixels, display.heightPixels) {
        val requests = ((visiblePage - 1)..(visiblePage + 2)).mapNotNull { index ->
            pages.getOrNull(index)?.simpleImage?.let { file ->
                imageLoader.enqueue(coil.request.ImageRequest.Builder(context).data(file)
                    .size(display.widthPixels, display.heightPixels)
                    .scale(coil.size.Scale.FIT).crossfade(false).build())
            }
        }
        onDispose { requests.forEach { it.dispose() } }
    }
    // A native WebView cannot share PageCurl's overlapping canvas pages: the
    // visible clipped page and Android's touch target can be different views.
    if (mode == ReadingMode.HORIZONTAL && pages.any { it.simpleImage == null }) {
        val pager = rememberPagerState(initialPage = start, pageCount = { pages.size })
        LaunchedEffect(pager) {
            snapshotFlow { pager.currentPage }.collect { index ->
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
            modifier = modifier.fillMaxSize(),
        ) { index ->
            FixedPageView(
                page = pages[index], contentDir = contentDir, fit = fit, fillPage = true,
                onTap = onCenterTap,
                onNavigate = { path -> val target = targetFor(path); if (target >= 0) scope.launch { pager.scrollToPage(target) } },
            )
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
            val leftTap = PageCurlConfig.TargetTapInteraction.Config(Rect(0f, 0f, 0.28f, 1f))
            val rightTap = PageCurlConfig.TargetTapInteraction.Config(Rect(0.72f, 0f, 1f, 1f))
            val curlConfig = rememberPageCurlConfig(
                backPageColor = Color.White,
                shadowAlpha = 0.34f,
                tapCustomEnabled = true,
                onCustomTap = { size, point ->
                    if (point.x / size.width.coerceAtLeast(1) in 0.28f..0.72f) {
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
                    fit = fit,
                    fillPage = true,
                    onTap = onCenterTap,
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
                        fit = FixedFit.WIDTH,
                        fillPage = false,
                        onNavigate = { path -> val target = targetFor(path); if (target >= 0) scope.launch { listState.animateScrollToItem(target) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun FixedPageView(
    page: FixedPage,
    contentDir: File,
    fit: FixedFit,
    fillPage: Boolean,
    onNavigate: (String) -> Unit,
    onTap: (() -> Unit)? = null,
) {
    val file = page.simpleImage
    val zoom = remember(page.path) { ZoomState() }
    if (file != null) {
        if (fillPage) {
            Box(
                Modifier.fillMaxSize().background(Color.Black).clipToBounds(),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = file,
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
            Box(
                Modifier.fillMaxSize().background(Color.Black).clipToBounds(),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = file,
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
        }
    } else {
        FixedWebPage(page, contentDir, onNavigate, onTap)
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
private fun FixedWebPage(page: FixedPage, contentDir: File, onNavigate: (String) -> Unit, onTap: (() -> Unit)?) {
    val context = LocalContext.current
    val loader = remember(contentDir) {
        WebViewAssetLoader.Builder()
            .addPathHandler(BOOK_ASSET_PATH, WebViewAssetLoader.InternalStoragePathHandler(context, contentDir))
            .addPathHandler(ASSETS_PATH, WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }
    AndroidView(
        factory = {
            WebView(context).apply {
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
                onTap?.let { addJavascriptInterface(FixedPageTapBridge(this, it), "HanaFixedTap") }
                webViewClient = object : WebViewClientCompat() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        if (onTap != null) view.evaluateJavascript("if(!window.hanaTapBound){window.hanaTapBound=true;document.addEventListener('click',e=>{if(!e.target.closest?.('a[href]'))HanaFixedTap.tap();});}", null)
                    }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        loader.shouldInterceptRequest(request.url)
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
        val pager = rememberPagerState(initialPage = start, pageCount = { pdf.pageCount })
        LaunchedEffect(pager) {
            snapshotFlow { pager.currentPage }.collect { index ->
                onPosition(pagePosition(index, pdf.pageCount))
            }
        }
        LaunchedEffect(jumpRequest) {
            val target = jumpRequest ?: return@LaunchedEffect
            if (target in 0 until pdf.pageCount) pager.animateScrollToPage(target)
            onJumpHandled()
        }
        HorizontalPager(
            state = pager,
            modifier = modifier.fillMaxSize(),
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
            itemsIndexed((0 until pdf.pageCount).toList(), key = { _, p -> p }) { _, index ->
                BoxWithAspect(aspect = 1f / pdf.aspects.getOrElse(index) { 1.4f }) {
                    PdfPageBitmap(
                        pdf = pdf,
                        index = index,
                        widthPx = widthPx,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.FillWidth,
                    )
                }
            }
        }
    }
}

@Composable
private fun BoxWithAspect(aspect: Float, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(aspect.coerceIn(0.25f, 4f))) { content() }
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
    val bitmap by produceState<ImageBitmap?>(initialValue = null, index, widthPx) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            pdf.render(index, widthPx)?.asImageBitmap()
        }
    }
    val current = bitmap
    if (current == null) {
        Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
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

private class FixedPageTapBridge(private val view: WebView, private val onTap: () -> Unit) {
    @android.webkit.JavascriptInterface
    fun tap() { view.post { onTap() } }
}
