package io.github.hanashiori.reader.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.io.File

object CoverFactory {
    private const val W = 600
    private const val H = 900

    fun generate(context: Context, title: String, target: File): Boolean = runCatching {
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(233, 226, 246))
        val cream = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 251, 242) }
        val peach = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 232, 218) }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(45, 42, 54) }
        canvas.drawRoundRect(RectF(38f, 38f, W - 38f, H - 38f), 34f, 34f, cream)
        canvas.drawRoundRect(RectF(72f, 112f, W - 72f, H - 170f), 24f, 24f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(233, 226, 246)
        })
        canvas.drawRoundRect(RectF(92f, 132f, W - 92f, H - 190f), 18f, 18f, cream)
        canvas.drawRect(92f, H - 390f, W - 92f, H - 382f, peach)

        val typeface = runCatching {
            Typeface.createFromAsset(context.assets, "fonts/noto_sans_sc.ttf")
        }.getOrNull() ?: Typeface.SANS_SERIF
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(45, 42, 54)
            this.typeface = typeface
            textSize = 56f
        }
        val lines = wrap(title.ifBlank { "未命名" }, titlePaint, W - 220f, 6)
        var y = 250f
        lines.forEach {
            canvas.drawText(it, 132f, y, titlePaint)
            y += 74f
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(111, 92, 158)
            this.typeface = typeface
            textSize = 28f
        }
        canvas.drawText("花栞 · 本地书架", 132f, H - 250f, small)
        canvas.drawCircle(W - 150f, H - 250f, 34f, peach)
        canvas.drawCircle(W - 150f, H - 250f, 20f, ink)

        File(target.parentFile?.absolutePath ?: ".").mkdirs()
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bitmap.recycle()
        true
    }.getOrDefault(false)

    fun fromImage(bytes: ByteArray?, target: File): Boolean = runCatching {
        if (bytes == null || bytes.isEmpty()) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return false
        writeCrop(decoded, target)
        decoded.recycle()
        true
    }.getOrDefault(false)

    fun fromFile(file: File, target: File): Boolean = runCatching {
        if (!file.isFile) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return false
        writeCrop(decoded, target)
        decoded.recycle()
        true
    }.getOrDefault(false)

    fun fromPdfPage(bitmap: Bitmap, target: File): Boolean = runCatching {
        val output = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.WHITE)
        val scale = minOf(W.toFloat() / bitmap.width, H.toFloat() / bitmap.height)
        val dw = bitmap.width * scale
        val dh = bitmap.height * scale
        val left = (W - dw) / 2f
        val top = (H - dh) / 2f
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + dw, top + dh), null)
        target.outputStream().use { output.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        output.recycle()
        true
    }.getOrDefault(false)

    private fun writeCrop(bitmap: Bitmap, target: File) {
        val targetRatio = W.toFloat() / H
        val sourceRatio = bitmap.width.toFloat() / bitmap.height
        val src = if (sourceRatio > targetRatio) {
            val cropW = (bitmap.height * targetRatio).toInt().coerceAtLeast(1)
            Rect((bitmap.width - cropW) / 2, 0, (bitmap.width + cropW) / 2, bitmap.height)
        } else {
            val cropH = (bitmap.width / targetRatio).toInt().coerceAtLeast(1)
            Rect(0, (bitmap.height - cropH) / 2, bitmap.width, (bitmap.height + cropH) / 2)
        }
        val output = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.rgb(255, 251, 242))
        canvas.drawBitmap(bitmap, src, Rect(0, 0, W, H), Paint(Paint.FILTER_BITMAP_FLAG))
        target.parentFile?.mkdirs()
        target.outputStream().use { output.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        output.recycle()
    }

    private fun wrap(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val lines = mutableListOf<String>()
        var rest = text.replace('\n', ' ').trim()
        while (rest.isNotEmpty() && lines.size < maxLines) {
            var count = paint.breakText(rest, true, maxWidth, null)
            if (count <= 0) count = 1
            if (count < rest.length) {
                val candidate = rest.substring(0, count)
                val punctuation = candidate.lastIndexOfAny(charArrayOf(' ', '，', '。', '、', '；', '：'))
                if (punctuation > count / 2) count = punctuation + 1
            }
            lines += rest.substring(0, count).trim()
            rest = rest.substring(count).trim()
        }
        if (rest.isNotEmpty() && lines.isNotEmpty()) {
            lines[lines.lastIndex] = lines.last().trimEnd('…') + "…"
        }
        return lines
    }

    fun sizeOf(bytes: ByteArray): Pair<Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        return if (o.outWidth > 0) o.outWidth to o.outHeight else null
    }

    fun compress(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
        return out.toByteArray()
    }
}
