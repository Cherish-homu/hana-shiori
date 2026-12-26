package io.github.hanashiori.reader.ui

import android.annotation.SuppressLint
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hanashiori.reader.ReaderViewModel
import io.github.hanashiori.reader.data.*
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun ForumDialog(vm: ReaderViewModel, close: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var browser by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<WebView?>(null) }
    var resume by remember { mutableStateOf(true) }
    var onlyAuthor by remember { mutableStateOf(false) }
    var tolerateMissing by remember { mutableStateOf(true) }
    var mode by remember { mutableStateOf(ForumMode.MIXED) }
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var committing by remember { mutableStateOf(false) }
    val tid = threadId(link.trim())
    if (browser != null) {
        ForumBrowser(browser!!, {
            selected = null
            browser = null
        }) { web, url ->
            link = url
            selected = web
            message = ""
        }
        if (selected == null) return
    }
    AlertDialog(
        onDismissRequest = { if (job == null) close() },
        title = { Text("百合会 · 导入帖子") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (job == null) {
                    if (selected != null) {
                        Text("从站内网页导入 · 主题 $tid")
                        TextButton(onClick = { selected = null; message = "" }) { Text("返回论坛 / 重新选帖") }
                    } else {
                        OutlinedTextField(link, { link = it; message = "" }, label = { Text("粘贴帖子链接") },
                            modifier = Modifier.fillMaxWidth(), maxLines = 3)
                        TextButton(onClick = {
                            browser = tid?.let { "${FORUM}thread-$it-1-1.html" } ?: "${FORUM}forum.php"
                        }) { Text("登录百合会 / 浏览选帖") }
                    }
                    if (link.isNotBlank() && tid == null) Text("请粘贴 bbs.yamibo.com 的 HTTPS 主题帖，或通过浏览选帖。")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ForumMode.entries.forEach { item ->
                            FilterChip(mode == item, { mode = item }, { Text(item.label) })
                        }
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(onlyAuthor, { onlyAuthor = it })
                        Text("只收楼主发言")
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(resume, { resume = it })
                        Text("续传上次未完成的帖子")
                    }
                    if (mode == ForumMode.MIXED) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(tolerateMissing, { tolerateMissing = it })
                            Text("外链或失效图片用文字标记，保留正文")
                        }
                    }
                    Text(when (mode) {
                        ForumMode.COMIC -> "只收图片，一图一页。"
                        ForumMode.MIXED -> "保留文字和站内插图，按楼层分章。"
                        ForumMode.TEXT -> "仅收文字，忽略全部图片。"
                    } + " 最多 $MAX_THREAD_PAGES 页。断点临时保留 24 小时，请保持应用在前台。仅保存获准离线阅读的内容。")
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("临时断网会自动重试。暂停后可在 24 小时内续传。", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
                if (message.isNotEmpty()) Text(message, color = if (job == null) MaterialTheme.colorScheme.error else Ink)
            }
        },
        confirmButton = {
            if (job == null) Button(enabled = tid != null && !vm.importing, onClick = {
                val id = tid ?: return@Button
                message = "正在连接论坛"
                job = scope.launch {
                    var temp: File? = null
                    var checkpoint: ThreadCache? = null
                    try {
                        val cookies = CookieManager.getInstance()
                        val browserView = selected
                        var missing = 0
                        val title = withContext(Dispatchers.IO) {
                            val file = File.createTempFile("thread-", ".epub", context.cacheDir)
                            temp = file
                            checkpoint = ThreadCache(context.cacheDir, id, cookies.getCookie(FORUM), !resume)
                            val client = ForumClient(cookies::getCookie) { ensureActive() }
                            val pageReader = browserView?.let { BrowserPages(it, client) }
                            buildForumBook(file, id, mode, onlyAuthor, { status ->
                                launch(Dispatchers.Main) { message = status }
                            }, pageReader?.let { it::read }, checkpoint,
                                onMissingImage = if (tolerateMissing) ({ missing = it }) else null,
                                fetch = client::fetch)
                        }
                        committing = true
                        message = "正在加入书架"
                        val book = vm.addForumBook(temp!!, title)
                        withContext(Dispatchers.IO) { checkpoint?.clear() }
                        if (missing > 0) android.widget.Toast.makeText(
                            context, "已导入，$missing 张图片未保存，已在原位置标记", android.widget.Toast.LENGTH_LONG,
                        ).show()
                        close()
                        open(book)
                    } catch (e: CancellationException) {
                        message = "已暂停，下次可勾选续传。"
                    } catch (e: java.io.IOException) {
                        message = e.message?.takeIf { it.startsWith("第 ") } ?: "网络或文件读写失败，请检查连接及剩余空间后重试。"
                    } catch (e: Exception) {
                        message = e.message ?: "导入失败，请检查帖子和登录状态"
                    } finally {
                        temp?.delete()
                        committing = false
                        job = null
                    }
                }
            }) { Text("生成并阅读") }
        },
        dismissButton = {
            TextButton(enabled = !committing, onClick = {
                if (job == null) close() else {
                    message = "正在取消…"
                    job?.cancel()
                }
            }) { Text(if (job == null) "关闭" else "暂停导入") }
        },
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ForumBrowser(start: String, close: () -> Unit, select: (WebView, String) -> Unit) {
    var view by remember { mutableStateOf<WebView?>(null) }
    var current by remember { mutableStateOf("") }
    fun back() {
        val web = view
        if (web != null && web.canGoBack()) web.goBack() else close()
    }
    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { back() }) { Text("返回") }
                    TextButton(onClick = close) { Text("关闭") }
                    Button(onClick = { view?.let { select(it, current) } }, enabled = threadId(current) != null) { Text("选此帖") }
                }
                Text("bbs.yamibo.com · 登录状态保存在本机，可在论坛退出", Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
                AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { context ->
                    WebView(context).apply {
                        view = this
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        setInitialScale(70)
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.userAgentString = FORUM_AGENT
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest) =
                                !forumUrl(request.url.toString())
                            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest) =
                                if (forumUrl(request.url.toString())) null else WebResourceResponse("text/plain", "UTF-8", null)
                            override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) {
                                // Some threads keep loading images long after the text is visible.
                                current = url
                            }
                            override fun doUpdateVisitedHistory(v: WebView, url: String, reload: Boolean) {
                                current = url
                            }
                        }
                        loadUrl(start)
                    }
                }, onRelease = { it.stopLoading(); it.destroy() })
            }
        }
    }
}
