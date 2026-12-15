package meshsurvey.core.toolkit

import meshsurvey.core.community.Contributions
import meshsurvey.core.community.PrivacyZone
import meshsurvey.core.community.ShareSettings
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Milestone 0: the pre-alpha toolkit build can never write to the community server or update itself. */
class BuildVariantTest {
    private fun <T> prealpha(block: () -> T): T {
        BuildVariant.enableToolkitPrealpha()
        try { return block() } finally { BuildVariant.resetForTests() }
    }

    private fun ready(st: SqlStore) = Contributions(st, "t").also {
        it.update(ShareSettings(zones = listOf(PrivacyZone(37.95, -122.0)), zonesConfirmed = true))
    }

    @Test fun stableBuildsAreUnchanged() {
        assertEquals(false, BuildVariant.toolkitPrealpha)
        assertNull(BuildVariant.communityWritesBlocked)
        assertNull(BuildVariant.updatesBlocked)
        assertEquals("MeshSurvey Lite", BuildVariant.productName())
    }

    @Test fun prealphaNeverPostsUploadsWithdrawalsOrReports() = prealpha {
        val c = ready(SqlStore(testDriver()))
        val noPost: (String, String) -> String = { _, _ -> fail("the pre-alpha must not contact the community server") }
        val up = c.upload("any-session", { "2026-12-14" }, emptySet(), 1_000, noPost)
        val wd = c.withdraw("any-session", 1_000, noPost)
        val rp = c.reportOddity("odd", 1.0, 2.0, "2026-12-14", noPost)
        listOf(up, wd, rp).forEach { assertTrue(it.contains("pre-alpha"), it) }
    }

    @Test fun prealphaRefusesUpdatesAndIsLabelled() = prealpha {
        assertTrue(BuildVariant.updatesBlocked!!.contains("does not update itself"))
        assertEquals("MeshSurvey Toolkit · PRE-ALPHA", BuildVariant.productName())
    }
}
