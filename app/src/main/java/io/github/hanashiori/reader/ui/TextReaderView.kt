package io.github.hanashiori.reader.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import eu.wewox.pagecurl.ExperimentalPageCurlApi
import eu.wewox.pagecurl.config.PageCurlConfig
import eu.wewox.pagecurl.config.rememberPageCurlConfig
import eu.wewox.pagecurl.page.PageCurl
import eu.wewox.pagecurl.page.rememberPageCurlState
import io.github.hanashiori.reader.data.ASSETS_PATH
import io.github.hanashiori.reader.data.ASSET_HOST
import io.github.hanashiori.reader.data.BOOK_ASSET_PATH
import io.github.hanashiori.reader.data.EpubParser
import io.github.hanashiori.reader.data.PREVIEW_PATH
import io.github.hanashiori.reader.data.ReaderPreviews
import io.github.hanashiori.reader.data.ReaderSettings
import io.github.hanashiori.reader.data.ReaderFont
import io.github.hanashiori.reader.data.ReaderTheme
import io.github.hanashiori.reader.data.ReadingMode
import io.github.hanashiori.reader.data.ReadingPosition
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs

private data class ReaderLink(val left: Float, val top: Float, val right: Float, val bottom: Float, val spine: Int, val fragment: String, val note: String, val href: String, val missing: Boolean) {
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

internal fun openReaderLink(context: android.content.Context, href: String) {
    val uri = android.net.Uri.parse(href)
    if (uri.scheme?.lowercase() !in setOf("http", "https", "mailto")) {
        android.widget.Toast.makeText(context, "不支持这条链接，或链接目标不存在", android.widget.Toast.LENGTH_SHORT).show();return
    }
    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
        .onFailure { android.widget.Toast.makeText(context, "没有可打开该链接的应用", android.widget.Toast.LENGTH_SHORT).show() }
}

class TextReaderHandle {
    var webView: WebView? = null
        private set
    private var nextCaptureId = 0
    private val restoreCallbacks = mutableMapOf<Int, () -> Unit>()
    private val captureCallbacks = mutableMapOf<Int, (Int, Bitmap?, String) -> Unit>()
    private var navigator: ((String) -> Unit)? = null
    fun setNavigator(value: ((String) -> Unit)?) { navigator = value }
    private fun navigate(expression: String) { navigator?.invoke(expression) ?: evaluate(expression + ";") }
    fun goLink(spine: Int, fragment: String) = navigate("Hana.goLink?Hana.goLink($spine,${JSONObject.quote(fragment)}):Hana.goAnchor(${JSONObject.quote(fragment)})")
    fun backLink() = navigate("Hana.backLink?Hana.backLink():false")
    private var pageTurner: ((Int) -> Unit)? = null

    fun attach(view: WebView?) {
        webView = view
        if (view == null) {
            synchronized(captureCallbacks) { captureCallbacks.clear() }
            synchronized(restoreCallbacks) { restoreCallbacks.clear() }
        }
    }

    fun evaluate(script: String) {
        webView?.evaluateJavascript(script, null)
    }

    fun goPercent(value: Float) = navigate("Hana.navigatePercent?Hana.navigatePercent(${value.coerceIn(0f, 1f)}):Hana.goPercent(${value.coerceIn(0f, 1f)})")
    fun goChapter(index: Int) = navigate("Hana.goLink?Hana.goLink($index,''):Hana.goChapter($index)")
    fun goPosition(spine: Int, fraction: Float) = navigate("Hana.navigatePosition?Hana.navigatePosition($spine,${fraction.coerceIn(0f, 1f)}):Hana.goPosition($spine,${fraction.coerceIn(0f, 1f)})")
    fun goAnchor(anchor: String) = navigate("Hana.goAnchor(${JSONObject.quote(anchor)})")
    fun nextPage() {
        val turner = pageTurner
        if (turner != null) turner(1) else evaluate("Hana.nextPage();")
    }

    fun prevPage() {
        val turner = pageTurner
        if (turner != null) turner(-1) else evaluate("Hana.prevPage();")
    }

    fun setPageTurner(turner: ((Int) -> Unit)?) {
        pageTurner = turner
    }

