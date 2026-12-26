package io.github.hanashiori.reader.ui

import io.github.hanashiori.reader.data.Book
import io.github.hanashiori.reader.data.BookFormat
import io.github.hanashiori.reader.data.DocxParser
import io.github.hanashiori.reader.data.EpubParser
import io.github.hanashiori.reader.data.EpubSource
import io.github.hanashiori.reader.data.PdfBook
import io.github.hanashiori.reader.data.TocTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.Context
import io.github.hanashiori.reader.data.BookFiles
import io.github.hanashiori.reader.data.ReaderCache
import io.github.hanashiori.reader.data.TxtParser
import java.io.Closeable
import java.io.File

sealed class LoadedDocument : Closeable {
    data class Text(
        val contentDir: File,
        val toc: List<TocTarget>,
        val fixed: Boolean = false,
        val rightToLeft: Boolean = false,
        val publication: org.readium.r2.shared.publication.Publication? = null,
    ) : LoadedDocument() {
        override fun close() { publication?.close() }
    }

    data class Fixed(val source: EpubSource, val toc: List<TocTarget>) : LoadedDocument() {
        override fun close() = Unit
    }

    data class Pdf(val pdf: PdfBook) : LoadedDocument() {
        override fun close() = pdf.close()
    }
}

internal suspend fun openReadium(context: Context, book: Book, file: File): LoadedDocument.Text {
    val opened = io.github.hanashiori.reader.data.loadReadiumBook(context, book, file)
    return LoadedDocument.Text(context.cacheDir, opened.toc, rightToLeft = opened.rightToLeft, publication = opened.publication)
}

private val documentLoadMutex = Mutex()

suspend fun loadDocument(book: Book, original: File, context: Context, simple: Boolean = false): LoadedDocument {
    var opened: LoadedDocument? = null
    return try {
        // An abandoned large-book load must finish cancelling before another
        // load extracts into, or evicts, the same cache tree.
        documentLoadMutex.withLock {
            runInterruptible(Dispatchers.IO) {
                val result = if (book.sourceUri != null && book.format != BookFormat.DOCX) loadReadableDocument(book, original, context, simple)
                else BookFiles.readable(context, book, original) { readable -> loadReadableDocument(book, readable, context, simple) }
                opened = result
                result
            }
        }
    } catch (e: CancellationException) {
        opened?.close()
        throw e
    }
}

private fun loadReadableDocument(book: Book, original: File, context: Context, simple: Boolean): LoadedDocument {
    if (book.sourceUri == null && !original.isFile) error("原文件已不存在")
    val contentDir = ReaderCache.prepare(context, book.id)
    val result = when (book.format) {
        BookFormat.TXT -> {
            val doc = TxtParser.open(BookFiles.input(context, book, original), contentDir)
            LoadedDocument.Text(contentDir, doc.toc)
        }
        BookFormat.PDF -> {
            val pdf = if (book.sourceUri != null) PdfBook(BookFiles.descriptor(context, book)) else PdfBook(original)
            if (pdf.pageCount <= 0) {
                pdf.close()
                throw IllegalStateException("PDF 没有可读取的页面")
            }
            LoadedDocument.Pdf(pdf)
        }
        BookFormat.DOCX -> {
            val doc = DocxParser.open(original, contentDir)
            LoadedDocument.Text(contentDir, doc.toc)
        }
        BookFormat.EPUB -> {
            val source = if (book.sourceUri != null) EpubParser.openStream({ BookFiles.input(context, book, original) }, BookFiles.sourceStamp(context, book), contentDir, simple) else EpubParser.open(original, contentDir, simple)
            val toc = if (source.pkg.toc.isNotEmpty()) {
                source.pkg.toc.map {
                    TocTarget(
                        label = it.label,
                        spine = it.spineIndex,
                        anchor = android.net.Uri.decode(it.href.substringAfter('#', "")).takeIf { a -> a.isNotBlank() },
                    )
                }
            } else {
                source.pkg.chapterTitles.mapIndexed { index, title ->
                    TocTarget(title, index)
                }
            }
            if (source.pkg.fixedLayout) LoadedDocument.Fixed(source, toc)
            else LoadedDocument.Text(contentDir, toc, rightToLeft = source.pkg.rightToLeft)
        }
    }
    ReaderCache.trim(context, contentDir)
    return result
}
