package io.github.hanashiori.reader.data

import android.content.Context
import io.github.hanashiori.reader.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

class LibraryRepository(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    private val root = File(context.filesDir, "library").apply { mkdirs() }
    private val booksRoot = File(root, "books").apply { mkdirs() }
    private val incomingRoot = File(booksRoot, ".incoming").apply { mkdirs() }
    private val index = File(root, "library.json")
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val lock = Any()

    val incomingDir: File get() = incomingRoot

    fun load(): LibrarySnapshot = synchronized(lock) {
        if (!index.exists()) return LibrarySnapshot()
        val snapshot = runCatching {
            json.decodeFromString<LibrarySnapshot>(index.readText(Charsets.UTF_8))
        }.getOrElse { LibrarySnapshot() }
        val migrated = migrateStoredNames(snapshot)
        if (migrated !== snapshot) persist(migrated)
        migrated
    }

    private fun migrateStoredNames(snapshot: LibrarySnapshot): LibrarySnapshot {
        var changed = false
        val books = snapshot.books.map { book ->
            val old = File(root, book.storedFile)
            if (old.isFile && old.parentFile?.name == book.id && old.name.startsWith("original.") &&
                book.originalName.isNotBlank()
            ) {
                val target = File(old.parentFile, safeFileName(book.originalName))
                if (!target.exists()) old.renameTo(target)
                if (target.isFile) {
                    changed = true
                    book.copy(storedFile = relative(target))
                } else book
            } else book
        }
        return if (changed) snapshot.copy(books = books) else snapshot
    }

    private fun persist(snapshot: LibrarySnapshot) {
        synchronized(lock) {
            val temp = File(root, "library.json.tmp")
            temp.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            if (index.exists() && !index.delete()) {
                index.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            } else {
                temp.renameTo(index)
            }
        }
    }

    fun bookDir(book: Book): File = File(booksRoot, book.id).also { require(it.canonicalFile.parentFile == booksRoot.canonicalFile) }
    fun originalFile(book: Book): File = File(root, book.storedFile)
    fun coverFile(book: Book): File? =
        book.coverFile?.let { File(root, it) }?.takeIf { it.isFile && it.length() > 0 }

    fun addBook(book: Book) = synchronized(lock) {
        val snapshot = load()
        persist(snapshot.copy(books = snapshot.books + book))
    }

    fun createSeries(name: String): Series = synchronized(lock) {
        val snapshot = load()
        val existing = snapshot.series.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (existing != null) return existing
        val created = Series(UUID.randomUUID().toString(), name)
        persist(snapshot.copy(series = snapshot.series + created))
        created
    }

    fun saveBook(bookId: String, transform: (Book) -> Book) = synchronized(lock) {
        val snapshot = load()
        val updated = snapshot.books.map { if (it.id == bookId) transform(it) else it }
        persist(snapshot.copy(books = updated))
    }

    fun touch(bookId: String, whenMillis: Long) = synchronized(lock) {
        val snapshot = load()
        persist(snapshot.copy(books = snapshot.books.map {
            if (it.id == bookId) it.copy(lastOpenedAt = whenMillis) else it
        }))
    }

    fun delete(bookId: String) = synchronized(lock) {
        val snapshot = load()
        snapshot.books.firstOrNull { it.id == bookId }?.let {
            bookDir(it).deleteRecursively()
            File(context.cacheDir, "reader/${it.id}").deleteRecursively()
        }
        persist(snapshot.copy(books = snapshot.books.filterNot { it.id == bookId }))
    }

    fun newBookDirectory(id: String): File = File(booksRoot, id).apply { mkdirs() }

    fun newIncomingFile(): File = File(incomingRoot, UUID.randomUUID().toString())

    fun commitIncoming(temp: File, id: String, originalName: String): File {
        val dir = newBookDirectory(id)
        val target = File(dir, safeFileName(originalName))
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        return target
    }

    private fun safeFileName(name: String): String {
        val cleaned = name
            .replace(Regex("[\\/:*?\"<>|]"), "_")
            .replace(Regex("[\u0000-\u001f]"), "_")
            .trim()
            .ifBlank { "book.epub" }
        if (cleaned.length <= 180 && cleaned.toByteArray().size <= 240) return cleaned
        val dot = cleaned.lastIndexOf('.')
        val extension = if (dot > 0) cleaned.substring(dot).take(12) else ""
        var stem = cleaned.removeSuffix(extension).take(180 - extension.length)
        while ((stem + extension).toByteArray().size > 240) stem = stem.dropLast(1)
        return stem.trimEnd().trimEnd { it.isHighSurrogate() } + extension
    }

    fun relative(file: File): String = file.relativeTo(root).invariantSeparatorsPath

    fun loadSettings(): ReaderSettings {
        val defaults = ReaderSettings()
        return ReaderSettings(
            mode = runCatching { ReadingMode.valueOf(prefs.getString("mode", defaults.mode.name)!!) }
                .getOrDefault(defaults.mode),
            theme = runCatching { ReaderTheme.valueOf(prefs.getString("theme", defaults.theme.name)!!) }
                .getOrDefault(defaults.theme),
            font = runCatching { ReaderFont.valueOf(prefs.getString("font", defaults.font.name)!!) }
                .getOrDefault(defaults.font),
            customFontFile = prefs.getString("customFontFile", null),
            fontSize = prefs.getFloat("fontSize", defaults.fontSize).coerceIn(10f, 56f),
            lineHeight = prefs.getFloat("lineHeight", defaults.lineHeight).coerceIn(0.8f, 3.5f),
            fixedFit = runCatching { FixedFit.valueOf(prefs.getString("fixedFit", defaults.fixedFit.name)!!) }
                .getOrDefault(defaults.fixedFit),
            pageCurl = prefs.getBoolean("pageCurl", false),
            volumeKeyPaging = prefs.getBoolean("volumeKeyPaging", false),
        )
    }

    fun saveSettings(settings: ReaderSettings) {
        prefs.edit()
            .putString("mode", settings.mode.name)
            .putString("theme", settings.theme.name)
            .putString("font", settings.font.name)
            .putString("customFontFile", settings.customFontFile)
            .putFloat("fontSize", settings.fontSize)
            .putFloat("lineHeight", settings.lineHeight)
            .putString("fixedFit", settings.fixedFit.name)
            .putBoolean("pageCurl", settings.pageCurl)
            .putBoolean("volumeKeyPaging", settings.volumeKeyPaging)
            .apply()
    }

    suspend fun migrateIfNeeded() = withContext(Dispatchers.IO) {
        if (!booksRoot.exists()) booksRoot.mkdirs()
        File(root, "library.json.tmp").delete()
    }
}