    fun goCurlPage(page: Int) = evaluate("Hana.goGlobalPage($page);")

    fun restoreCurlPage(page: Int) = evaluate("Hana.goGlobalPage($page,true);")

    fun beginCurlSnapshotBatch() = evaluate("Hana.beginPageSnapshots();")

    fun endCurlSnapshotBatch(page: Int) = evaluate("Hana.endPageSnapshots($page);")

    fun restorePosition(position: ReadingPosition, callback: () -> Unit) {
        val id = ++nextCaptureId
        synchronized(restoreCallbacks) { restoreCallbacks.clear(); restoreCallbacks[id] = callback }
        val p = position
        evaluate("if(Hana.restoreStartPosition)Hana.restoreStartPosition(${p.spine},${p.page},${p.spineFraction},${p.fraction},$id);else {if(Hana.setStartPosition)Hana.setStartPosition(${p.spine},${p.page},${p.spineFraction},${p.fraction});else Hana.goPercent(${p.fraction});setTimeout(()=>HanaCapture.restored($id),300);}")
    }

    fun onPositionRestored(id: Int) {
        val view = webView ?: return
        view.post {
            if (webView !== view) return@post
            view.postVisualStateCallback(id.toLong(), object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (webView === view) synchronized(restoreCallbacks) { restoreCallbacks.remove(id) }?.invoke()
                }
            })
        }
    }

    fun cancelCaptures() { synchronized(captureCallbacks) { captureCallbacks.clear() } }

    fun capturePage(page: Int, callback: (Int, Bitmap?, String) -> Unit) {
        val view = webView
        if (view == null) {
            callback(page, null, "[]")
            return
        }
        val id = synchronized(captureCallbacks) {
            (++nextCaptureId).also { captureCallbacks[it] = callback }
        }
        view.evaluateJavascript("Hana.preparePageSnapshot($page,$id);", null)
    }

    fun onPageCaptureReady(id: Int, page: Int, links: String = "[]") {
        val view = webView ?: return
        view.post {
            view.postVisualStateCallback(id.toLong(), object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    val callback = synchronized(captureCallbacks) { captureCallbacks.remove(id) } ?: return
                    val bitmap = runCatching {
                        if (page < 0 || view.width <= 0 || view.height <= 0) return@runCatching null
                        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { image ->
                            view.draw(Canvas(image))
                        }
                    }.getOrNull()
                    callback(page, bitmap, links)
                }
            })
        }
    }

}

private class PageCaptureBridge(private val handle: TextReaderHandle) {
    @JavascriptInterface
    fun ready(requestId: Int, page: Int) = handle.onPageCaptureReady(requestId, page)

    @JavascriptInterface
    fun readyWithLinks(requestId: Int, page: Int, links: String) = handle.onPageCaptureReady(requestId, page, links)

    @JavascriptInterface
    fun restored(requestId: Int) = handle.onPositionRestored(requestId)
}

