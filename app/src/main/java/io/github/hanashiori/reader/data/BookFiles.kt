package io.github.hanashiori.reader.data

import android.content.Context
import android.net.Uri
import android.content.Intent
import android.provider.DocumentsContract
import java.io.File
import java.io.InputStream

object BookFiles {
    private fun hasGrant(context: Context, uri: Uri): Boolean = runCatching { context.contentResolver.persistedUriPermissions }.getOrNull().orEmpty().any { grant ->
        grant.isReadPermission && (grant.uri == uri || runCatching {
            grant.uri.authority == uri.authority && DocumentsContract.isTreeUri(grant.uri) &&
                DocumentsContract.isTreeUri(uri) && DocumentsContract.getTreeDocumentId(grant.uri) == DocumentsContract.getTreeDocumentId(uri)
        }.getOrDefault(false))
    }
    fun retain(context: Context, uri: Uri): Boolean {
        if (hasGrant(context, uri)) return true
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        return hasGrant(context, uri)
    }

    fun input(context: Context, book: Book, fallback: File): InputStream =
        book.sourceUri?.let { context.contentResolver.openInputStream(Uri.parse(it))
            ?: error("原书无法读取，请重新选择文件") } ?: fallback.inputStream()

    fun sourceStamp(context: Context, book: Book): String {
        val uri = Uri.parse(book.sourceUri ?: error("没有原书位置"))
        var size = "";var modified = ""
        try {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val a = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    val b = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (a >= 0) size = cursor.getString(a).orEmpty()
                    if (b >= 0) modified = cursor.getString(b).orEmpty()
                }
            }
        } catch (_: Exception) { }
        return "${book.sha256}:$size:$modified"
    }

    fun descriptor(context: Context, book: Book): android.os.ParcelFileDescriptor =
        try { context.contentResolver.openFileDescriptor(Uri.parse(book.sourceUri), "r")
            ?: throw BookImportException("原书无法读取，请重新选择文件") }
        catch (e: Exception) { throw BookImportException("原书已移动、删除或授权失效，请重新选择文件") }

    fun <T> readable(context: Context, book: Book, fallback: File, block: (File) -> T): T {
        if (book.sourceUri == null) return block(fallback)
        // DOCX needs random ZIP entry access. Keep its working copy in cache
        // only for the duration of parsing; EPUB and PDF use streams/FDs.
        val dir = File(context.cacheDir, "source-open").apply { mkdirs() }
        val temp = File.createTempFile("source-", ".${book.format.name.lowercase()}", dir)
        try {
            input(context, book, fallback).use { src -> temp.outputStream().use { src.copyTo(it) } }
            return block(temp)
        } finally { temp.delete() }
    }

}

object ReaderCache {
    private const val LIMIT = 64L * 1024 * 1024
    private fun root(context: Context) = File(context.cacheDir, "reader").apply { mkdirs() }
    fun bytes(file: File): Long = if (!file.exists()) 0 else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    fun legacy(context: Context): List<File> = File(context.filesDir, "library/books").listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith(".") }.map { File(it, "content") }
        .filter { File(it, ".hana-extracted-v4").isFile || File(it, "hana-reader.html").isFile }
    fun removeLegacy(context: Context) { legacy(context).forEach { it.deleteRecursively() } }
    fun prepare(context: Context, id: String): File {
        val dir = File(root(context), id.replace(Regex("[^A-Za-z0-9_-]"), "_")).apply { mkdirs() }
        dir.setLastModified(System.currentTimeMillis());return dir
    }
    fun trim(context: Context, active: File) {
        var total = bytes(root(context))
        root(context).listFiles().orEmpty().filter { it != active }.sortedBy { it.lastModified() }.forEach {
            if (total > LIMIT) { val size = bytes(it);if (it.deleteRecursively()) total -= size }
        }
    }
    fun clear(context: Context): Long {
        val size = bytes(root(context)) + legacy(context).sumOf(::bytes)
        root(context).deleteRecursively();removeLegacy(context)
        File(context.cacheDir, "source-open").deleteRecursively()
        return size
    }
    fun cacheBytes(context: Context) = bytes(root(context)) + legacy(context).sumOf(::bytes)
}
