package io.github.hanashiori.reader.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

// Cache only parsed posts and decoded/validated attachment files, never raw
// login forms or Cookie headers. Revalidate the first page on every attempt.
internal class ThreadCache(root: File, tid: String, cookie: String?, fresh: Boolean) {
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private val auth = cookie.orEmpty().split(';').map { it.trim() }
        .filter { it.substringBefore('=').endsWith("_auth") }.sorted().joinToString(";")
    private val parent = File(root, "forum-resume")
    private val dir = File(parent, hash("$tid|$auth"))
    init {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        parent.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
        if (fresh) clear()
        dir.mkdirs()
    }

    fun clear() { dir.deleteRecursively() }
    private fun write(path: String, bytes: ByteArray) {
        val tmp = File(dir, "pending")
        if (!dir.isDirectory) dir.mkdirs()
        tmp.writeBytes(bytes)
        check(tmp.renameTo(File(dir, path))) { "无法保存断点，请检查可用空间" }
    }

    fun readPage(index: Int): ThreadPage? {
        val file = File(dir, "$index.gz")
        if (!file.isFile) return null
        return runCatching {
            GZIPInputStream(file.inputStream()).bufferedReader().use { Json.decodeFromString<ThreadPage>(it.readText()) }
        }.getOrNull()
    }

    fun savePage(index: Int, page: ThreadPage) {
        if (index == 1 && readPage(1) != page) clear()
        val data = java.io.ByteArrayOutputStream()
        GZIPOutputStream(data).bufferedWriter().use { it.write(Json.encodeToString(page)) }
        write("$index.gz", data.toByteArray())
    }

    fun image(url: String) = File(dir, hash(url)).takeIf { it.isFile }?.readBytes()
    fun saveImage(url: String, data: ByteArray) = write(hash(url), data)
}
