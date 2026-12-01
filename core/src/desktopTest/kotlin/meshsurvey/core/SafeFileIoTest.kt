package meshsurvey.core

import meshsurvey.core.io.FileIo
import meshsurvey.core.io.FileIoResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** GUI-04: Android save, open and MBTiles copy must report success only after the data is written and the stream closed. */
class SafeFileIoTest {
    private fun tmp(): File = File.createTempFile("fileio", ".mbtiles").also { it.delete(); it.deleteOnExit() }

    @Test fun saveToNullStreamFails() {
        assertIs<FileIoResult.Failed>(FileIo.write({ null }, byteArrayOf(1, 2)))
    }

    @Test fun saveFailsWhenWriteThrows() {
        val bad = object : OutputStream() { override fun write(b: Int) = throw IOException("disk full") }
        val r = FileIo.write({ bad }, byteArrayOf(1))
        assertIs<FileIoResult.Failed>(r)
        assertTrue(r.reason.contains("disk full"))
    }

    @Test fun saveFailsWhenCloseThrows() {
        // Data providers often only report the error on close; success must wait for it.
        val bad = object : ByteArrayOutputStream() { override fun close() = throw IOException("provider closed with error") }
        assertIs<FileIoResult.Failed>(FileIo.write({ bad }, byteArrayOf(1)))
    }

    @Test fun saveSucceedsOnlyAfterClose() {
        var closed = false
        val out = object : ByteArrayOutputStream() { override fun close() { closed = true; super.close() } }
        val r = FileIo.write({ out }, byteArrayOf(1, 2, 3))
        assertIs<FileIoResult.Ok<Unit>>(r)
        assertTrue(closed)
        assertEquals(listOf<Byte>(1, 2, 3), out.toByteArray().toList())
    }

    @Test fun saveFailsWhenOpeningThrows() {
        assertIs<FileIoResult.Failed>(FileIo.write({ throw SecurityException("no permission") }, byteArrayOf(1)))
    }

    @Test fun readFromNullStreamFailsInsteadOfLookingCancelled() {
        assertIs<FileIoResult.Failed>(FileIo.readText { null })
    }

    @Test fun readReturnsText() {
        val r = FileIo.readText { ByteArrayInputStream("hello".toByteArray()) }
        assertEquals("hello", (r as FileIoResult.Ok).value)
    }

    @Test fun readFailsWhenStreamThrows() {
        val bad = object : InputStream() { override fun read(): Int = throw IOException("revoked") }
        assertIs<FileIoResult.Failed>(FileIo.readText { bad })
    }

    @Test fun copyFromNullStreamFailsAndLeavesNoFile() {
        val dest = tmp()
        assertIs<FileIoResult.Failed>(FileIo.copy({ null }, dest))
        assertFalse(dest.exists())
    }

    @Test fun copyFailureMidwayLeavesNoPartialFile() {
        val dest = tmp()
        var n = 0
        val bad = object : InputStream() { override fun read(): Int = if (n++ < 3) 7 else throw IOException("read error") }
        assertIs<FileIoResult.Failed>(FileIo.copy({ bad }, dest))
        assertFalse(dest.exists())
        assertEquals(emptyList(), dest.parentFile.listFiles { f -> f.name.startsWith(dest.name) }!!.toList())
    }

    @Test fun copySucceedsWithCompleteFile() {
        val dest = tmp()
        val r = FileIo.copy({ ByteArrayInputStream(ByteArray(100_000) { it.toByte() }) }, dest)
        assertIs<FileIoResult.Ok<Unit>>(r)
        assertEquals(100_000L, dest.length())
        dest.delete()
    }
}
