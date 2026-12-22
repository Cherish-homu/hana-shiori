package io.github.hanashiori.reader

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.hanashiori.reader.data.BookFormat
import io.github.hanashiori.reader.data.BookImportException
import io.github.hanashiori.reader.data.ImportEngine
import io.github.hanashiori.reader.data.ImportReport
import io.github.hanashiori.reader.data.LibraryRepository
import io.github.hanashiori.reader.data.Series
import io.github.hanashiori.reader.data.Book
import io.github.hanashiori.reader.data.ReaderSettings
import io.github.hanashiori.reader.data.ReadingPosition
import io.github.hanashiori.reader.data.Bookmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class HanaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Keep WebView data inside the app sandbox and make debugging production builds less noisy.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            WebView.setDataDirectorySuffix("hana-reader")
        }
    }
}

class ReaderViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = LibraryRepository(application)
    private val importer = ImportEngine(application, repo)

    var books by mutableStateOf<List<Book>>(emptyList())
        private set
    var series by mutableStateOf<List<Series>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var importing by mutableStateOf(false)
        private set
    var importStatus by mutableStateOf<String?>(null)
    var lastImport by mutableStateOf<ImportReport?>(null)
    var transientMessage by mutableStateOf<String?>(null)
    var readerSettings by mutableStateOf(repo.loadSettings())
        private set

    init {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                io.github.hanashiori.reader.data.ReaderCache.removeLegacy(getApplication())
                repo.load()
            }
            books = snapshot.books
            series = snapshot.series
            loading = false
        }
    }

    suspend fun addForumBook(file: File, title: String): String {
        check(!importing) { "请等待当前导入完成" }
        importing = true
        try {
            val report = importer.importGenerated(file, title)
            val id = report.bookId ?: error(report.issues.firstOrNull()?.reason ?: "无法保存 EPUB")
            val snapshot = withContext(Dispatchers.IO) { repo.load() }
            books = snapshot.books
            series = snapshot.series
            return id
        } finally {
            importing = false
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) { repo.load() }
            books = snapshot.books
            series = snapshot.series
        }
    }

    fun handleIntent(context: Context, intent: Intent?) {
        if (intent == null) return
        val uris = extractUris(intent)
        if (uris.isEmpty()) return
        importUris(uris)
    }

    private fun extractUris(intent: Intent): List<Uri> {
        return when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(
                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri,
            )
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            }
            else -> emptyList()
        }
    }

    var shelfFocus by mutableStateOf<ImportReport?>(null)
        private set

    fun dismissShelfFocus() {
        shelfFocus = null
    }

    fun importUris(uris: List<Uri>, allowSeries: Boolean = true) {
        if (uris.isEmpty()) return
        runImport("正在导入 ${uris.size} 个文件…") {
            importer.importUris(getApplication(), uris, allowSeries)
        }
    }

    fun importFromTree(uri: Uri, organizeAsSeries: Boolean = true) {
        runImport("正在读取文件夹…") {
            importer.importTree(getApplication(), uri, organizeAsSeries)
        }
    }

    private fun runImport(status: String, action: suspend () -> ImportReport) {
        if (importing) return
        viewModelScope.launch {
            importing = true
            dismissShelfFocus()
            importStatus = status
            try {
                val (report, snapshot) = withContext(Dispatchers.IO) { action() to repo.load() }
                books = snapshot.books
                series = snapshot.series
                if (report.bookId != null) {
                    check(books.any { it.id == report.bookId }) { "书架未能载入这本书，请重新选择文件" }
                    shelfFocus = report
                }
                lastImport = report
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastImport = ImportReport(issues = listOf(io.github.hanashiori.reader.data.ImportIssue(
                    "导入失败", e.message ?: "请确认文件可读取后重试"
                )))
            } finally {
                importing = false
                importStatus = null
            }
        }
    }

    fun openBook(bookId: String) {
        dismissShelfFocus()
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            withContext(Dispatchers.IO) { repo.touch(bookId, now) }
            books = books.map {
                if (it.id == bookId) it.copy(lastOpenedAt = now) else it
            }
        }
    }

    fun saveProgress(bookId: String, position: ReadingPosition) {
        books = books.map {
            if (it.id == bookId) it.copy(progress = position) else it
        }
        viewModelScope.launch(Dispatchers.IO) { repo.saveBook(bookId) { it.copy(progress = position) } }
    }

    fun toggleBookmark(bookId: String, position: ReadingPosition, label: String) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        val near = book.bookmarks.any {
            if (book.format == BookFormat.PDF || book.format == BookFormat.EPUB) {
                it.page == position.page && kotlin.math.abs(it.fraction - position.fraction) < 0.001f
            } else {
                kotlin.math.abs(it.fraction - position.fraction) < 0.005f
            }
        }
        val updated = if (near) {
            book.bookmarks.filterNot {
                it.page == position.page && kotlin.math.abs(it.fraction - position.fraction) < 0.005f
            }
        } else {
            book.bookmarks + Bookmark(
                id = UUID.randomUUID().toString(),
                label = label.ifBlank { "书签 ${book.bookmarks.size + 1}" },
                fraction = position.fraction,
                page = position.page,
                spine = position.spine,
                createdAt = System.currentTimeMillis(),
                spineFraction = position.spineFraction,
            )
        }
        books = books.map { if (it.id == bookId) it.copy(bookmarks = updated) else it }
        viewModelScope.launch(Dispatchers.IO) {
            repo.saveBook(bookId) { it.copy(bookmarks = updated) }
        }
    }

    fun removeBookmark(bookId: String, bookmarkId: String) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        val updated = book.bookmarks.filterNot { it.id == bookmarkId }
        books = books.map { if (it.id == bookId) it.copy(bookmarks = updated) else it }
        viewModelScope.launch(Dispatchers.IO) {
            repo.saveBook(bookId) { it.copy(bookmarks = updated) }
        }
    }

    fun setReadingDirection(bookId: String, rightToLeft: Boolean?) {
        books = books.map { if (it.id == bookId) it.copy(readingRtl = rightToLeft) else it }
        viewModelScope.launch(Dispatchers.IO) {
            repo.saveBook(bookId) { it.copy(readingRtl = rightToLeft) }
        }
    }

    fun moveToSeries(bookId: String, seriesId: String?) {
        val target = seriesId?.let { id -> series.firstOrNull { it.id == id } }
        books = books.map {
            if (it.id == bookId) {
                it.copy(seriesId = target?.id, seriesName = target?.name)
            } else it
        }
        viewModelScope.launch(Dispatchers.IO) {
            repo.saveBook(bookId) { it.copy(seriesId = target?.id, seriesName = target?.name) }
        }
    }

    fun createSeriesAndMove(bookId: String, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val newSeries = repo.createSeries(name.trim())
            repo.saveBook(bookId) {
                it.copy(seriesId = newSeries.id, seriesName = newSeries.name)
            }
            val snapshot = repo.load()
            withContext(Dispatchers.Main) {
                books = snapshot.books
                series = snapshot.series
            }
        }
    }

    fun deleteBook(bookId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.delete(bookId)
            val snapshot = repo.load()
            withContext(Dispatchers.Main) {
                books = snapshot.books
                series = snapshot.series
            }
        }
    }

    fun updateSettings(settings: ReaderSettings) {
        readerSettings = settings
        repo.saveSettings(settings)
    }

    fun originalFile(book: Book): File = repo.originalFile(book)
    fun coverFile(book: Book): File? = repo.coverFile(book)

    fun exportOriginal(book: Book, target: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(target)?.use { out ->
                        io.github.hanashiori.reader.data.BookFiles.input(getApplication(), book, repo.originalFile(book)).use { it.copyTo(out) }
                        true
                    } ?: false
                }.getOrDefault(false)
            }
            transientMessage = if (ok) "已保存原文件，内容未改动" else "保存失败，请检查目标位置"
        }
    }

    fun clearTransientMessage() {
        transientMessage = null
    }

    fun clearImportReport() {
        lastImport = null
    }
}