@OptIn(ExperimentalPageCurlApi::class)
@Composable
fun TextReaderView(
    contentDir: File,
    settings: ReaderSettings,
    initialFraction: Float,
    initialSpine: Int,
    initialPage: Int,
    initialSpineFraction: Float,
    rightToLeft: Boolean,
    handle: TextReaderHandle,
    modifier: Modifier = Modifier,
    onTap: (Float) -> Unit,
    onPosition: (ReadingPosition) -> Unit,
) {
    val context = LocalContext.current
    val customFontsDirectory = remember(context) { File(context.filesDir, "fonts").apply { mkdirs() } }
    val loader = remember(contentDir) {
        WebViewAssetLoader.Builder()
            .addPathHandler(PREVIEW_PATH, ReaderPreviews(context, contentDir))
            .addPathHandler(BOOK_ASSET_PATH, WebViewAssetLoader.InternalStoragePathHandler(context, contentDir))
            .addPathHandler(ASSETS_PATH, WebViewAssetLoader.AssetsPathHandler(context))
            .addPathHandler("/custom-fonts/", WebViewAssetLoader.InternalStoragePathHandler(context, customFontsDirectory))
            .build()
    }
    var ready by remember(contentDir) { mutableStateOf(false) }
    val requestedInitialPosition = remember(contentDir) {
        ReadingPosition(
            fraction = initialFraction,
            page = initialPage,
            spine = initialSpine,
            spineFraction = initialSpineFraction,
        )
    }
    var initialRestorePending by remember(contentDir) { mutableStateOf(true) }
    val useCurl = settings.mode == ReadingMode.HORIZONTAL && settings.pageCurl
    var currentPosition by remember(contentDir) { mutableStateOf(requestedInitialPosition) }
    var layoutKey by remember(contentDir) { mutableStateOf("") }
    var curlPageCount by remember(contentDir) { mutableIntStateOf(1) }
    var pointerPressed by remember(contentDir) { mutableStateOf(false) }
    var curlGestureActive by remember(contentDir) { mutableStateOf(false) }
    var userCurlOrigin by remember(contentDir) { mutableIntStateOf(-1) }
    var snapshotBusy by remember(contentDir) { mutableStateOf(false) }
    var turnHint by remember(contentDir) { mutableStateOf(false) }
    var curlReady by remember(contentDir) { mutableStateOf(false) }
    var pendingCurlPage by remember(contentDir) { mutableIntStateOf(-1) }
    var externalCurlPage by remember(contentDir) { mutableIntStateOf(-1) }
    val snapshots = remember(contentDir) { mutableStateMapOf<Int, ImageBitmap>() }
    val snapshotLinks = remember(contentDir) { mutableStateMapOf<Int, List<ReaderLink>>() }
    val captureJob = remember(contentDir) { arrayOfNulls<Job>(1) }
    val navigationId = remember(contentDir) { intArrayOf(0) }
    var snapshotAttempt by remember(contentDir) { mutableIntStateOf(0) }
    var snapshotFailures by remember(contentDir) { mutableIntStateOf(0) }
    var loadFailed by remember(contentDir) { mutableStateOf(false) }
    var navigationPending by remember(contentDir) { mutableStateOf(false) }
    var showLinkBack by remember(contentDir) { mutableStateOf(false) }
    var noteText by remember(contentDir) { mutableStateOf<String?>(null) }
    val stableInitialCurlPage = remember(contentDir) { initialPage.coerceAtLeast(0) }
    val curlState = key(contentDir) { rememberPageCurlState(initialCurrent = stableInitialCurlPage) }
    val coroutineScope = rememberCoroutineScope()
    val currentOnTap by rememberUpdatedState(onTap)
    val canTurn by rememberUpdatedState(curlReady && !navigationPending && curlState.current == currentPosition.page && curlState.progress == 0f)
    val currentOnPosition by rememberUpdatedState(onPosition)
    val onMetrics by rememberUpdatedState<(ReadingPosition, Int) -> Unit> { next, pageCount ->
        curlPageCount = pageCount.coerceAtLeast(1)
        if (next.page != currentPosition.page) userCurlOrigin = -1
        currentPosition = next
        if (useCurl) {
            if (pendingCurlPage == next.page) pendingCurlPage = -1
            else externalCurlPage = next.page
        }
        if (!initialRestorePending) currentOnPosition(next)
    }
    val onCurlTap by rememberUpdatedState<(Float, Float) -> Unit> { x, y ->
        val link = snapshotLinks[currentPosition.page]?.firstOrNull { it.contains(x, y) }
        when {
            link == null -> currentOnTap(x)
            link.note.isNotBlank() -> noteText = link.note
            link.spine >= 0 -> handle.goLink(link.spine, link.fragment)
            link.missing -> android.widget.Toast.makeText(context, "这条链接的目标文件不存在或不属于可阅读页面", android.widget.Toast.LENGTH_SHORT).show()
            else -> openReaderLink(context, link.href)
        }
    }
    val bg = readerColors(settings.theme).first

    Box(modifier = modifier) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            WebView(context).apply {
                this.settings.blockNetworkLoads = true
                setBackgroundColor(bg)
                overScrollMode = View.OVER_SCROLL_NEVER
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                this.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    useWideViewPort = true
                    loadWithOverviewMode = false
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                    mediaPlaybackRequiresUserGesture = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }
                val bridge = ReaderBridge(
                    webView = this,
                    onTap = { x -> currentOnTap(x) },
                    onNavigation = { navigationPending = it },
                    onHistory = { showLinkBack = it > 0 },
                    onNote = { noteText = it },
                    onLayout = { next ->
                        if (layoutKey != next) {
                            userCurlOrigin = -1
                            layoutKey = next
                            snapshots.clear(); snapshotLinks.clear()
                        }
                    },
                    onPosition = { percent, chapter, label, page, pages, spineFraction ->
                        val next = ReadingPosition(
                            fraction = percent.toFloat().coerceIn(0f, 1f),
                            page = page,
                            spine = chapter,
                            label = label,
                            spineFraction = spineFraction.toFloat().coerceIn(0f, 1f),
                        )
                        onMetrics(next, pages)
                    },
                )
                addJavascriptInterface(bridge, "HanaPos")
                addJavascriptInterface(PageCaptureBridge(handle), "HanaCapture")
                webViewClient = object : WebViewClientCompat() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse? = loader.shouldInterceptRequest(request.url) ?: WebResourceResponse("text/plain", "UTF-8", null)

                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean = !request.url.toString().startsWith(ASSET_HOST)

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        ready = true
                    }
                }
                loadUrl(EpubParser.assetUrl("hana-reader.html"))
                handle.attach(this)
            }
        },
        onRelease = {
            it.removeJavascriptInterface("HanaPos")
            it.removeJavascriptInterface("HanaCapture")
            handle.attach(null)
            it.destroy()
        },
    )
    }

    LaunchedEffect(ready, settings.mode, useCurl, rightToLeft, settings.theme, settings.font, settings.customFontFile, settings.fontSize, settings.lineHeight) {
        if (!ready) return@LaunchedEffect
        curlReady = false
        externalCurlPage = -1
        pendingCurlPage = -1
        snapshotFailures = 0
        turnHint = false
        loadFailed = false
        snapshots.clear(); snapshotLinks.clear()
        val webView = handle.webView ?: return@LaunchedEffect
        val restorePosition = if (initialRestorePending) requestedInitialPosition else currentPosition
        val (bgColor, fg, accent) = readerColors(settings.theme)
        webView.setBackgroundColor(bgColor)
        val script = buildString {
            append("Hana.setStyle(")
                .append(settings.fontSize)
                .append(',')
                .append(settings.lineHeight)
                .append(',')
                .append(JSONObject.quote(bgColor.toCssHex()))
                .append(',')
                .append(JSONObject.quote(fg.toCssHex()))
                .append(',')
                .append(JSONObject.quote(accent.toCssHex()))
                .append(',')
                .append(JSONObject.quote(settings.customFontFile?.let { "custom:$it" } ?: settings.font.cssFamily()))
                .append(");")
            append("Hana.direct=").append(settings.mode == ReadingMode.HORIZONTAL && !useCurl)
                .append(";Hana.rtl=").append(rightToLeft).append(";")
            append("Hana.setMode('")
                .append(if (settings.mode == ReadingMode.HORIZONTAL) "horizontal" else "vertical")
                .append("');")
        }
        webView.evaluateJavascript(script, null)
        val restored = withTimeoutOrNull(15000) {
            suspendCancellableCoroutine<Boolean> { continuation ->
                handle.restorePosition(restorePosition) {
                    if (continuation.isActive) continuation.resume(true)
                }
            }
        } ?: false
        if (!restored || handle.webView !== webView) { loadFailed = true; return@LaunchedEffect }
        initialRestorePending = false
        curlReady = true
    }

    DisposableEffect(contentDir, handle) {
        handle.setNavigator { expression ->
            coroutineScope.launch {
                navigationPending = true
                userCurlOrigin = -1
                captureJob[0]?.cancelAndJoin()
                snapshots.clear(); snapshotLinks.clear()
                val id = ++navigationId[0]
                handle.evaluate("window.hanaNativeNavigation=$id;Promise.resolve().then(()=>($expression)).catch(()=>HanaPos.notice('链接跳转失败，请重试')).finally(()=>{if(window.hanaNativeNavigation===$id)HanaPos.navigation(false);});")
            }
        }
        onDispose { handle.setNavigator(null) }
    }

    DisposableEffect(useCurl, rightToLeft, curlState) {
        if (useCurl) {
            handle.setPageTurner { delta ->
                coroutineScope.launch {
                    val target = curlState.current + delta
                    if (canTurn &&
                        snapshots.containsKey(curlState.current) && snapshots.containsKey(target)) {
                        // A cached turn can interrupt speculative captures. End
                        // the snapshot batch before navigation so JS reports the
                        // committed page instead of restoring the old position.
                        captureJob[0]?.cancelAndJoin()
                        if (!canTurn) return@launch
                        turnHint = false
                        userCurlOrigin = currentPosition.page
                        if (delta > 0) curlState.next() else curlState.prev()
                    } else if (target in 0 until curlPageCount) turnHint = true
                }
            }
        } else {
            handle.setPageTurner(null)
        }
        onDispose { handle.setPageTurner(null) }
    }

    LaunchedEffect(useCurl, curlReady, externalCurlPage, curlPageCount) {
        if (!useCurl || !curlReady || externalCurlPage < 0) return@LaunchedEffect
        val page = externalCurlPage.coerceIn(0, curlPageCount - 1)
        // PageCurl 1.5.1 updates its max in layout, after composition. Let that
        // finish before snapTo, and suppress index feedback until it completes.
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        if (curlState.current != page) curlState.snapTo(page)
        externalCurlPage = -1
    }

    LaunchedEffect(useCurl, curlReady) {
        if (!useCurl || !curlReady) return@LaunchedEffect
        // The initial curl index may have been clamped while count was still 1.
        // Only subsequent index changes represent a turn; restoration owns startup.
        var first = true
        snapshotFlow { curlState.current }.distinctUntilChanged().collect { index ->
            if (first) { first = false; return@collect }
            val page = index.coerceIn(0, curlPageCount - 1)
            if (externalCurlPage < 0 && userCurlOrigin >= 0 &&
                currentPosition.page == userCurlOrigin && abs(page - userCurlOrigin) == 1) {
                userCurlOrigin = -1
                pendingCurlPage = page
                handle.goCurlPage(page)
            } else if (externalCurlPage < 0 && pendingCurlPage < 0 && page != currentPosition.page) {
                // A cancelled PageCurl 1.5.1 settle can still invoke onChange
                // from its finally block. Unarmed changes must not leave the
                // visible curl page different from the persisted position.
                externalCurlPage = currentPosition.page
            }
        }
    }

    LaunchedEffect(
        ready,
        curlReady,
        useCurl,
        settings.theme,
        settings.font,
        settings.customFontFile,
        settings.fontSize,
        settings.lineHeight,
        rightToLeft,
    ) {
        if (!ready || !useCurl) return@LaunchedEffect
        var previousPage = -1
        var direction = 1
        snapshotFlow { Triple(if (curlReady && !navigationPending) currentPosition.page else -1, curlPageCount, layoutKey) to snapshotAttempt }
            .distinctUntilChanged()
            .collectLatest { (request, _) ->
                val (requestedPage, _, _) = request
                if (requestedPage < 0) return@collectLatest
                captureJob[0] = currentCoroutineContext().job
                val page = requestedPage.coerceIn(0, curlPageCount - 1)
                if (page != previousPage) direction = if (page < previousPage) -1 else 1
                previousPage = page
                val view = handle.webView ?: return@collectLatest
                val bytesPerPage = view.width.toLong() * view.height * 4
                val keep = curlSnapshotPages(page, curlPageCount, direction, bytesPerPage, Runtime.getRuntime().maxMemory())
                val wanted = keep.filter { abs(it - page) <= 1 }
                snapshots.keys.filter { it !in keep }.forEach { snapshots.remove(it); snapshotLinks.remove(it) }
                val missing = keep.filterNot { it in snapshots }
                if (missing.isEmpty()) {
                    snapshotFailures = 0
                    return@collectLatest
                }
                try {
                    snapshotBusy = true
                    handle.beginCurlSnapshotBatch()
                    missing.forEach { index ->
                        if (index !in wanted && (pointerPressed || curlGestureActive || wanted.any { it !in snapshots })) {
                            return@forEach
                        }
                        if (index !in snapshots) {
                            val bitmap = withTimeoutOrNull(2500) {
                                suspendCancellableCoroutine<Bitmap?> { continuation ->
                                    handle.capturePage(index) { capturedPage, image, links ->
                                        if (continuation.isActive && capturedPage == index && image != null) {
                                            snapshotLinks[index] = runCatching {
                                                val array = JSONArray(links)
                                                List(array.length()) { offset ->
                                                    val a = array.getJSONObject(offset)
                                                    ReaderLink(a.optDouble("left").toFloat(), a.optDouble("top").toFloat(), a.optDouble("right").toFloat(), a.optDouble("bottom").toFloat(), a.optInt("spine", -1), a.optString("fragment"), a.optString("note"), a.optString("href"), a.optBoolean("missing"))
                                                }
                                            }.getOrDefault(emptyList())
                                            continuation.resume(image)
                                        } else {
                                            image?.recycle()
                                            if (continuation.isActive) continuation.resume(null)
                                        }
                                    }
                                }
                            }
                            if (bitmap != null) snapshots[index] = bitmap.asImageBitmap()
                        }
                    }
                } finally {
                    handle.cancelCaptures()
                    handle.endCurlSnapshotBatch(currentPosition.page.coerceIn(0, curlPageCount - 1))
                    snapshotBusy = false
                }
                if (wanted.any { it !in snapshots } && !navigationPending) {
                    snapshotFailures++
                    if (snapshotFailures <= 3) { kotlinx.coroutines.delay(250);snapshotAttempt++ }
                } else snapshotFailures = 0
            }
    }

    LaunchedEffect(useCurl, pointerPressed, curlState.current, curlReady, externalCurlPage) {
        if (!useCurl || pointerPressed || !curlReady || externalCurlPage >= 0) return@LaunchedEffect
        snapshotFlow { curlState.progress }.distinctUntilChanged().collectLatest { progress ->
            if (progress == 0f) return@collectLatest
            // Wait for a stationary edge, rather than interrupting a legitimate
            // spring one second after release. PageCurl may complete a turn in
            // finally when reset, so retain the explicit user intent until the
            // index observer accepts it or restores the semantic position.
            kotlinx.coroutines.delay(2000)
            if (pendingCurlPage < 0 && curlState.progress == progress) {
                curlState.snapTo(currentPosition.page.coerceIn(0, curlPageCount - 1))
            }
        }
    }

    if (useCurl) {
        key(rightToLeft) {
        val leftTap = PageCurlConfig.TargetTapInteraction.Config(
            androidx.compose.ui.geometry.Rect(0f, 0f, LEFT_EDGE, 1f),
        )
        val rightTap = PageCurlConfig.TargetTapInteraction.Config(
            androidx.compose.ui.geometry.Rect(RIGHT_EDGE, 0f, 1f, 1f),
        )
        val rtlForward = PageCurlConfig.StartEndDragInteraction.Config(
            start = androidx.compose.ui.geometry.Rect(0f, 0f, 0.5f, 1f),
            end = androidx.compose.ui.geometry.Rect(0.5f, 0f, 1f, 1f),
        )
        val rtlBackward = PageCurlConfig.StartEndDragInteraction.Config(
            start = androidx.compose.ui.geometry.Rect(0.5f, 0f, 1f, 1f),
            end = androidx.compose.ui.geometry.Rect(0f, 0f, 0.5f, 1f),
        )
        val curlConfig = rememberPageCurlConfig(
            backPageColor = ComposeColor(bg),
            dragForwardEnabled = curlGestureActive || canTurn && snapshots.containsKey(curlState.current) && snapshots.containsKey(curlState.current + 1),
            dragBackwardEnabled = curlGestureActive || canTurn && snapshots.containsKey(curlState.current) && snapshots.containsKey(curlState.current - 1),
            shadowAlpha = 0.34f,
            tapForwardEnabled = false,
            tapBackwardEnabled = false,
            tapCustomEnabled = true,
            onCustomTap = { size, point ->
                onCurlTap((point.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f), (point.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f))
                true
            },
            tapInteraction = PageCurlConfig.TargetTapInteraction(
                forward = if (rightToLeft) leftTap else rightTap,
                backward = if (rightToLeft) rightTap else leftTap,
            ),
            dragInteraction = if (rightToLeft) {
                PageCurlConfig.StartEndDragInteraction(forward = rtlForward, backward = rtlBackward)
            } else {
                PageCurlConfig.StartEndDragInteraction()
            },
        )
        androidx.compose.runtime.SideEffect {
            curlConfig.dragForwardEnabled = curlGestureActive || canTurn && snapshots.containsKey(curlState.current) && snapshots.containsKey(curlState.current + 1)
            curlConfig.dragBackwardEnabled = curlGestureActive || canTurn && snapshots.containsKey(curlState.current) && snapshots.containsKey(curlState.current - 1)
        }
        PageCurl(
            count = curlPageCount.coerceAtLeast(1),
            state = curlState,
            config = curlConfig,
            modifier = Modifier.fillMaxSize().then(Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    var blocked = false
                    var downPoint = androidx.compose.ui.geometry.Offset.Zero
                    var moved = false
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) {
                            downPoint = event.changes.first().position
                            moved = false
                            val x = downPoint.x / size.width.coerceAtLeast(1)
                            val forward = if (rightToLeft) x < 0.5f else x >= 0.5f
                            val target = currentPosition.page + if (forward) 1 else -1
                            blocked = !canTurn || !snapshots.containsKey(currentPosition.page) || !snapshots.containsKey(target)
                            if (blocked && target in 0 until curlPageCount) turnHint = true
                            curlGestureActive = !blocked
                            // A new blocked touch must not erase an earlier settling turn.
                            if (!blocked) {
                                // Cached bitmaps remain valid while the hidden
                                // WebView is preparing another neighbour. Cancel
                                // that work before the curl commits its new page.
                                captureJob[0]?.cancel()
                                turnHint = false
                                userCurlOrigin = currentPosition.page
                            }
                        }
                        if (event.changes.any { (it.position - downPoint).getDistance() > viewConfiguration.touchSlop }) moved = true
                        pointerPressed = event.changes.any { it.pressed }
                        if (blocked) {
                            event.changes.forEach { it.consume() }
                            if (!pointerPressed && !moved) onCurlTap((downPoint.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f), (downPoint.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f))
                        }
                        if (!pointerPressed) curlGestureActive = false
                    }
                }
            }),
        ) { index ->
            val image = snapshots[index]
            if (image == null) {
                Box(Modifier.fillMaxSize().background(ComposeColor(bg)), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    androidx.compose.material3.Text("正在准备页面…", color = ComposeColor(readerColors(settings.theme).second))
                }
            } else {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        }
    }
    LaunchedEffect(canTurn, snapshotBusy) { if (canTurn && !snapshotBusy) turnHint = false }
    if (turnHint && (!canTurn || snapshotBusy)) {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomEnd) {
            androidx.compose.material3.Surface(color = ComposeColor(bg), modifier = Modifier.padding(12.dp)) {
                androidx.compose.material3.Text("页面准备中…", color = ComposeColor(readerColors(settings.theme).second), modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }
    }
    if (showLinkBack) {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomStart) {
            androidx.compose.material3.TextButton(onClick = { handle.backLink() },
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                    containerColor = ComposeColor(readerColors(settings.theme).first),
                ),
            ) {
                androidx.compose.material3.Text("返回原文", color = ComposeColor(readerColors(settings.theme).second))
            }
        }
    }
    // Keep the WebView laid out, but cover its initial, unpaginated frame.
    if (!curlReady && !loadFailed) {
        Box(Modifier.fillMaxSize().background(ComposeColor(bg)).pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        })
    }
    if (loadFailed || (useCurl && snapshotFailures > 3)) {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
            androidx.compose.material3.TextButton(onClick = {
                if (loadFailed) { ready = false;handle.webView?.reload() }
                else { snapshotFailures = 0;snapshotAttempt++ }
            }) { androidx.compose.material3.Text("页面未准备好，点此重试", color = ComposeColor(readerColors(settings.theme).second)) }
        }
    }
    noteText?.let { note ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { noteText = null },
            title = { androidx.compose.material3.Text("注释") },
            text = { androidx.compose.foundation.text.selection.SelectionContainer {
                androidx.compose.material3.Text(note, modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()))
            } },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { noteText = null }) { androidx.compose.material3.Text("返回原文") } },
        )
    }

}

