package io.github.hanashiori.reader.data

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

private data class SourceItem(
    val uri: Uri,
    val name: String,
    val seriesHint: String? = null,
)

private data class Prepared(
    val book: Book,
    val volumeInfo: VolumeInfo,
    val metadataSeries: String?,
    val metadataIndex: Double?,
    val hint: String?,
)

class ImportEngine(
    private val context: Context,
    private val repo: LibraryRepository,
) {
    suspend fun importGenerated(file: File, title: String): ImportReport = withContext(Dispatchers.IO) {
        val name = title.take(55).replace(Regex("""[\\/:*?"<>|]"""), "_") + ".epub"
        importSources(listOf(SourceItem(Uri.fromFile(file), name)), allowSeries = false)
    }

    suspend fun importUris(
        ctx: Context,
        uris: List<Uri>,
        allowSeries: Boolean = true,
    ): ImportReport = withContext(Dispatchers.IO) {
        val sources = uris.mapNotNull { uri ->
            val rawName = displayName(ctx.contentResolver, uri)?.trim().orEmpty().ifBlank { "导入书籍" }
            val format = formatForName(rawName) ?: formatForMime(runCatching { ctx.contentResolver.getType(uri) }.getOrNull())
                ?: return@mapNotNull SourceItem(uri, rawName)
            val name = if (formatForName(rawName) != null) rawName else when (format) {
                BookFormat.EPUB -> "$rawName.epub"
                BookFormat.PDF -> "$rawName.pdf"
                BookFormat.DOCX -> "$rawName.docx"
                BookFormat.TXT -> "$rawName.txt"
            }
            SourceItem(uri, name)
        }
        importSources(sources, allowSeries)
    }

    suspend fun importTree(ctx: Context, treeUri: Uri, organizeAsSeries: Boolean = true): ImportReport = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(ctx, treeUri)
            ?: return@withContext ImportReport(issues = listOf(ImportIssue("文件夹", "无法读取所选文件夹")))
        if (!root.canRead()) {
            return@withContext ImportReport(issues = listOf(ImportIssue(root.name ?: "文件夹", "没有读取权限")))
        }
        val sources = mutableListOf<SourceItem>()
        collectFolderSources(root, root, sources, organizeAsSeries)
        if (sources.isEmpty()) {
            ImportReport(issues = listOf(ImportIssue(root.name ?: "文件夹", "没有找到 EPUB、PDF、DOCX 或 TXT")))
        } else {
            importSources(sources, allowSeries = organizeAsSeries)
        }
    }

    private fun collectFolderSources(
        root: DocumentFile,
        directory: DocumentFile,
        out: MutableList<SourceItem>,
        organizeAsSeries: Boolean,
    ) {
        val children = directory.listFiles()
        val supportedFiles = children.filter { it.isFile && formatForName(it.name.orEmpty()) != null }
        val folderName = directory.name?.takeIf { directory !== root || supportedFiles.size > 1 }
        val hint = if (organizeAsSeries && supportedFiles.size > 1) folderName else null
        supportedFiles.forEach { file -> out += SourceItem(file.uri, file.name.orEmpty(), hint) }
        children.filter { it.isDirectory }.forEach { child ->
            collectFolderSources(root, child, out, organizeAsSeries)
        }
    }

    private suspend fun importSources(sources: List<SourceItem>, allowSeries: Boolean = true): ImportReport {
        val snapshot = repo.load()
        val knownHashes = snapshot.books.map { it.sha256 }.toMutableSet()
        val prepared = mutableListOf<Prepared>()
        val issues = mutableListOf<ImportIssue>()
        var duplicates = 0
        var existingId: String? = null
        var linkedExisting = 0

        sources.forEach { original ->
            var source = original
            val temp = repo.newIncomingFile()
            val sha = try {
                copyAndHash(context.contentResolver, source.uri, temp)
            } catch (e: Exception) {
                temp.delete()
                issues += ImportIssue(source.name, "无法读取文件：${e.localizedMessage ?: "未知错误"}")
                return@forEach
            }
            if (sha == null) {
                temp.delete()
                issues += ImportIssue(source.name, "文件为空或无法打开")
                return@forEach
            }
            // A share provider can omit DISPLAY_NAME or report an EPUB as ZIP.
            // Inspect the private staging file without reopening a one-shot URI.
            if (formatForName(source.name) == null && runCatching {
                    java.util.zip.ZipFile(temp).use { it.getEntry("META-INF/container.xml") != null }
                }.getOrDefault(false)) {
                source = source.copy(name = source.name + ".epub")
            }
            val format = formatForName(source.name)
            if (format == null) {
                temp.delete()
                issues += ImportIssue(source.name, "只支持 EPUB、PDF、DOCX、TXT")
                return@forEach
            }
            val reference = source.uri.takeIf { it.scheme == "content" && BookFiles.retain(context, it) }?.toString()
            if (sha in knownHashes) {
                val existing = snapshot.books.firstOrNull { it.sha256 == sha }
                existingId = existing?.id
                if (reference != null && existing != null) {
                    linkedExisting++
                    val old = repo.originalFile(existing)
                    repo.saveBook(existing.id) { it.copy(sourceUri = reference, storedFile = "", originalName = source.name) }
                    // Explicitly reselecting the same hash migrates a private
                    // copy to the granted document; never delete the user file.
                    if (existing.sourceUri == null && old.isFile && old.parentFile?.name == existing.id) old.delete()
                }
                temp.delete()
                duplicates++
                return@forEach
            }
            val id = UUID.randomUUID().toString()
            val extension = source.name.substringAfterLast('.', "").lowercase().ifBlank {
                when (format) {
                    BookFormat.EPUB -> "epub"
                    BookFormat.PDF -> "pdf"
                    BookFormat.DOCX -> "docx"
                    BookFormat.TXT -> "txt"
                }
            }
            val dir = repo.newBookDirectory(id)
            val saved = try {
                if (reference == null) repo.commitIncoming(temp, id, source.name) else temp
            } catch (e: Exception) {
                temp.delete()
                dir.deleteRecursively()
                issues += ImportIssue(source.name, "无法保存副本：${e.localizedMessage ?: "未知错误"}")
                return@forEach
            }
            val fallbackTitle = source.name.substringBeforeLast('.').ifBlank { "未命名" }
            try {
                val inspection = inspect(format, saved, dir, fallbackTitle)
                val cover = File(dir, "cover.jpg")
                val covered = when {
                    format == BookFormat.PDF && inspection.pdfCover != null -> {
                        CoverFactory.fromPdfPage(inspection.pdfCover, cover).also {
                            inspection.pdfCover.recycle()
                        }
                    }
                    else -> CoverFactory.fromImage(inspection.coverBytes, cover)
                }
                if (!covered) CoverFactory.generate(context, inspection.title, cover)
                val relStored = if (reference == null) repo.relative(saved) else ""
                val relCover = repo.relative(cover).takeIf { cover.isFile }
                val volume = volumeInfo(source.name)
                val titleVolume = volumeInfo(inspection.title)
                val effectiveVolume = if (titleVolume.volume != null) titleVolume else volume
                val book = Book(
                    id = id,
                    title = inspection.title.ifBlank { fallbackTitle },
                    author = inspection.author,
                    originalName = source.name,
                    storedFile = relStored,
                    sourceUri = reference,
                    coverFile = relCover,
                    format = format,
                    sha256 = sha,
                    pageCount = inspection.pageCount,
                    volumeLabel = effectiveVolume.marker,
                    volumeIndex = inspection.seriesIndex ?: effectiveVolume.volume,
                    readingRtl = null,
                    createdAt = System.currentTimeMillis(),
                )
                prepared += Prepared(
                    book = book,
                    volumeInfo = effectiveVolume,
                    metadataSeries = inspection.seriesName,
                    metadataIndex = inspection.seriesIndex,
                    hint = source.seriesHint,
                )
                knownHashes += sha
                if (reference != null) temp.delete()
                File(dir, "content").deleteRecursively()
            } catch (e: Exception) {
                temp.delete()
                dir.deleteRecursively()
                issues += ImportIssue(
                    source.name,
                    if (e is BookImportException) e.message ?: "无法导入" else "解析失败：${e.localizedMessage ?: "未知错误"}",
                )
            }
        }

        if (prepared.isEmpty()) return ImportReport(0, duplicates, issues, linked = linkedExisting, bookId = existingId)

        val seriesById = mutableMapOf<String, Series>()
        val seriesNames = mutableSetOf<String>()

        fun ensureSeries(name: String): Series {
            val trimmed = name.trim().ifBlank { "未命名系列" }
            val existing = snapshot.series.firstOrNull { it.name.equals(trimmed, true) } ?: run {
                repo.createSeries(trimmed).also { seriesById[it.id] = it }
            }
            seriesNames += trimmed
            return existing
        }

        val assignments = mutableMapOf<String, Pair<Series, Double?>>()
        // 1. Folder names win.
        if (allowSeries) prepared.filter { it.hint != null }.groupBy { it.hint!!.trim() }.forEach { (name, list) ->
            if (list.size > 1) {
                val series = ensureSeries(name)
                list.sortedWith(compareBy(nullsLast()) { it.volumeInfo.volume })
                    .forEachIndexed { index, item ->
                        assignments[item.book.id] = series to (item.metadataIndex ?: item.volumeInfo.volume ?: (index + 1).toDouble())
                    }
            }
        }
        // 2. Embedded series metadata.
        if (allowSeries) prepared.filter { it.hint == null && !it.metadataSeries.isNullOrBlank() }
            .groupBy { it.metadataSeries!!.trim() }
            .forEach { (name, list) ->
                val series = ensureSeries(name)
                list.forEach { item ->
                    val idx = item.metadataIndex ?: item.volumeInfo.volume
                    assignments[item.book.id] = series to idx
                }
            }
        // 3. Only merge files with the same base title and an explicit volume marker.
        if (allowSeries) prepared.filter { it.book.id !in assignments }
            .filter { it.volumeInfo.volume != null && it.volumeInfo.seriesKey.isNotBlank() }
            .groupBy { it.volumeInfo.seriesKey.trim() }
            .filterValues { it.size > 1 }
            .forEach { (name, list) ->
                val series = ensureSeries(name)
                list.forEach { item ->
                    assignments[item.book.id] = series to item.volumeInfo.volume
                }
            }

        val addedBooks = mutableListOf<Book>()
        prepared.forEach { item ->
            val assigned = assignments[item.book.id]
            val volumeIndex = assigned?.second ?: item.metadataIndex ?: item.volumeInfo.volume
            val label = item.book.volumeLabel ?: volumeIndex?.let { "第 ${formatIndex(it)} 卷" }
            val book = item.book.copy(
                seriesId = assigned?.first?.id,
                seriesName = assigned?.first?.name,
                volumeIndex = volumeIndex,
                volumeLabel = label,
            )
            repo.addBook(book)
            addedBooks += book
        }
        return ImportReport(
            imported = addedBooks.size,
            bookId = addedBooks.singleOrNull()?.id,
            duplicates = duplicates,
            issues = issues,
            seriesAdded = seriesNames.toList(),
            linked = linkedExisting + addedBooks.count { it.sourceUri != null },
            copied = addedBooks.count { it.sourceUri == null },
        )
    }

    private data class Inspection(
        val title: String,
        val author: String,
        val seriesName: String?,
        val seriesIndex: Double?,
        val coverBytes: ByteArray?,
        val pdfCover: android.graphics.Bitmap?,
        val pageCount: Int,
    )

    private fun inspect(format: BookFormat, file: File, dir: File, fallbackTitle: String): Inspection {
        return when (format) {
            BookFormat.TXT -> {
                TxtParser.inspect(file)
                Inspection(fallbackTitle, "", null, null, null, null, 0)
            }
            BookFormat.EPUB -> {
                val info = EpubParser.inspect(file, File(dir, "content"), fallbackTitle)
                Inspection(
                    title = info.title,
                    author = info.author,
                    seriesName = info.seriesName,
                    seriesIndex = info.seriesIndex,
                    coverBytes = info.coverBytes,
                    pdfCover = null,
                    pageCount = info.pageCount,
                )
            }
            BookFormat.PDF -> {
                val info = PdfTools.inspect(file)
                Inspection(
                    title = fallbackTitle,
                    author = "",
                    seriesName = null,
                    seriesIndex = null,
                    coverBytes = null,
                    pdfCover = info.coverBitmap,
                    pageCount = info.pageCount,
                )
            }
            BookFormat.DOCX -> {
                val info = DocxParser.inspect(file, fallbackTitle)
                Inspection(
                    title = info.title,
                    author = info.author,
                    seriesName = null,
                    seriesIndex = null,
                    coverBytes = info.coverBytes,
                    pdfCover = null,
                    pageCount = 0,
                )
            }
        }
    }

    private fun formatIndex(index: Double): String =
        if (index % 1.0 == 0.0) index.toInt().toString() else index.toString()

    private fun displayName(resolver: ContentResolver, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        var cursor: Cursor? = null
        return try {
            cursor = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else {
                uri.lastPathSegment
            }
        } catch (_: Exception) {
            uri.lastPathSegment
        } finally {
            cursor?.close()
        }
    }

    private fun copyAndHash(resolver: ContentResolver, uri: Uri, target: File): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        resolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
            }
        } ?: return null
        if (total == 0L) return null
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
