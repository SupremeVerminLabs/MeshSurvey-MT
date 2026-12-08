package meshsurvey.core

import meshsurvey.core.update.UpdateFile
import meshsurvey.core.update.UpdateFiles
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A downloaded update file is used only if its size and SHA-256 match update.json. */
class UpdateFilesTest {
    private fun tmp(bytes: ByteArray) = File.createTempFile("upd", ".bin").apply { deleteOnExit(); writeBytes(bytes) }

    @Test fun sha256OfKnownInput() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", UpdateFiles.sha256(tmp("abc".encodeToByteArray())))
    }

    @Test fun acceptsMatchingFile() {
        val f = tmp("abc".encodeToByteArray())
        UpdateFiles.verify(f, UpdateFile("android", "x.apk", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3))
        assertTrue(f.exists())
    }

    @Test fun rejectsAndDeletesTamperedFile() {
        val f = tmp("abd".encodeToByteArray())
        assertFailsWith<IllegalStateException> {
            UpdateFiles.verify(f, UpdateFile("android", "x.apk", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3))
        }
        assertFalse(f.exists())
    }

    @Test fun rejectsAndDeletesWrongSize() {
        val f = tmp("abcd".encodeToByteArray())
        assertFailsWith<IllegalStateException> {
            UpdateFiles.verify(f, UpdateFile("android", "x.apk", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3))
        }
        assertFalse(f.exists())
    }
}
