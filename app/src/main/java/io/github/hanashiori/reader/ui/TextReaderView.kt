package io.github.hanashiori.reader.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import io.github.hanashiori.reader.data.ASSETS_PATH
import io.github.hanashiori.reader.data.ASSET_HOST
import io.github.hanashiori.reader.data.BOOK_ASSET_PATH
import io.github.hanashiori.reader.data.EpubParser
import io.github.hanashiori.reader.data.ReaderSettings
import io.github.hanashiori.reader.data.ReaderFont
import io.github.hanashiori.reader.data.ReaderTheme
import io.github.hanashiori.reader.data.ReadingMode
import io.github.hanashiori.reader.data.ReadingPosition
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

internal data class ReaderLink(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val spine: Int, val fragment: String, val note: String, val href: String, val missing: Boolean,
) {
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

internal data class TextSnapshot(val bitmap: Bitmap, val links: List<ReaderLink>)

private fun parseLinks(json: String): List<ReaderLink> = runCatching {
    val links = JSONArray(json)
    List(links.length()) { index ->
        val link = links.getJSONObject(index)
        ReaderLink(
            link.optDouble("left").toFloat(), link.optDouble("top").toFloat(),
            link.optDouble("right").toFloat(), link.optDouble("bottom").toFloat(),
            link.optInt("spine", -1), link.optString("fragment"), link.optString("note"),
            link.optString("href"), link.optBoolean("missing"),
        )
    }
}.getOrDefault(emptyList())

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
    private val captureCallbacks = mutableMapOf<Int, (Int, String) -> Unit>()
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
    fun goReadingProgress(value: Float) = navigate("Hana.navigateReadingProgress(${value.coerceIn(0f, 1f)})")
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

    fun goCurlPage(from: Int, to: Int, layout: String, onRejected: () -> Unit) {
        webView?.evaluateJavascript("Hana.turnCurlPage($from,$to,${JSONObject.quote(layout)});") {
            if (it != "true") onRejected()
        }
    }

    fun beginCurlSnapshotBatch(page: Int, layout: String) =
        evaluate("Hana.beginPageSnapshots($page,${JSONObject.quote(layout)});")

    fun endCurlSnapshotBatch() = evaluate("Hana.endPageSnapshots();")

    fun restorePosition(position: ReadingPosition, callback: () -> Unit) {
        val id = ++nextCaptureId
        synchronized(restoreCallbacks) { restoreCallbacks[id] = callback }
        val p = position
        evaluate("if(Hana.restoreStartPosition)Hana.restoreStartPosition(${p.spine},${p.page},${p.spineFraction},${p.fraction},$id);else {if(Hana.setStartPosition)Hana.setStartPosition(${p.spine},${p.page},${p.spineFraction},${p.fraction});else Hana.goPercent(${p.fraction});setTimeout(()=>HanaCapture.restored($id),300);}")
    }

    fun onPositionRestored(id: Int) {
        webView?.post { synchronized(restoreCallbacks) { restoreCallbacks.remove(id) }?.invoke() }
    }

    fun cancelCaptures() { synchronized(captureCallbacks) { captureCallbacks.clear() } }

    internal suspend fun capturePage(page: Int): TextSnapshot? {
        val view = webView ?: return null
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0) return null
        // Allocating and clearing a full-screen bitmap need not block touch
        // dispatch or a running fold. Only the actual View.draw must run on UI.
        val bitmap = withContext(Dispatchers.Default) {
            runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }.getOrNull()
        } ?: return null
        return withTimeoutOrNull(2500) {
            suspendCancellableCoroutine { continuation ->
                val id = ++nextCaptureId
                synchronized(captureCallbacks) {
                    captureCallbacks[id] = { captured, links ->
                        val valid = continuation.isActive && captured == page && webView === view &&
                            view.width == width && view.height == height
                        if (valid && runCatching { view.draw(Canvas(bitmap)) }.isSuccess) {
                            bitmap.prepareToDraw()
                            continuation.resume(TextSnapshot(bitmap, parseLinks(links)))
                        } else {
                            bitmap.recycle()
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }
                }
                continuation.invokeOnCancellation {
                    synchronized(captureCallbacks) { captureCallbacks.remove(id) }
                }
                view.evaluateJavascript("Hana.preparePageSnapshot($page,$id);", null)
            }
        }
    }

    fun onPageCaptureReady(id: Int, page: Int, links: String = "[]") {
        val view = webView ?: return
        view.post {
            if (webView !== view || !synchronized(captureCallbacks) { id in captureCallbacks }) return@post
            view.postVisualStateCallback(id.toLong(), object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    val callback = synchronized(captureCallbacks) { captureCallbacks.remove(id) } ?: return
                    callback(page, links)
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

@Composable
internal fun TextReaderView(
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
    onPagination: (ReaderPagination) -> Unit = {},
    onPosition: (ReadingPosition) -> Unit,
) {
    val context = LocalContext.current
    val customFontsDirectory = remember(context) { File(context.filesDir, "fonts").apply { mkdirs() } }
    val loader = remember(contentDir) {
        WebViewAssetLoader.Builder()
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
    val curl = remember(contentDir) { TextCurlState<TextSnapshot>() }
    var curlReady by remember(contentDir) { mutableStateOf(false) }
    var turnHint by remember(contentDir) { mutableStateOf(false) }
    val captureJob = remember(contentDir) { arrayOfNulls<Job>(1) }
    val navigationId = remember(contentDir) { intArrayOf(0) }
    var snapshotAttempt by remember(contentDir) { mutableIntStateOf(0) }
    var snapshotFailures by remember(contentDir) { mutableIntStateOf(0) }
    var loadFailed by remember(contentDir) { mutableStateOf(false) }
    var navigationPending by remember(contentDir) { mutableStateOf(false) }
    var showLinkBack by remember(contentDir) { mutableStateOf(false) }
    var noteText by remember(contentDir) { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnPosition by rememberUpdatedState(onPosition)
    val currentOnPagination by rememberUpdatedState(onPagination)
    var pagination by remember(contentDir) { mutableStateOf<ReaderPagination?>(null) }
    val onMetrics by rememberUpdatedState<(ReadingPosition, Int, String, ReaderPagination) -> Unit> { next, pageCount, layout, pages ->
        if (useCurl && layout.isNotEmpty()) curl.position(next.page, pageCount.coerceAtLeast(1), layout)
        currentPosition = next
        pagination = pages
        if (curlReady) {
            currentOnPagination(pages)
            currentOnPosition(next)
        }
    }
    val onCurlTap: (Float, Float) -> Unit = { x, y ->
        val link = curl.visible?.links?.firstOrNull { it.contains(x, y) }
        if (link != null || x in 0.28f..0.72f) curl.clearQueue()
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
                    onNavigation = { active ->
                        navigationPending = active
                        if (!active) snapshotAttempt++
                    },
                    onHistory = { showLinkBack = it > 0 },
                    onNote = { noteText = it },
                    onPosition = { next, pages, layout, display ->
                        onMetrics(next, pages, layout, display)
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
        curl.reset()
        captureJob[0]?.cancelAndJoin()
        snapshotFailures = 0
        turnHint = false
        loadFailed = false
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
        // The first report precedes the restore acknowledgement. A still
        // document need not send another scroll event until the next turn.
        pagination?.let { currentOnPagination(it) }
        currentOnPosition(currentPosition)
    }

    DisposableEffect(contentDir, handle) {
        handle.setNavigator { expression ->
            coroutineScope.launch {
                navigationPending = true
                curl.reset()
                captureJob[0]?.cancelAndJoin()
                val id = ++navigationId[0]
                handle.evaluate("window.hanaNativeNavigation=$id;Promise.resolve().then(()=>($expression)).catch(()=>HanaPos.notice('链接跳转失败，请重试')).finally(()=>{if(window.hanaNativeNavigation===$id)HanaPos.navigation(false);});")
            }
        }
        onDispose { handle.setNavigator(null) }
    }

    val curlEnabled = useCurl && curlReady && !navigationPending
    DisposableEffect(handle, curl, useCurl, curlEnabled) {
        if (useCurl) handle.setPageTurner { delta ->
            if (curlEnabled) curl.request(delta)
        }
        onDispose { handle.setPageTurner(null) }
    }

    LaunchedEffect(handle, curl, ready, useCurl, curlReady) {
        if (!ready || !useCurl || !curlReady) return@LaunchedEffect
        // One writer owns the hidden WebView. collectLatest runs the cancelled
        // batch's finally block before dispatching the adjacent-page request.
        snapshotFlow {
            if (navigationPending || curl.layout.isEmpty()) null
            else curl.pending ?: CurlCapture(curl.page, curl.layout, snapshotAttempt)
        }.collectLatest { work ->
            when (work) {
                null -> return@collectLatest
                is CurlTurn -> {
                    if (curl.pending !== work) return@collectLatest
                    handle.goCurlPage(work.from, work.to, work.layout) {
                        curl.reject(work)
                    }
                }
                is CurlCapture -> {
                    if (work.layout != curl.layout || work.page != curl.page || curl.pending != null) {
                        return@collectLatest
                    }
                    val wanted = curl.missingPages()
                    if (wanted.isEmpty()) {
                        snapshotFailures = 0
                        return@collectLatest
                    }
                    captureJob[0] = currentCoroutineContext().job
                    var failed = false
                    try {
                        handle.beginCurlSnapshotBatch(work.page, work.layout)
                        for (index in wanted) {
                            val image = handle.capturePage(index)
                            if (curl.pending != null || curl.layout != work.layout || curl.page != work.page) {
                                return@collectLatest
                            }
                            if (image == null) failed = true else curl.captured(index, image)
                            if (curl.pending != null) return@collectLatest
                        }
                    } finally {
                        handle.cancelCaptures()
                        handle.endCurlSnapshotBatch()
                    }
                    if (failed && !navigationPending) {
                        snapshotFailures++
                        if (snapshotFailures <= 3) {
                            kotlinx.coroutines.delay(250)
                            snapshotAttempt++
                        } else curl.clearQueue()
                    } else snapshotFailures = 0
                }
            }
        }
    }

    if (useCurl) {
        TextPageCurl(curl, rightToLeft, bg, curlEnabled, onCurlTap)
        if (curl.visible == null && curl.fold == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                androidx.compose.material3.Text("正在准备页面…", color = ComposeColor(readerColors(settings.theme).second))
            }
        }
    }
    // Normal prefetches overlap the fold. Only show a hint for a slow page.
    val waitingForPage = curlEnabled && curl.queued != 0 && curl.pending == null && curl.fold == null
    LaunchedEffect(waitingForPage) {
        turnHint = false
        if (waitingForPage) {
            kotlinx.coroutines.delay(300)
            turnHint = true
        }
    }
    if (turnHint && waitingForPage) {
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
    private val onPosition: (ReadingPosition, Int, String, ReaderPagination) -> Unit,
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
    fun update(
        percent: Double, chapter: Int, label: String?, page: Int, pages: Int, spineFraction: Double,
        layout: String, number: Int, total: Int, chapterOnly: Boolean, progress: Double,
    ) {
        webView.post {
            val position = ReadingPosition(
                fraction = percent.toFloat().coerceIn(0f, 1f),
                page = page,
                spine = chapter.coerceAtLeast(0),
                label = label.orEmpty(),
                spineFraction = spineFraction.toFloat().coerceIn(0f, 1f),
            )
            val count = total.coerceAtLeast(1)
            val display = ReaderPagination(
                number.coerceIn(1, count), count, chapterOnly, progress.toFloat().coerceIn(0f, 1f),
            )
            onPosition(position, pages, layout, display)
        }
    }

    @JavascriptInterface
    fun tap(x: Float, y: Float) {
        webView.post { onTap(x.coerceIn(0f, 1f)) }
    }
}
