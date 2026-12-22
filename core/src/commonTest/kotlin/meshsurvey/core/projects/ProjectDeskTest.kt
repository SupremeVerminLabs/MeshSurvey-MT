package meshsurvey.core.projects

import meshsurvey.core.fleet.Deployment
import meshsurvey.core.fleet.Deployments
import meshsurvey.core.fleet.Passport
import meshsurvey.core.fleet.SitePhoto
import meshsurvey.core.fleet.SiteTask
import meshsurvey.core.fleet.Visit
import meshsurvey.core.model.Source
import meshsurvey.core.model.TestMode
import meshsurvey.core.model.TestRole
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import meshsurvey.core.proto.NodeRecord
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectDeskTest {
    private val now = 1_780_000_000_000L
    private val day = 86_400_000L

    // ---- projects ----

    @Test fun projectsRoundTripAndKeepSessionsByIdOnly() {
        var list = listOf(Projects.newProject("p1", "Reach Sam", now, "From the house to Sam's"), Projects.newProject("p2", "Hill", now))
        list = Projects.attach(list, "p1", "s1"); list = Projects.attach(list, "p1", "s1"); list = Projects.attach(list, "p2", "s2")
        assertEquals(listOf("s1"), list[0].sessionIds, "attaching twice keeps one")
        assertEquals(listOf("s3"), Projects.unfiled(listOf("s1", "s2", "s3"), list))
        list = Projects.detach(list, "p1", "s1")
        assertEquals(listOf("s1", "s3"), Projects.unfiled(listOf("s1", "s2", "s3"), list), "detaching makes it Unfiled again, never deleted")
        val back = Projects.decodeList(Projects.encodeList(list), now)!!
        assertEquals(list, back)
    }

    @Test fun damagedProjectIsSkippedAndBadSaveRecoversTheLastGoodCopy() {
        val good = Projects.encodeList(listOf(Projects.newProject("p1", "One", now)))
        val withBad = good.replace("\"items\":[", "\"items\":[{\"title\":\"no id\"},")
        assertEquals(listOf("p1"), Projects.decodeList(withBad, now)!!.map { it.id })
        val kv = mutableMapOf<String, String>()
        val store = ProjectStore({ kv[it] }, { k, v -> kv[k] = v })
        store.save(listOf(Projects.newProject("p1", "One", now)))
        store.save(listOf(Projects.newProject("p1", "One", now), Projects.newProject("p2", "Two", now)))
        kv[Projects.META_KEY] = "{\"items\": [ broken"      // an interrupted or damaged write
        val loaded = store.load()
        assertTrue(store.recovered)
        assertEquals(listOf("p1"), loaded.map { it.id }, "the copy before the last save comes back")
    }

    @Test fun impossibleTimesAndDuplicatesAreRefused() {
        val p = Projects.encodeProject(Projects.newProject("p", "T", now)).toString()
        val future = p.replace("\"created\":$now", "\"created\":${now + 10 * day}")
        assertTrue(runCatching { Projects.decodeProject(kotlinx.serialization.json.Json.parseToJsonElement(future) as kotlinx.serialization.json.JsonObject, now) }.isFailure)
        val dup = Projects.newProject("p", "T", now).copy(sessionIds = listOf("a", "a"))
        assertTrue(runCatching { Projects.decodeProject(Projects.encodeProject(dup), now) }.isFailure)
    }

    // ---- bundle ----

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    private fun png(): String = kotlin.io.encoding.Base64.Default.encode(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0))

    @Test fun bundleRoundTripPreviewAndApply() {
        val p = Projects.newProject("p1", "Reach Sam", now).copy(sessionIds = listOf("s1", "s9"))
        val site = Passport.create(Deployment(7, "Hilltop", "north tank", installedMs = now - day, antenna = "5.8 dBi", projectId = "p1",
            tag = "MS-AAAA-BBBB", photos = listOf(SitePhoto("ph1", now - day))), now)
        val text = ProjectBundle.write(p, listOf(site), mapOf("ph1" to png()), now)
        val other = Deployment(7, "Not in project", installedMs = now - day)
        val r = ProjectBundle.read(text, now, listOf(p.copy(title = "Old title")), setOf("s1"))
        assertIs<ProjectBundle.Result.Ok>(r)
        assertEquals("Old title", r.preview.replaces)
        assertEquals(1, r.preview.sessionsHere); assertEquals(1, r.preview.sessionsMissing)
        val (projects, sites, photos) = ProjectBundle.apply(r.preview, listOf(p), listOf(other, site.copy(id = 3)))
        assertEquals(1, projects.size)
        assertEquals(listOf("Not in project", "Hilltop"), sites.map { it.name }, "only this project's records are replaced")
        assertEquals(sites.size, sites.map { it.id }.toSet().size, "fresh local ids, no clash")
        assertEquals(setOf("ph1"), photos.keys)
        assertEquals(1, sites.last().installed.size)
    }

    @Test fun badFilesAreRefusedWithAReason() {
        val p = Projects.newProject("p1", "X", now)
        val ok = ProjectBundle.write(p, emptyList(), emptyMap(), now)
        fun refused(t: String) = assertIs<ProjectBundle.Result.Refused>(ProjectBundle.read(t, now, emptyList(), emptySet()), t.take(80))
        refused("not json")
        refused(ok.replace("\"v\":1", "\"v\":9"))
        refused(ok.replace(Projects.FORMAT, "something-else"))
        val twoSites = ProjectBundle.write(p, listOf(Deployment(1, "A", installedMs = now), Deployment(1, "B", installedMs = now)), emptyMap(), now)
        refused(twoSites)
        val badPhoto = ProjectBundle.write(p, listOf(Deployment(1, "A", installedMs = now, photos = listOf(SitePhoto("x", now)))), mapOf("x" to "bm90IGEgcGljdHVyZQ=="), now)
        refused(badPhoto)
        val missingPhoto = ProjectBundle.write(p, listOf(Deployment(1, "A", installedMs = now, photos = listOf(SitePhoto("x", now)))), emptyMap(), now)
        val r = assertIs<ProjectBundle.Result.Ok>(ProjectBundle.read(missingPhoto, now, emptyList(), emptySet()))
        assertEquals(1, r.preview.photosMissing, "one lost photo never blocks the rest of a file")
        assertTrue(r.preview.lines().any { "1 photo(s)" in it && "aren't in the file" in it })
    }

    /** Audit 2026-12-21: a clock set back hid every project, and two saves later they were gone. */
    @Test fun aWrongClockOrADamagedEntryNeverLosesAProject() {
        val kv = mutableMapOf<String, String>()
        val store = ProjectStore({ kv[it] }, { k, v -> kv[k] = v })
        val ahead = Projects.newProject("p1", "Made with the clock years ahead", now + 900 * day)
        store.save(listOf(ahead))
        assertEquals(listOf(ahead), store.load())
        kv[Projects.META_KEY] = kv.getValue(Projects.META_KEY).replace("\"items\":[", "\"items\":[{\"title\":\"no id\"},")
        repeat(3) { store.save(store.load()) }
        assertEquals(listOf("p1"), store.load().map { it.id })
        assertTrue("no id" in kv.getValue(Projects.META_KEY), "an entry this app can't read is written back, not dropped")
    }

    /** Audit 2026-12-21: opening an older file deleted the installs, visits and runs recorded since. */
    @Test fun openingAnOlderFileKeepsWhatWasRecordedSince() {
        fun run(id: String, ms: Long) = LinkRun(id, ms, DirectionReview.Direction.HOME_DESTINATION, "m", "s", "p", 20, 18)
        val p = Projects.newProject("p1", "Hill", now - 9 * day).copy(runs = listOf(run("r1", now - 8 * day)), sessionIds = listOf("s1"))
        val a = Passport.create(Deployment(3, "Hilltop", installedMs = now - 8 * day, antenna = "whip", projectId = "p1", tasks = listOf(SiteTask("seal box"))), now - 8 * day)
        val file = ProjectBundle.write(p, listOf(a), emptyMap(), now - 7 * day)
        val a2 = Passport.confirmInstall(a.copy(antenna = "omni", tag = "MS-AAAA-BBBB", visits = listOf(Visit(now - day, "swapped")),
            photos = listOf(SitePhoto("ph", now - day)), tasks = listOf(SiteTask("seal box", done = true))), now - day, "")
        val b = Deployment(4, "Quarry", installedMs = now - 2 * day, projectId = "p1")
        val p2 = p.copy(runs = p.runs + run("r2", now - day), sessionIds = listOf("s1", "s2"))
        val pv = assertIs<ProjectBundle.Result.Ok>(ProjectBundle.read(file, now, listOf(p2), emptySet())).preview
        assertTrue(pv.lines(listOf(p2), listOf(a2, b)).any { "Quarry" in it && "stay" in it })
        val (projects, sites, _) = ProjectBundle.apply(pv, listOf(p2), listOf(a2, b))
        assertEquals(listOf("r1", "r2"), projects.single().runs.map { it.id }); assertEquals(listOf("s1", "s2"), projects.single().sessionIds)
        assertEquals(listOf(3L, 4L), sites.map { it.id })
        val m = sites[0]
        assertEquals("whip", m.antenna, "the plan comes from the file")
        assertEquals(2, m.installed.size); assertEquals("MS-AAAA-BBBB", m.tag); assertEquals(1, m.visits.size); assertEquals(1, m.photos.size)
        assertEquals(listOf(SiteTask("seal box", true)), m.tasks)
        // two different R2s: both records are kept
        val other = Passport.confirmInstall(a.copy(antenna = "yagi"), now - 3 * day, "")
        val pv2 = assertIs<ProjectBundle.Result.Ok>(ProjectBundle.read(ProjectBundle.write(p, listOf(other), emptyMap(), now), now, listOf(p2), emptySet())).preview
        val both = ProjectBundle.apply(pv2, listOf(p2), listOf(a2, b)).second
        assertEquals(listOf(a2, b), both.take(2)); assertEquals("Hilltop (from the file)", both[2].name)
    }

    @Test fun cellsAtOppositeEndsOfTheRangeAreRefused() {
        val rows = listOf(GridRow("2026-06-01", "s", Int.MIN_VALUE, 0, 10, 5), GridRow("2026-06-02", "s", Int.MAX_VALUE, 0, 10, 5))
        assertTrue("span" in CoverageReplay.validate(rows).orEmpty())
    }

    // ---- passport ----

    @Test fun savingTheEditFormKeepsWhatWasRecordedWhileItWasOpen() {
        val opened = Passport.create(Deployment(1, "Hill", installedMs = now - day, antenna = "whip"), now - day)
        val since = opened.copy(visits = listOf(Visit(now, "looked")), photos = listOf(SitePhoto("p", now)), tag = "MS-AAAA-BBBB", maintenance = true)
        val saved = Deployments.withPlan(since, opened.copy(name = "Hilltop", antenna = "omni", heightM = 6.0, projectId = "p1"))
        assertEquals(since.copy(name = "Hilltop", antenna = "omni", heightM = 6.0, projectId = "p1"), saved)
    }

    @Test fun anUnpluggedReceiverIsNotAVisitDue() {
        val n = NodeRecord(5L, null, "Hill", null, null, null, null, null, now / 1000 - 8 * 3600, null, null, false)
        val d = Deployment(1, "Hill", nodeNum = 5L, installedMs = now - day)
        val off = Deployments.Receiver(false, null)
        assertEquals("CAN'T TELL", Deployments.status(Deployments.reminders(d, n, now, receiver = off)))
        assertEquals("VISIT DUE", Deployments.status(Deployments.reminders(d.copy(installedMs = now - 400 * day), n, now, receiver = off)))
        assertEquals("MAINTENANCE", Deployments.status(Deployments.reminders(d.copy(maintenance = true), n, now, receiver = off)))
        val text = Deployments.report(listOf(d), mapOf(5L to n), now, off) { "" }
        assertTrue("can't tell" in text && "not heard for" !in text, text)
    }

    @Test fun plannedVersusInstalledIsAppendOnly() {
        val created = Passport.create(Deployment(1, "Hilltop", installedMs = now - 30 * day, heightM = 6.0, antenna = "Stock whip"), now)
        assertEquals(1, created.installed.size, "a new record with a plan records R1")
        val edited = created.copy(antenna = "5.8 dBi omni", heightM = 8.0, notes = "gate key")
        assertEquals(listOf(Passport.Field.HEIGHT, Passport.Field.ANTENNA), Passport.differences(edited))
        assertEquals("Stock whip", Passport.latest(edited)!!.antenna, "editing the plan never rewrites an install")
        val withPhoto = edited.copy(photos = listOf(SitePhoto("p", now)), visits = listOf(Visit(now, "looked")))
        assertEquals(created.installed, withPhoto.installed)
        val r2 = Passport.confirmInstall(withPhoto, now, "swapped antenna")
        assertEquals(listOf(1, 2), r2.installed.map { it.n })
        assertEquals(created.installed[0], r2.installed[0])
        assertTrue(Passport.differences(r2).isEmpty())
        val back = Passport.copyToPlan(r2, r2.installed[0])
        assertEquals("Stock whip", back.antenna); assertEquals(2, back.installed.size, "copy to plan doesn't move the install pointer")
        val legacy = Deployment(2, "Old", installedMs = now - 400 * day, antenna = "whip")
        assertNull(Passport.latest(legacy), "older records stay without invented installs")
        assertEquals(legacy, Deployments.decode(Deployments.encode(listOf(legacy))).single())
        assertEquals(r2, Deployments.decode(Deployments.encode(listOf(r2))).single())
    }

    @Test fun tagsAreRandomNormalisedAndDuplicatesFound() {
        val t = Passport.newTag(Random(1))
        assertTrue(Regex("MS-[0-9A-Z]{4}-[0-9A-Z]{4}").matches(t))
        val sites = listOf(Deployment(1, "A", installedMs = now, tag = t), Deployment(2, "B", installedMs = now, tag = "MS-0000-1111"))
        assertEquals(listOf(1L), Passport.findTag(sites, t.lowercase().replace("-", " ")).map { it.id })
        assertEquals(listOf(2L), Passport.findTag(sites, "ms-oooo-iiii").map { it.id }, "O and I read as 0 and 1")
        assertTrue(Passport.findTag(sites, "MS-ZZZZ-ZZZZ").isEmpty())
        assertEquals(1, Passport.duplicateTags(sites + Deployment(3, "C", installedMs = now, tag = t)).size)
        assertFalse(Passport.tagText(sites[0]).contains("A\n"))
    }

    @Test fun serviceRunGroupsSparesWithoutInventingQuantities() {
        val sites = listOf(
            Deployment(1, "Hilltop", installedMs = now, spares = listOf("N-type connector", "18650 cell"), tasks = listOf(SiteTask("clean panel"), SiteTask("done one", true))),
            Deployment(2, "Ridge", installedMs = now, spares = listOf("n-type  connector")),
        )
        val sp = Passport.spares(sites)
        assertEquals(listOf("18650 cell" to listOf("Hilltop"), "N-type connector" to listOf("Hilltop", "Ridge")), sp)
        val text = Passport.serviceRun(sites, now) { "t$it" }
        assertTrue("[ ] clean panel" in text); assertFalse("done one" in text)
        assertTrue("PRIVATE" in text)
    }

    @Test fun unpluggedReceiverNeverMakesOutages() {
        // seven installs, all last heard 8 h ago; the receiver was unplugged for most of that time
        val nodes = (1..7).associate { i -> i.toLong() to NodeRecord(i.toLong(), null, null, null, null, null, null, null, (now - 8 * 3_600_000L) / 1000, null, null, false) }
        val sites = (1..7).map { i -> Deployment(i.toLong(), "Site $i", installedMs = now - day, nodeNum = i.toLong()) }
        fun outages(rx: Deployments.Receiver?) = sites.sumOf { d -> Deployments.reminders(d, nodes[d.nodeNum], now, receiver = rx).count { it.bad } }
        assertEquals(0, outages(Deployments.Receiver(connected = false, listeningSinceMs = null)))
        assertEquals(0, outages(Deployments.Receiver(connected = true, listeningSinceMs = now - 3_600_000L)), "listening only 1 h: can't tell yet")
        assertEquals(7, outages(Deployments.Receiver(connected = true, listeningSinceMs = now - 12 * 3_600_000L)), "listened all along: really silent")
        val scheduled = sites[0].copy(checkInEveryMin = 60)
        assertEquals(listOf(Deployments.Reminder.OVERDUE), Deployments.reminders(scheduled, nodes[1L], now, receiver = Deployments.Receiver(true, now - 3 * 3_600_000L)).filter { it.bad })
        val down = sites[0].copy(operatorDownMs = now - day)
        assertEquals(listOf(Deployments.Reminder.REVIEW), Deployments.reminders(down, nodes[1L], now, receiver = Deployments.Receiver(true, now - day)).filter { it.bad })
    }

    // ---- link check ----

    @Test fun linkCheckExampleReportAndGroups() {
        val (route, runs) = LinkCheck.example(now)
        val g = LinkCheck.groups(runs).single()
        val r = LinkCheck.review("p", route, g, runs)!!
        assertEquals(DirectionReview.State.MET, r.rows[0].state)
        assertEquals(DirectionReview.State.MIXED, r.rows[1].state)
        assertEquals(DirectionReview.State.REPEAT, r.rows[4].state)
        assertEquals(DirectionReview.State.MISSING, r.rows[5].state)
        assertEquals(DirectionReview.Direction.DESTINATION_RELAY, LinkCheck.nextToFill(r))
        val json = LinkCheck.reportJson(r, "example")
        for (secret in listOf("Home", "Hill relay", "Friend", "LongFast", "upstairs", "Meshtastic")) assertFalse(secret in json, secret)
        val other = runs.first().copy(id = "x", protocol = "MeshCore")
        assertEquals(2, LinkCheck.groups(runs + other).size, "another protocol is never mixed in")
        assertNull(LinkCheck.review("p", LinkRoute("A", "A", "B"), g, runs), "three different places are needed")
    }

    @Test fun runFromARecordedLinkTest() {
        val t = TestSession("t1", TestRole.entries.first(), TestMode.entries.first(), 5L, 1L, now - 3_600_000L, now - 1_800_000L, 30, 1800, "done", Source.entries.first())
        fun tx(seq: Int, st: TxStatus) = TestTx(testSessionId = "t1", seq = seq, sentMs = now, packetId = seq.toLong(), toNode = 5L, fromNode = 1L,
            lat = null, lon = null, accuracyM = null, fixAgeMs = null, wantAck = true, status = st, statusMs = null, routingError = null, source = Source.entries.first())
        val txs = listOf(tx(1, TxStatus.DELIVERED), tx(2, TxStatus.DELIVERED), tx(3, TxStatus.NO_ACK), tx(4, TxStatus.NOT_TRANSMITTED))
        val run = LinkCheck.fromTest(t, txs, DirectionReview.Direction.HOME_DESTINATION, LinkCheck.Group("Meshtastic", "LongFast", "window"))!!
        assertEquals(3, run.knownSends); assertEquals(2, run.received); assertEquals("test:t1", run.id)
        assertNull(LinkCheck.fromTest(t, listOf(tx(1, TxStatus.NOT_TRANSMITTED)), DirectionReview.Direction.HOME_DESTINATION, LinkCheck.Group("", "", "")))
    }

    // ---- coverage replay ----

    private val fixture = """
        date,series,x,y,sent,received
        2026-06-01,exercise,0,0,20,10
        2026-06-01,exercise,0,1,20,17
        2026-06-01,exercise,1,0,20,6
        2026-06-01,exercise,1,1,20,10
        2026-06-01,exercise,2,0,4,2
        2026-06-02,exercise,0,0,20,16
        2026-06-02,exercise,0,1,20,14
        2026-06-02,exercise,1,0,20,6
        2026-06-02,exercise,2,1,20,10
        2026-06-02,exercise,2,0,20,16
    """.trimIndent() + "\n"

    @Test fun replayFixtureGivesThreePairsTwoMissingOneThin() {
        val p = CoverageReplay.parse(fixture)
        assertIs<CoverageReplay.Parsed.Ok>(p)
        assertTrue(p.restoresExample)
        val s = CoverageReplay.compare(p.rows, "2026-06-01", "2026-06-02")
        assertEquals(PairedGrid.Summary(3, 2, 1, 1, 1, 1, 5.0), s)
        val cells = CoverageReplay.cells(p.rows, "2026-06-01", "2026-06-02")
        assertEquals(listOf(30.0, -15.0, 0.0).sorted(), cells.mapNotNull { it.changePP }.sorted())
        val agg = CoverageReplay.aggregateJson(s, 10)
        for (secret in listOf("2026", "exercise")) assertFalse(secret in agg, secret)
        assertTrue("\"mean_change_pp\":5.0" in agg)
        val again = CoverageReplay.parse(CoverageReplay.csv(CoverageReplay.EXAMPLE))
        assertTrue(again is CoverageReplay.Parsed.Ok && again.restoresExample, "an unmodified exported example restores the example")
    }

    @Test fun replayImporterRefusesBadShapes() {
        fun bad(t: String) = assertIs<CoverageReplay.Parsed.Bad>(CoverageReplay.parse(t), t)
        val mine = fixture.replace("exercise", "mine")
        assertIs<CoverageReplay.Parsed.Ok>(CoverageReplay.parse(mine))
        bad(mine.replace("date,series,x,y,sent,received", "series,date,x,y,sent,received"))
        bad(mine.replace("2026-06-01,mine,0,0,20,10", "2026-06-01,mine,0,0,20,21"))
        bad(mine.replace("2026-06-01,mine,0,0,20,10", "2026-06-01,mine,0,0,0,0"))
        bad(mine.replace("2026-06-01,mine,0,0,20,10", "\"2026-06-01\",mine,0,0,20,10"))
        bad(mine.replace("2026-06-01,mine,0,0,20,10", "2026-02-30,mine,0,0,20,10"))
        bad(mine.replace("2026-06-01,mine,0,1,20,17", "2026-06-01,mine,0,0,20,17"))
        bad(mine.replace("2026-06-02", "2026-06-01").replace("2026-06-01,mine,0,0,20,16\n", ""))
        bad(mine.replace("2026-06-01,mine,0,0,20,10", "2026-06-01,my series,0,0,20,10"))
        bad(mine.replace("2026-06-01,mine,0,0,20,10", "2026-06-01,mine,0,0,20,10,9"))
        bad(mine.replace("2026-06-01,mine,0,0,20,10", "2026-06-01,mine,70,0,20,10"))
        bad(fixture.replace("2026-06-01,exercise,0,0,20,10", "2026-06-01,exercise,0,0,20,11"))
        bad(mine.replace("2026-06-01,mine,0,0,20,10", "2026-06-01,other,0,0,20,10"))
        assertEquals(CoverageReplay.dayIndex("1970-01-02"), 1L)
        assertEquals(CoverageReplay.dayIndex("2000-03-01")!! - CoverageReplay.dayIndex("2000-02-28")!!, 2L)
    }

    // ---- guide ----

    @Test fun oneNextStepFromWhatIsMissing() {
        val p = Projects.newProject("p", "T", now)
        assertEquals(ProjectGuide.Target.RADIOS, ProjectGuide.next(p, ProjectGuide.Facts(false, 0)).target)
        assertEquals(ProjectGuide.Target.LINK_CHECK, ProjectGuide.next(p, ProjectGuide.Facts(true, 0)).target)
        val (route, runs) = LinkCheck.example(now)
        val r = LinkCheck.review("p", route, LinkCheck.groups(runs).single(), runs)
        assertEquals(ProjectGuide.Target.LINK_TEST, ProjectGuide.next(p.copy(route = route), ProjectGuide.Facts(true, 3, linkReport = r, hasRoute = true)).target)
        assertEquals(ProjectGuide.Target.PASSPORT, ProjectGuide.next(p, ProjectGuide.Facts(true, 3, installsNeedingLook = listOf("Hilltop"))).target)
        assertEquals(listOf("hills", "reach"), ProjectGuide.lessons(listOf("hills", "reach", "nope")).take(2).map { it.id })
        assertEquals(10, ProjectGuide.lessons(emptyList()).size)
    }
}
