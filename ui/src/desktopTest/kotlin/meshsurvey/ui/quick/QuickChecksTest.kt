package meshsurvey.ui.quick

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuickChecksTest {
    private fun r(id: String, v: QuickChecks.Verdict, note: String = "", build: String = "531", fps: Int? = 60) =
        QuickChecks.Result(id, v, note, build, 1_000L, fps)

    @Test fun votesSurviveSavingEvenWithTabsAndLineBreaksInTheNote() {
        val list = listOf(r("galaxy.filled", QuickChecks.Verdict.RIGHT), r("intro", QuickChecks.Verdict.OFF, "flicker\tat start\nthen \\ fine", fps = null))
        assertEquals(list, QuickChecks.decode(QuickChecks.encode(list)))
        assertEquals(emptyList(), QuickChecks.decode(null))
        assertEquals(1, QuickChecks.decode("bad line\n" + QuickChecks.encode(list.take(1)) + "\nx\tNOPE\t\t1\t2\t").size, "damaged lines are skipped")
        println("QUICK model: votes round-trip, damaged lines skipped")
    }

    @Test fun aNewVoteReplacesTheOldOneOnTheSameBuildOnly() {
        var list = QuickChecks.record(emptyList(), r("intro", QuickChecks.Verdict.OFF, "slow"))
        list = QuickChecks.record(list, r("intro", QuickChecks.Verdict.OFF, "old build", build = "530"))
        list = QuickChecks.record(list, r("intro", QuickChecks.Verdict.RIGHT))
        assertEquals(2, list.size)
        assertEquals(QuickChecks.Verdict.RIGHT, QuickChecks.latest(list, "intro", "531")?.verdict)
        assertEquals("old build", QuickChecks.latest(list, "intro", "530")?.note)
        assertEquals(1, QuickChecks.done(list, "531"))
        val many = (0 until 500).fold(emptyList<QuickChecks.Result>()) { l, i -> QuickChecks.record(l, r("intro", QuickChecks.Verdict.RIGHT, build = "b$i")) }
        assertEquals(QuickChecks.KEEP, many.size)
        assertEquals("b499", many.last().build)
        println("QUICK model: re-vote replaces, other builds kept, list capped")
    }

    @Test fun theReportNamesTheDeviceAndEveryCheck() {
        assertEquals(QuickChecks.all.size, QuickChecks.all.map { it.id }.toSet().size, "check ids are unique")
        val d = QuickChecks.Device("531", "Windows", 1280, 800, false)
        val text = QuickChecks.report(d, listOf(r("galaxy.filled", QuickChecks.Verdict.RIGHT), r("galaxy.clip", QuickChecks.Verdict.OFF, " bar stuck ", fps = 31),
            r("intro", QuickChecks.Verdict.OFF, build = "530")))
        assertTrue("Build 531 on Windows, screen 1280 x 800 dp, reduced motion off" in text, text)
        assertTrue("2 of ${QuickChecks.all.size} checked" in text, text)
        assertTrue("- Galaxy, filled: looks right (60 fps)" in text, text)
        assertTrue("- 5 second clip: something's off: bar stuck (31 fps)" in text, text)
        assertTrue("- First-launch galaxy: not checked" in text, "a vote on another build doesn't count: $text")
        assertEquals(QuickChecks.all.size, text.lines().count { it.startsWith("- ") })
        assertTrue(text.endsWith("No radio was read or written."))
        println("QUICK model: report lists device and all ${QuickChecks.all.size} checks")
    }
}
