package meshsurvey.core.projects

import meshsurvey.core.projects.PairedGrid.Cell
import meshsurvey.core.projects.PairedGrid.Counts
import meshsurvey.core.projects.PairedGrid.Summary
import meshsurvey.core.projects.PairedGrid.Window
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import meshsurvey.core.projects.DirectionReview as D
import meshsurvey.core.projects.ProjectEvidence as E

/** The three smoke programs from the Project Desk handoff (EvidenceSmoke, DirectionSmoke, GridSmoke), as tests. */
class PackChecksTest {
    @Test fun evidenceWatchCases() {
        val base = E.Watch(100, 60, 0, true, grace = 5)
        fun test(w: E.Watch, want: E.Health, t: Long = 166) = assertEquals(want, E.classify(t, w), "$w at $t")
        test(base, E.Health.HEARD, 165)
        test(base, E.Health.OVERDUE)
        test(base.copy(receiverConnected = false), E.Health.OBSERVER_GAP)
        test(base.copy(listeningContinuouslySince = 155), E.Health.OBSERVER_GAP)
        test(base.copy(listeningContinuouslySince = 155), E.Health.OVERDUE, 221)
        test(base.copy(listeningContinuouslySince = null), E.Health.UNKNOWN)
        test(base.copy(expectedEvery = null), E.Health.NO_SCHEDULE)
        test(base.copy(maintenance = true), E.Health.MAINTENANCE)
        test(base.copy(operatorDownAt = 120), E.Health.OPERATOR_DOWN)
        test(base.copy(operatorDownAt = 90), E.Health.REVIEW)
        test(base.copy(lastContact = 201), E.Health.UNKNOWN)
        test(base.copy(lastContact = null), E.Health.UNKNOWN)
    }

    @Test fun evidenceMeasurementChecks() {
        val setup = E.Setup("p", "Meshtastic", "cfg", "home", "friend", "window", "known sends")
        val run = E.Run("a", setup, 20, 18, true)
        val data = listOf(run, run, run.copy(runId = "b", uniqueReceived = 17),
            run.copy(runId = "c", knownSends = null), run.copy(runId = "d", completeWindow = false),
            run.copy(runId = "e", setup = setup.copy(source = "friend", destination = "home")),
            run.copy(runId = "f", setup = setup.copy(protocol = "MeshCore")),
            run.copy(runId = "g", knownSends = 19), run.copy(runId = "h", setup = setup.copy(configId = "cfg2")))
        assertEquals(E.Goal(2, 1, 6), E.review(data, setup, 20, 90))
        assertTrue(runCatching { run.copy(uniqueReceived = 22) }.isFailure)
        assertTrue(runCatching { E.review(listOf(run, run.copy(uniqueReceived = 4)), setup, 20, 90) }.isFailure)
        assertEquals(0, E.review(listOf(run.copy(knownSends = null)), setup, 1, 1).eligible)
    }

    @Test fun directionalReview() {
        val route = D.Route("private-home", "private-relay", "private-end")
        val setup = E.Setup("private-project", "protocol", "radio-config", route.home, route.destination, "private-window", "controlled")
        fun run(index: Int, id: String, received: Int) = route.endpoints()[index].let { (x, y) -> E.Run(id, setup.copy(source = x, destination = y), 20, received, true) }
        val runs = (0..5).flatMap { listOf(run(it, "a$it", 19), run(it, "b$it", 18)) }
        fun review(a: List<E.Run>) = D.review(route, setup, a, 20, 90)
        val full = review(runs)
        assertTrue(full.endToEnd == D.Verdict.MET && full.viaLegs == D.Verdict.MET)
        assertFalse(full.toString().contains("private"))
        assertEquals(full, review(runs + runs))
        assertTrue(review(runs.drop(4)).let { it.viaLegs == D.Verdict.MET && it.endToEnd == D.Verdict.NEED_MORE })
        assertEquals(D.State.MISSING, review(runs.take(2)).rows[1].state)
        assertEquals(D.State.REPEAT, review(runs.take(3)).rows[1].state)
        assertEquals(D.State.MIXED, review(runs + run(0, "poor", 0)).rows[0].state)
        assertEquals(D.State.BELOW_GOAL, review(listOf(run(0, "x", 0), run(0, "y", 1))).rows[0].state)
        val gaps = listOf(runs[0].copy(knownSends = null), runs[1].copy(completeWindow = false))
        assertTrue(review(gaps).rows[0].let { it.state == D.State.INSUFFICIENT && it.excluded == 2 && it.sent == 0L })
        assertEquals(D.State.MISSING, review(listOf(runs[0].copy(setup = setup.copy(protocol = "different")))).rows[0].state)
        assertTrue(runCatching { review(runs + runs[0].copy(uniqueReceived = 0)) }.isFailure)
    }

    @Test fun pairedGrid() {
        fun row(i: Int, m: Int, n: Int = 20) = Counts(Cell(i, 0), n, m)
        val a = Window("exercise", 1, listOf(row(1, 10), row(2, 17), row(3, 6), row(4, 10), row(5, 2, 4)))
        val b = Window("exercise", 2, listOf(row(1, 16), row(2, 14), row(3, 6), row(6, 10), row(5, 16)))
        val compare = PairedGrid::compare
        assertEquals(Summary(3, 2, 1, 1, 1, 1, 5.0), compare(a, b, 10))
        assertNull(compare(a, b, 21).meanChangePP)
        assertEquals(5, compare(a, b.copy(counts = emptyList()), 1).missing)
        fun rejected(f: () -> Any) = assertIs<IllegalArgumentException>(runCatching(f).exceptionOrNull())
        rejected { compare(a, b.copy(series = "other"), 10) }
        rejected { compare(a, b.copy(counts = b.counts + b.counts.first()), 10) }
        rejected { compare(b, a, 10) }
        rejected { compare(a, a, 10) }
        rejected { compare(a, b, 0) }
        rejected { row(0, 21) }
        rejected { row(0, 0, 0) }
        assertEquals(0.0, compare(a.copy(counts = listOf(row(0, 1, 2), row(1, 0, 100))), b.copy(counts = listOf(row(0, 0, 2), row(1, 50, 100))), 1).meanChangePP)
    }
}
