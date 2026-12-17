package io.github.hanashiori.reader.data

import kotlinx.serialization.Serializable

@Serializable
enum class BookFormat { EPUB, PDF, DOCX, TXT }

@Serializable
data class ReadingPosition(
    val fraction: Float = 0f,
    val page: Int = 0,
    val spine: Int = 0,
    val label: String = "",
    val spineFraction: Float = -1f,
)

@Serializable
data class Bookmark(
    val id: String,
    val label: String,
    val fraction: Float,
    val page: Int,
    val spine: Int,
    val createdAt: Long,
    val spineFraction: Float = -1f,
)

@Serializable
data class Book(
    val id: String,
    val title: String,
    val author: String = "",
    val originalName: String,
    val storedFile: String,
    val sourceUri: String? = null,
    val coverFile: String? = null,
    val format: BookFormat,
    val sha256: String,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val volumeLabel: String? = null,
    val volumeIndex: Double? = null,
    val pageCount: Int = 0,
    val progress: ReadingPosition = ReadingPosition(),
    val bookmarks: List<Bookmark> = emptyList(),
    val readingRtl: Boolean? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val lastOpenedAt: Long = 0L,
) {
    val fraction: Float get() = progress.fraction.coerceIn(0f, 1f)
}

@Serializable
data class Series(
    val id: String,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class LibrarySnapshot(
    val books: List<Book> = emptyList(),
    val series: List<Series> = emptyList(),
)

enum class ReadingMode { VERTICAL, HORIZONTAL }
enum class ReaderTheme { PAPER, WARM, PEACH, MINT, DARK }
enum class ReaderFont { NOTO_SANS, SYSTEM_SANS, SERIF, SANS_CONDENSED, CASUAL, MONOSPACE, LXGW_WENKAI, OPEN_HUNINN, SMILEY_SANS, ZCOOL_XIAOWEI, MA_SHAN_ZHENG, ZHUQUE_FANGSONG }
enum class FixedFit { PAGE, WIDTH }

data class ReaderSettings(
    val mode: ReadingMode = ReadingMode.VERTICAL,
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val font: ReaderFont = ReaderFont.NOTO_SANS,
    val customFontFile: String? = null,
    val fontSize: Float = 18f,
    val lineHeight: Float = 1.85f,
    val fixedFit: FixedFit = FixedFit.PAGE,
    val pageCurl: Boolean = false,
    val volumeKeyPaging: Boolean = false,
)

data class ImportIssue(val name: String, val reason: String)

data class ImportReport(
    val imported: Int = 0,
    val duplicates: Int = 0,
    val issues: List<ImportIssue> = emptyList(),
    val seriesAdded: List<String> = emptyList(),
    val linked: Int = 0,
    val copied: Int = 0,
    val bookId: String? = null,
) {
    val isEmpty: Boolean get() = imported == 0 && duplicates == 0 && issues.isEmpty()
    fun summary(): String {
        val parts = buildList {
            if (imported > 0) add("成功导入 $imported 本")
            if (linked > 0) add("原地引用 $linked 本")
            if (copied > 0) add("临时来源已保存副本 $copied 本")
            if (duplicates > 0) add("跳过重复 $duplicates 本")
            if (issues.isNotEmpty()) add("失败 ${issues.size} 本")
        }
        return if (parts.isEmpty()) "没有找到可导入的文件" else parts.joinToString("，")
    }
}

class BookImportException(message: String) : Exception(message)

internal fun formatForMime(mime: String?): BookFormat? {
    val value = mime?.lowercase().orEmpty()
    return when {
        value.contains("epub") -> BookFormat.EPUB
        value.contains("pdf") -> BookFormat.PDF
        value.contains("wordprocessingml") || value.contains("docx") -> BookFormat.DOCX
        value.substringBefore(';').trim() == "text/plain" -> BookFormat.TXT
        else -> null
    }
}

internal fun formatForName(name: String): BookFormat? {
    val lower = name.lowercase()
    return when {
        lower.endsWith(".epub") -> BookFormat.EPUB
        lower.endsWith(".pdf") -> BookFormat.PDF
        lower.endsWith(".docx") -> BookFormat.DOCX
        lower.endsWith(".txt") -> BookFormat.TXT
        else -> null
    }
}

internal fun mimeFor(format: BookFormat): String = when (format) {
    BookFormat.EPUB -> "application/epub+zip"
    BookFormat.PDF -> "application/pdf"
    BookFormat.DOCX -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    BookFormat.TXT -> "text/plain"
}
