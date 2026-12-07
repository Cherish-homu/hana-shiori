package io.github.hanashiori.reader.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.hanashiori.reader.ReaderViewModel
import io.github.hanashiori.reader.data.Book
import io.github.hanashiori.reader.data.Series
import io.github.hanashiori.reader.data.mimeFor
import java.io.File

fun shareOriginal(context: Context, book: Book, file: File): Boolean {
    if (book.sourceUri == null && !file.isFile) return false
    return runCatching {
        val uri = book.sourceUri?.let(android.net.Uri::parse) ?: FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeFor(book.format)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, book.originalName)
            clipData = ClipData.newRawUri(book.originalName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享原文件"))
        true
    }.getOrDefault(false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookActionsSheet(
    book: Book,
    series: List<Series>,
    vm: ReaderViewModel,
    onDismiss: () -> Unit,
    onSave: (Book) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    var movePicker by remember { mutableStateOf(false) }
    var newSeries by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var newSeriesName by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Cream,
        contentColor = Ink,
    ) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 4.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleLarge, maxLines = 2)
            Text(
                book.originalName,
                style = MaterialTheme.typography.bodyMedium,
                color = InkMuted,
                maxLines = 1,
            )
            Spacer(Modifier.height(12.dp))
            ActionRow("分享原文件", "用系统分享面板发送原件", Icons.Outlined.Share) {
                if (!shareOriginal(context, book, vm.originalFile(book))) onMessage("原文件不可用")
                onDismiss()
            }
            ActionRow("保存原文件", "通过系统文件选择器另存", Icons.Outlined.SaveAlt) {
                onSave(book)
                onDismiss()
            }
            ActionRow("移动到系列", "整理卷册，可移入或移出系列", Icons.Outlined.DriveFileMove) {
                if (series.isEmpty()) newSeries = true else movePicker = true
            }
            HorizontalDivider(color = OutlineSoft, modifier = Modifier.padding(vertical = 6.dp))
            ActionRow(if (book.sourceUri != null) "移出书架" else "删除本地副本", if (book.sourceUri != null) "原文件继续保留在你的目录中" else "只删除花栞保存的副本", Icons.Outlined.DeleteOutline, danger = true) {
                confirmDelete = true
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    if (movePicker) {
        AlertDialog(
            onDismissRequest = { movePicker = false },
            title = { Text("移动到系列") },
            text = {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (book.seriesId != null) {
                        SeriesChoice("移出系列", "作为单本放回书架") {
                            vm.moveToSeries(book.id, null)
                            movePicker = false
                            onDismiss()
                        }
                    }
                    series.forEach { target ->
                        SeriesChoice(target.name, "系列") {
                            vm.moveToSeries(book.id, target.id)
                            movePicker = false
                            onDismiss()
                        }
                    }
                    SeriesChoice("新建系列…", "用书名或自定义名称") {
                        movePicker = false
                        newSeries = true
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { movePicker = false }) { Text("取消") } },
            containerColor = Cream,
        )
    }

    if (newSeries) {
        AlertDialog(
            onDismissRequest = { newSeries = false },
            title = { Text("新建系列") },
            text = {
                OutlinedTextField(
                    value = newSeriesName,
                    onValueChange = { newSeriesName = it },
                    label = { Text("系列名称") },
                    singleLine = true,
                    placeholder = { Text(book.seriesName ?: book.title.substringBefore(" 第")) },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newSeriesName.isNotBlank(),
                    onClick = {
                        vm.createSeriesAndMove(book.id, newSeriesName)
                        newSeries = false
                        onDismiss()
                    },
                ) { Text("创建并移入") }
            },
            dismissButton = { TextButton(onClick = { newSeries = false }) { Text("取消") } },
            containerColor = Cream,
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = if (book.sourceUri != null) "移出书架？" else "删除本地副本？",
            message = if (book.sourceUri != null) "会移除《${book.title}》的书架记录和阅读缓存，你选择的原文件不受影响。" else "会从书架移除《${book.title}》，并删除花栞保存的原文件和封面。其他位置的同名文件不受影响。",
            confirm = if (book.sourceUri != null) "移出书架" else "删除",
            destructive = true,
            onConfirm = {
                vm.deleteBook(book.id)
                confirmDelete = false
                onDismiss()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun ActionRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (danger) Danger else LavenderDeep,
            modifier = Modifier.size(26.dp),
        )
        Column {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (danger) Danger else Ink,
            )
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = InkMuted)
        }
    }
}

@Composable
private fun SeriesChoice(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Ink)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = InkMuted)
    }
}
