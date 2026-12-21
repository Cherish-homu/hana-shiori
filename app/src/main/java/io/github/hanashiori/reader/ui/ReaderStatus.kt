package io.github.hanashiori.reader.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import java.util.Date
import kotlin.math.roundToInt

/** One-based display page, independent of the WebView's sliding window. */
internal data class ReaderPagination(
    val number: Int,
    val total: Int,
    val chapterOnly: Boolean = false,
    val progress: Float = if (total > 1) (number - 1).toFloat() / (total - 1) else 1f,
) {
    val label: String get() = if (chapterOnly) "本章 $number / $total 页" else "第 $number / $total 页"
}

internal fun progressLabel(fraction: Float): String {
    // Keep 100% for the last page, even in a very long book.
    if (fraction >= 1f) return "100%"
    val tenths = (fraction.coerceAtLeast(0f) * 1000).roundToInt().coerceAtMost(999)
    return if (tenths % 10 == 0) "${tenths / 10}%" else "${tenths / 10}.${tenths % 10}%"
}

internal fun batteryPercent(level: Int, scale: Int): Int? =
    if (scale > 0 && level in 0..scale) (level * 100f / scale).roundToInt() else null

@Composable
internal fun ReaderStatusHeader(color: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    fun currentTime() = DateFormat.getTimeFormat(context).format(Date())
    var time by remember { mutableStateOf(currentTime()) }
    var battery by remember { mutableStateOf<Int?>(null) }
    LifecycleStartEffect(context) {
        time = currentTime()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                    battery = batteryPercent(
                        intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                        intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
                    )
                } else time = currentTime()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        // The sticky battery broadcast supplies the initial reading too.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(time, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        battery?.let { percent ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$percent%", color = color, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.semantics { contentDescription = "剩余电量 $percent%" })
                Spacer(Modifier.width(5.dp))
                Canvas(Modifier.size(22.dp, 11.dp)) {
                    val unit = 1.dp.toPx()
                    drawRoundRect(color, Offset(unit / 2, unit / 2), Size(19 * unit, 10 * unit),
                        CornerRadius(2 * unit), style = Stroke(unit))
                    drawRoundRect(color, Offset(20.5f * unit, 3.5f * unit), Size(1.5f * unit, 4 * unit),
                        CornerRadius(unit))
                    if (percent > 0) drawRoundRect(color, Offset(2 * unit, 2 * unit),
                        Size(16 * unit * percent / 100, 7 * unit), CornerRadius(unit))
                }
            }
        }
    }
}

@Composable
internal fun ReaderStatusFooter(
    pagination: ReaderPagination?,
    fraction: Float,
    color: Color,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val progress = fraction.coerceIn(0f, 1f)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(pagination?.label ?: "正在分页…", color = color, maxLines = 1,
            style = MaterialTheme.typography.labelMedium)
        Box(Modifier.weight(1f).padding(horizontal = 14.dp).height(2.dp)
            .clip(CircleShape).background(color.copy(alpha = .17f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(accent))
        }
        Text(progressLabel(progress), color = color, maxLines = 1,
            modifier = Modifier.widthIn(min = 42.dp), textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelMedium)
    }
}
