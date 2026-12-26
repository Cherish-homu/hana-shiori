package io.github.hanashiori.reader.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.util.LruCache
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

internal const val PREVIEW_PATH = "/reader-preview/"

/** Scoped to one WebView. WebViewAssetLoader dispatches on background threads. */
internal class ReaderPreviews(context: android.content.Context, directory: File) : WebViewAssetLoader.PathHandler {
    private val root = directory.canonicalFile
    private val original = WebViewAssetLoader.InternalStoragePathHandler(context, root)
    private class Preview(val mime: String, val bytes: ByteArray)
    private val cache = object : LruCache<String, Preview>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Preview) = value.bytes.size
    }

    override fun handle(path: String): WebResourceResponse? {
        val factor = path.substringBefore('/').toIntOrNull() ?: return null
        if (factor !in listOf(2, 4, 8, 16)) return null
        val name = path.substringAfter('/', "")
        val file = runCatching { File(root, name).canonicalFile }.getOrNull() ?: return null
        if (!file.path.startsWith(root.path + File.separator) || !file.isFile) return null
        val preview = cache.get(path) ?: synchronized(cache) {
            // Only one transient bitmap per book. Recheck after waiting for another request.
            cache.get(path) ?: try {
                render(file, factor)?.also { if (it.bytes.size <= cache.maxSize() / 2) cache.put(path, it) }
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                cache.evictAll()
                null
            }
        } ?: return original.handle(name)
        return WebResourceResponse(preview.mime, null, ByteArrayInputStream(preview.bytes))
    }

    // Some platform PNG decoders expose only the first frame of APNG.
    private fun hasAnimationChunk(file: File): Boolean {
        java.io.DataInputStream(file.inputStream().buffered()).use { input ->
            input.readLong()
            repeat(128) {
                val length = input.readInt()
                when (input.readInt()) {
                    0x6163544C -> return true // acTL
                    0x49444154 -> return false // IDAT
                }
                if (length !in 0..1_048_576 || input.skipBytes(length + 4) != length + 4) return true
            }
        }
        return true
    }

    private fun render(file: File, factor: Int): Preview? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val jpeg = bounds.outMimeType == "image/jpeg"
        if (!jpeg && bounds.outMimeType !in listOf("image/png", "image/webp")) return null
        if (bounds.outMimeType == "image/png" && hasAnimationChunk(file)) return null
        val width = bounds.outWidth / factor
        val height = bounds.outHeight / factor
        if (width <= 0 || height <= 0 || width.toLong() * height > 8_000_000) return null
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                if (info.isAnimated || info.size.width != bounds.outWidth || info.size.height != bounds.outHeight) {
                    throw java.io.IOException("Use original animated or rotated image")
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(factor)
            }
        } else {
            if (!jpeg || android.media.ExifInterface(file.path).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION, 1) != 1) return null
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = factor }) ?: return null
        }
        try {
            val out = ByteArrayOutputStream()
            val format = if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
            if (!bitmap.compress(format, 96, out)) return null
            return Preview(if (jpeg) "image/jpeg" else "image/png", out.toByteArray())
        } finally {
            bitmap.recycle()
        }
    }
}
