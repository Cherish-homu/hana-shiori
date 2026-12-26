package io.github.hanashiori.reader

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.hanashiori.reader.data.Book
import io.github.hanashiori.reader.data.ImportReport
import io.github.hanashiori.reader.data.mimeFor
import io.github.hanashiori.reader.ui.Cream
import io.github.hanashiori.reader.ui.Danger
import io.github.hanashiori.reader.ui.HanaTheme
import io.github.hanashiori.reader.ui.Ink
import io.github.hanashiori.reader.ui.InkMuted
import io.github.hanashiori.reader.ui.LavenderDeep
import io.github.hanashiori.reader.ui.LibraryScreen
import io.github.hanashiori.reader.ui.ReaderScreen
import io.github.hanashiori.reader.ui.SeriesScreen
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val vm: ReaderViewModel by viewModels()
    internal var readerVolumeKeyHandler: ((Int) -> Unit)? = null
    private val consumedVolumeKeys = mutableSetOf<Int>()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (keyCode in consumedVolumeKeys) return true
            val handler = readerVolumeKeyHandler
            if (handler != null && event.repeatCount == 0 && !event.isCanceled) {
                consumedVolumeKeys += keyCode
                handler(if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        consumedVolumeKeys.remove(keyCode) || super.onKeyUp(keyCode, event)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) consumedVolumeKeys.clear()
    }

    // Configure Readium's XML-inflated WebViews before their first loadUrl.
    override fun onCreateView(parent: android.view.View?, name: String, context: android.content.Context,
                              attrs: android.util.AttributeSet): android.view.View? {
        if (name.startsWith("org.readium.r2.navigator.") && name.endsWith("WebView")) {
            val view = layoutInflater.createView(name, null, attrs) as android.webkit.WebView
            view.settings.blockNetworkLoads = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            return view
        }
        return super.onCreateView(parent, name, context, attrs)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        supportFragmentManager.fragmentFactory = org.readium.r2.navigator.epub.EpubNavigatorFragment.createDummyFactory()
        super.onCreate(savedInstanceState)
        supportFragmentManager.findFragmentByTag("hana-readium")?.let {
            supportFragmentManager.beginTransaction().remove(it).commitNow()
        }
        android.webkit.WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        setContent {
            HanaTheme {
                HanaApp(vm)
            }
        }
        vm.handleIntent(this, intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vm.handleIntent(this, intent)
    }
}

@Composable
private fun HanaApp(vm: ReaderViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val shelfState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var openSeriesId by rememberSaveable { mutableStateOf<String?>(null) }
    var openBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSave by remember { mutableStateOf<Book?>(null) }
    var pendingFolder by remember { mutableStateOf<Uri?>(null) }
    var pendingImportFiles by remember { mutableStateOf<List<Uri>?>(null) }
    var report by remember { mutableStateOf<ImportReport?>(null) }

    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { io.github.hanashiori.reader.data.BookFiles.retain(context, it) }
        if (uris.size > 1) pendingImportFiles = uris else vm.importUris(uris)
    }
    val importFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { io.github.hanashiori.reader.data.BookFiles.retain(context, it) }
        pendingFolder = uri
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val book = pendingSave
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && book != null && uri != null) {
            vm.exportOriginal(book, uri)
        }
        pendingSave = null
    }
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbar.showSnackbar(message) }
    }
    val requestSave: (Book) -> Unit = { book ->
        pendingSave = book
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeFor(book.format)
            putExtra(Intent.EXTRA_TITLE, book.originalName)
        }
        saveFile.launch(intent)
    }
    val openBook: (String) -> Unit = { id ->
        vm.openBook(id)
        openBookId = id
    }

    LaunchedEffect(vm.lastImport) {
        val r = vm.lastImport ?: return@LaunchedEffect
        if (r.issues.isEmpty()) {
            snackbar.showSnackbar(r.summary())
        } else {
            report = r
        }
        if (vm.lastImport === r) vm.clearImportReport()
    }
    LaunchedEffect(vm.transientMessage) {
        val message = vm.transientMessage ?: return@LaunchedEffect
        vm.clearTransientMessage()
        snackbar.showSnackbar(message)
    }

    Box(Modifier.fillMaxSize().background(Cream)) {
        val book = openBookId?.let { id -> vm.books.firstOrNull { it.id == id } }
        when {
            book != null -> {
                ReaderScreen(
                    bookId = book.id,
                    vm = vm,
                    onBack = { openBookId = null },
                    onSaveBook = requestSave,
                    onMessage = showMessage,
                )
            }
            openSeriesId != null -> {
                val seriesId = openSeriesId!!
                BackHandler { openSeriesId = null }
                if (vm.series.none { it.id == seriesId }) {
                    openSeriesId = null
                } else {
                    SeriesScreen(
                        seriesId = seriesId,
                        vm = vm,
                        onBack = { openSeriesId = null },
                        onOpenBook = openBook,
                        onSaveBook = requestSave,
                        onMessage = showMessage,
                    )
                }
            }
            else -> {
                shelfState.SaveableStateProvider("shelf") {
                    LibraryScreen(
                        vm = vm,
                        onOpenBook = openBook,
                        onOpenSeries = { openSeriesId = it },
                        onImportFiles = { importFiles.launch(arrayOf("*/*")) },
                        onImportFolder = { importFolder.launch(null as Uri?) },
                        onSaveBook = requestSave,
                        onMessage = showMessage,
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )

        if (vm.importing) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.34f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .widthIn(min = 260.dp, max = 320.dp)
                        .background(Cream, MaterialTheme.shapes.large)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = LavenderDeep)
                    Spacer(Modifier.height(14.dp))
                    Text(
                        vm.importStatus ?: "正在导入…",
                        color = Ink,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
    }

    report?.let { r ->
        ImportReportDialog(report = r, onDismiss = { report = null })
    }

    pendingFolder?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingFolder = null },
            title = { Text("如何整理这个文件夹？") },
            text = {
                Text("自动分卷会按每个文件夹整理成系列；同一文件夹里只有一本时会单独放入书架。")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingFolder = null
                    vm.importFromTree(uri, organizeAsSeries = true)
                }) { Text("自动整理成系列") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingFolder = null
                    vm.importFromTree(uri, organizeAsSeries = false)
                }) { Text("全部作为单本") }
            },
        )
    }

    pendingImportFiles?.let { uris ->
        AlertDialog(
            onDismissRequest = { pendingImportFiles = null },
            title = { Text("如何整理这些文件？") },
            text = {
                Text("自动整理只会合并书名相同且卷号明确的文件；也可以全部作为单本导入。")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImportFiles = null
                    vm.importUris(uris, allowSeries = true)
                }) { Text("自动整理系列") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingImportFiles = null
                    vm.importUris(uris, allowSeries = false)
                }) { Text("全部作为单本") }
            },
        )
    }
}

@Composable
private fun ImportReportDialog(report: ImportReport, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入结果", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                Text(report.summary(), color = Ink, fontWeight = FontWeight.SemiBold)
                if (report.seriesAdded.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("系列：${report.seriesAdded.joinToString("、")}", color = InkMuted)
                }
                if (report.issues.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("以下文件没有导入，其他文件已保留：", color = InkMuted)
                    LazyColumn(Modifier.height(220.dp).padding(top = 8.dp)) {
                        items(report.issues) { issue ->
                            Column(Modifier.padding(vertical = 6.dp)) {
                                Text(issue.name, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(issue.reason, color = Danger, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
        containerColor = Cream,
    )
}
