package io.github.hanashiori.reader.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.graphics.Typeface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

object ReaderFontStore {
    private const val MAX_FONT_BYTES = 50L * 1024 * 1024

    fun list(context: Context): List<String> = fontDirectory(context)
        .listFiles()
        .orEmpty()
        .filter { it.isFile && it.extension.lowercase() in setOf("ttf", "otf", "ttc") }
        .map { it.name }
        .sortedWith(String.CASE_INSENSITIVE_ORDER)

    suspend fun import(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: throw IllegalArgumentException("无法读取字体文件名")
        val extension = displayName.substringAfterLast('.', "").lowercase()
        if (extension !in setOf("ttf", "otf", "ttc")) {
            throw IllegalArgumentException("只支持 TTF、OTF 或 TTC 字体文件")
        }

        val safeStem = displayName.substringBeforeLast('.')
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .take(90)
            .ifBlank { "font" }
        val directory = fontDirectory(context).apply { mkdirs() }
        var target = File(directory, "$safeStem.$extension")
        var suffix = 2
        while (target.exists()) {
            target = File(directory, "$safeStem ($suffix).$extension")
            suffix++
        }
        val temp = File(directory, ".${UUID.randomUUID()}.tmp")
        try {
            val input = resolver.openInputStream(uri) ?: throw IllegalArgumentException("无法打开字体文件")
            input.use { source ->
                temp.outputStream().use { sink ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_FONT_BYTES) throw IllegalArgumentException("字体文件超过 50 MB")
                        sink.write(buffer, 0, count)
                    }
                }
            }
            if (temp.length() == 0L) throw IllegalArgumentException("字体文件为空")
            Typeface.createFromFile(temp)
            if (!temp.renameTo(target)) temp.copyTo(target, overwrite = false)
            target.name
        } catch (error: Exception) {
            target.delete()
            throw IllegalArgumentException("字体无法读取：${error.localizedMessage ?: "文件格式错误"}", error)
        } finally {
            temp.delete()
        }
    }

    private fun fontDirectory(context: Context) = File(context.filesDir, "fonts")
}
