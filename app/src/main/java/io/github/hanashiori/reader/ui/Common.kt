package io.github.hanashiori.reader.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import io.github.hanashiori.reader.data.Book
import java.io.File
import kotlin.math.roundToInt

@Composable
fun CoverImage(
    file: File?,
    title: String,
    modifier: Modifier = Modifier,
    radius: Int = 9,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val shape = RoundedCornerShape(radius.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Lavender),
    ) {
        if (file != null) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(file).crossfade(false).build(),
                contentDescription = "《$title》封面",
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
                loading = { ColorPainter(Lavender) },
                error = {
                    Box(
                        Modifier.fillMaxSize().background(Lavender),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.AutoStories, contentDescription = null, tint = LavenderDeep)
                    }
                },
            )
        } else {
            Box(Modifier.fillMaxSize().background(Lavender), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.AutoStories, contentDescription = null, tint = LavenderDeep)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookCard(
    book: Book,
    cover: File?,
    subtitle: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(bottom = 4.dp),
    ) {
        CoverImage(
            file = cover,
            title = book.title,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        )
        Spacer(Modifier.height(9.dp))
        Text(
            text = book.title,
            style = MaterialTheme.typography.titleMedium,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = Ink,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = InkMuted,
        )
        if (book.progress.fraction > 0f) {
            Spacer(Modifier.height(6.dp))
            ShelfProgress(book.progress.fraction.coerceIn(0f, 1f))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SeriesCard(
    title: String,
    count: Int,
    cover: File?,
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick)
            .padding(bottom = 4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, top = 8.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Mint),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(start = 5.dp, top = 4.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Peach),
            )
            CoverImage(
                file = cover,
                title = title,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 0.dp),
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(9.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Ink.copy(alpha = 0.82f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("$count 卷", color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(Modifier.height(9.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = Ink,
        )
        Text(
            text = if (progress > 0f) "系列进度 ${(progress * 100).roundToInt()}%" else "系列",
            style = MaterialTheme.typography.bodyMedium,
            color = InkMuted,
            maxLines = 1,
        )
        if (progress > 0f) {
            Spacer(Modifier.height(6.dp))
            ShelfProgress(progress)
        }
    }
}

@Composable
fun SectionHeading(title: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = Ink)
        trailing?.invoke()
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirm: String,
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(message, color = InkMuted) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirm, color = if (destructive) Danger else LavenderDeep, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = Cream,
    )
}

@Composable
internal fun ShelfProgress(fraction: Float, track: Color = Lavender) {
    val value = fraction.coerceIn(0f, 1f)
    val shape = RoundedCornerShape(3.dp)
    Box(Modifier.fillMaxWidth().height(4.dp).background(track, shape)
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f) }) {
        Spacer(Modifier.fillMaxWidth(value).height(4.dp).background(LavenderDeep, shape))
    }
}

fun progressLabel(book: Book): String {
    if (book.bookmarks.isNotEmpty()) {
        return "已读 ${(book.fraction * 100).roundToInt().coerceAtLeast(if (book.fraction > 0f) 1 else 0)}%"
    }
    return if (book.fraction > 0f) "已读 ${(book.fraction * 100).roundToInt().coerceAtLeast(if (book.fraction > 0f) 1 else 0)}%" else when (book.format) {
        io.github.hanashiori.reader.data.BookFormat.PDF -> "PDF · ${book.pageCount} 页"
        io.github.hanashiori.reader.data.BookFormat.DOCX -> "Word 文档"
        io.github.hanashiori.reader.data.BookFormat.TXT -> "TXT 文本"
        else -> "EPUB"
    }
}
