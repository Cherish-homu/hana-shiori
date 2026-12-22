package io.github.hanashiori.reader.data

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryIndexTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun interruptedWritePreservesLastCompleteIndex() {
        val index = folder.newFile("library.json")
        index.writeText("old")
        assertThrows(IOException::class.java) {
            writeLibraryIndex(index) {
                it.write("partial".toByteArray())
                throw IOException("simulated write failure")
            }
        }
        assertEquals("old", index.readText())
        assertEquals(listOf(index.name), folder.root.list()?.toList())
    }

    @Test fun createsAndReplacesIndex() {
        val index = folder.root.resolve("library.json")
        writeLibraryIndex(index) { it.write("old".toByteArray()) }
        writeLibraryIndex(index) {
            it.write("new".toByteArray())
            assertEquals("old", index.readText())
        }
        assertEquals("new", index.readText())
    }
}