private fun ReaderFont.cssFamily(): String = when (this) {
    ReaderFont.NOTO_SANS -> "'HanaReader','Noto Sans SC',sans-serif"
    ReaderFont.SYSTEM_SANS -> "sans-serif"
    ReaderFont.SERIF -> "serif"
    ReaderFont.SANS_CONDENSED -> "sans-serif-condensed"
    ReaderFont.CASUAL -> "casual"
    ReaderFont.MONOSPACE -> "monospace"
    ReaderFont.LXGW_WENKAI -> "'HanaWenKai','HanaReader',sans-serif"
    ReaderFont.OPEN_HUNINN -> "'HanaHuninn','HanaReader',sans-serif"
    ReaderFont.SMILEY_SANS -> "'HanaSmiley','HanaReader',sans-serif"
    ReaderFont.ZCOOL_XIAOWEI -> "'HanaXiaoWei','HanaReader',sans-serif"
    ReaderFont.MA_SHAN_ZHENG -> "'HanaMaShanZheng','HanaReader',sans-serif"
    ReaderFont.ZHUQUE_FANGSONG -> "'HanaZhuqueFangsong','HanaReader',serif"
}

private fun Int.toCssHex(): String = String.format("#%06X", 0xFFFFFF and this)

internal fun readerColors(theme: ReaderTheme): Triple<Int, Int, Int> = when (theme) {
    ReaderTheme.PAPER -> Triple(Color.rgb(255, 251, 242), Color.rgb(45, 42, 54), Color.rgb(111, 92, 158))
    ReaderTheme.WARM -> Triple(Color.rgb(247, 236, 217), Color.rgb(58, 49, 43), Color.rgb(139, 94, 60))
    ReaderTheme.PEACH -> Triple(Color.rgb(255, 242, 235), Color.rgb(57, 43, 48), Color.rgb(170, 96, 112))
    ReaderTheme.MINT -> Triple(Color.rgb(237, 247, 239), Color.rgb(39, 54, 47), Color.rgb(70, 126, 99))
    ReaderTheme.DARK -> Triple(Color.rgb(24, 22, 29), Color.rgb(232, 226, 242), Color.rgb(199, 181, 255))
}

