package io.github.hanashiori.reader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.hanashiori.reader.data.ReaderCache
import io.github.hanashiori.reader.data.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun StorageDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cache by remember { mutableStateOf<Long?>(null) }
    var copies by remember { mutableStateOf<Long?>(null) }
    var references by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    suspend fun refresh() {
        val stats = withContext(Dispatchers.IO) {
            val books = LibraryRepository(context).load().books
            Triple(ReaderCache.cacheBytes(context), books.filter { it.sourceUri == null }.sumOf { File(context.filesDir, "library/${it.storedFile}").length() }, books.count { it.sourceUri != null })
        }
        cache = stats.first;copies = stats.second;references = stats.third
    }
    LaunchedEffect(Unit) { refresh() }
    fun size(value: Long?) = value?.let { String.format("%.1f MB", it / 1048576.0) } ?: "计算中…"
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("本地书库空间") },
        text = { Column {
            Text("原地引用：$references 本")
            Text("应用内原书副本：${size(copies)}")
            Text("可清理阅读缓存：${size(cache)}")
            Text("原地引用的书仍在你选择的目录中。清理缓存不会删除原书、书签或进度，下次打开会重新准备。")
        } },
        confirmButton = { TextButton(enabled = !busy && cache != null, onClick = {
            scope.launch { busy = true;withContext(Dispatchers.IO) { ReaderCache.clear(context) };refresh();busy = false }
        }) { Text(if (busy) "正在清理…" else "清理阅读缓存") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("关闭") } },
    )
}
