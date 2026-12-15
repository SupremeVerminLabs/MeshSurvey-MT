package meshsurvey.core

import meshsurvey.core.fleet.Deployment
import meshsurvey.core.fleet.Deployments
import meshsurvey.core.fleet.Fleet
import meshsurvey.core.fleet.Visit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeploymentsTest {
    private val now = 1_800_000_000_000L
    private val day = Deployments.DAY_MS

    @Test fun recordsSurviveSaveAndLoadIncludingTextWithCommasQuotesAndNewLines() {
        val list = Deployments.demo(now) + Deployment(9, "Odd \"name\", here", "Line one\nline two", null, null, null, now, notes = "a,b;c")
        val back = Deployments.decode(Deployments.encode(list))
        assertEquals(list, back)
    }

    @Test fun damagedEntryIsSkippedAndTheRestKept() {
        val good = Deployments.encode(listOf(Deployment(1, "A", installedMs = now)))
        val broken = good.replace("\"items\":[", "\"items\":[{\"name\":\"no id\"},")
        assertEquals(listOf("A"), Deployments.decode(broken).map { it.name })
        assertEquals(emptyList(), Deployments.decode("not json"))
        assertEquals(emptyList(), Deployments.decode(null))
    }

    @Test fun remindersComeFromTheNodeListAndTheLastVisit() {
        val nodes = Fleet.demoNodes(now / 1000).associateBy { it.num }
        val recs = Deployments.demo(now).associateBy { it.name }
        fun r(name: String) = Deployments.reminders(recs.getValue(name), recs.getValue(name).nodeNum?.let(nodes::get), now)
        // Ridge North: silent 9 h, battery 9 %, last visit 230 days ago.
        assertEquals(listOf(Deployments.Reminder.SILENT, Deployments.Reminder.LOW_BATTERY, Deployments.Reminder.VISIT_DUE), r("Ridge North"))
        // Hilltop: heard 7 minutes ago, battery reads 101 (powered), visited 40 days ago.
        assertEquals(emptyList(), r("Hilltop Router"))
        assertEquals(emptyList(), r("Old Cabin Node"), "retired records never nag")
    }

    @Test fun aVisitResetsTheVisitReminderAndAnUnknownNodeIsCalledOut() {
        val d = Deployment(1, "X", nodeNum = 42, installedMs = now - 400 * day)
        assertEquals(listOf(Deployments.Reminder.NEVER_HEARD, Deployments.Reminder.VISIT_DUE), Deployments.reminders(d, null, now))
        val visited = Deployments.addVisit(listOf(d), 1, Visit(now - day, "checked")).single()
        assertEquals(listOf(Deployments.Reminder.NEVER_HEARD), Deployments.reminders(visited, null, now))
        assertEquals(listOf(Deployments.Reminder.VISIT_DUE), Deployments.reminders(visited, null, now, visitEveryDays = 0).filter { !it.bad && it != Deployments.Reminder.NEVER_HEARD })
    }

    @Test fun problemsSortFirstAndRetiredLastAndTheReportListsEveryRecord() {
        val nodes = Fleet.demoNodes(now / 1000).associateBy { it.num }
        val list = Deployments.demo(now)
        val order = Deployments.sorted(list, nodes, now).map { it.name }
        assertEquals("Ridge North", order.first())
        assertEquals("Old Cabin Node", order.last())
        val text = Deployments.report(list, nodes, now) { "t$it" }
        list.forEach { assertTrue(it.name in text) }
        assertTrue("4 in service, 1 retired" in text)
        assertTrue("Visit t${now - 40 * day}: Swapped coax connector" in text)
    }

    @Test fun upsertReplacesByIdOrAdds() {
        val a = Deployment(1, "A", installedMs = now)
        val list = Deployments.upsert(listOf(a), a.copy(name = "A2"))
        assertEquals(listOf("A2"), list.map { it.name })
        assertEquals(2, Deployments.upsert(list, Deployment(Deployments.nextId(list), "B", installedMs = now)).size)
    }
}
