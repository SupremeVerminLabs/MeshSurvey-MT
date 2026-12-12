package meshsurvey.core

import meshsurvey.core.update.InstallStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the update screen says for each result Android's installer reports (PackageInstaller.STATUS_* values). */
class InstallStatusTest {
    @Test fun eachInstallerResultGetsAPlainMessage() {
        assertNull(InstallStatus.problem(0, null))                                   // success: the app restarts as the new version
        assertTrue(InstallStatus.problem(3, null)!!.contains("cancelled"))          // the user tapped Cancel
        assertTrue(InstallStatus.problem(5, null)!!.contains("signed"))             // another signing key (debug vs release)
        assertTrue(InstallStatus.problem(6, null)!!.contains("storage"))
        assertTrue(InstallStatus.problem(2, null)!!.contains("blocked"))
        assertTrue(InstallStatus.problem(8, null)!!.contains("timed out"))
        // unknown codes and generic failures keep Android's own detail
        assertEquals("Android's installer failed (code 1): disk full?", InstallStatus.problem(1, "disk full?"))
        assertEquals("Android's installer failed (code 42)", InstallStatus.problem(42, null))
    }
}