internal class ReaderBridge(
    private val webView: WebView,
    private val onTap: (Float) -> Unit,
    private val onPosition: (Double, Int, String, Int, Int, Double) -> Unit,
    private val onLayout: (String) -> Unit = {},
    private val onNavigation: (Boolean) -> Unit = {},
    private val onHistory: (Int) -> Unit = {},
    private val onNote: (String) -> Unit = {},
) {
    @JavascriptInterface
    fun navigation(active: Boolean) { webView.post { onNavigation(active) } }
    @JavascriptInterface
    fun linkHistory(size: Int) { webView.post { onHistory(size) } }
    @JavascriptInterface
    fun note(value: String) { webView.post { onNote(value) } }
    @JavascriptInterface
    fun notice(value: String) { webView.post { android.widget.Toast.makeText(webView.context, value, android.widget.Toast.LENGTH_SHORT).show() } }
    @JavascriptInterface
    fun externalLink(value: String) { webView.post { openReaderLink(webView.context, value) } }

    @JavascriptInterface
    fun layout(value: String) { webView.post { onLayout(value) } }

    @JavascriptInterface
    fun update(percent: Double, chapter: Int, label: String?, page: Int, pages: Int, spineFraction: Double) {
        webView.post {
            onPosition(percent.coerceIn(0.0, 1.0), chapter.coerceAtLeast(0), label.orEmpty(), page, pages, spineFraction.coerceIn(0.0, 1.0))
        }
    }

    @JavascriptInterface
    fun tap(x: Float, y: Float) {
        webView.post { onTap(x.coerceIn(0f, 1f)) }
    }
}
