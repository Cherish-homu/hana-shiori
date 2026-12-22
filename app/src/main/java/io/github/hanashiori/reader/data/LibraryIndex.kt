package io.github.hanashiori.reader.data

import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

// Keep the previous index readable until the replacement is complete.
internal fun writeLibraryIndex(index: File, write: (OutputStream) -> Unit) {
    val temp = File.createTempFile("library.", ".tmp", index.absoluteFile.parentFile)
    try {
        temp.outputStream().use {
            write(it)
            it.fd.sync()
        }
        Files.move(temp.toPath(), index.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}
