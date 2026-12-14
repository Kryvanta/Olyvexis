package dev.kryvanta.olyvexis.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTransferStoreTest {
    @Test
    fun sanitizeRejectsTraversalAndControlChars() {
        assertNull(FileTransferStore.sanitizeFileName(".."))
        assertNull(FileTransferStore.sanitizeFileName("."))
        assertNull(FileTransferStore.sanitizeFileName("   "))
        assertEquals("secret.txt", FileTransferStore.sanitizeFileName("../../etc/secret.txt"))
        assertEquals("report.pdf", FileTransferStore.sanitizeFileName("C:\\Users\\test\\report.pdf"))
        assertEquals("hello world.txt", FileTransferStore.sanitizeFileName("hello%20world.txt"))
        assertEquals("clean.txt", FileTransferStore.sanitizeFileName("cl\u0000ea\nn.txt"))
    }

    @Test
    fun sanitizeTruncatesLongFileNamesPreservingExtension() {
        val longName = "a".repeat(200) + ".tar.gz"
        val result = FileTransferStore.sanitizeFileName(longName)!!
        assertTrue(result.length <= 120)
        assertTrue(result.endsWith(".gz"))
    }
}
