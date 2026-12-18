package meshsurvey.ui.network

import meshsurvey.core.topology.Topology.GuessRule as Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Repeater web screen's behaviour on the supplied 150-node sample, step by step as a person would use it. */
class NetworkStateTest {
    private val net = NetworkDemo.network
    private val pine = NetworkDemo.PINE_RIDGE
    private fun start() = NetUi(settings = Settings(selected = pine))
    private fun NetUi.vis() = net.visible(settings)
    private fun id(name: String) = net.nodes.single { it.name == name }.id

    @Test fun opensOnTheFullMeshWithPineRidge() {
        val ui = start()
        assertEquals("150 nodes  /  495 links", NetText.counts(ui.vis()))
        assertEquals("FULL MESH  ·  24 H", NetText.sub(ui.vis(), ui.settings))
        val st = ui.vis().stats.getValue(pine)
        assertEquals(36, st.peers); assertEquals(22, st.incoming); assertEquals(14, st.outgoing)
        assertEquals(86, net.byId.getValue(pine).battery); assertEquals("6s", NetText.age(st.age))
        assertTrue(ui.flow); assertFalse(ui.orbit); assertEquals("Pause flow", ui.spinLabel)
    }

    @Test fun theLiveViewOpensInGalaxyOrbitingUnlessMotionIsReduced() {
        val ui = NetUi.opening(reducedMotion = false)
        assertEquals(View.GALAXY, ui.settings.view); assertEquals(Hue.COMMUNITY, ui.settings.hue)
        assertTrue(ui.orbit); assertTrue(ui.flow); assertEquals("Pause orbit", ui.spinLabel)
        val calm = NetUi.opening(reducedMotion = true)
        assertEquals(View.GALAXY, calm.settings.view); assertFalse(calm.orbit); assertFalse(calm.flow)
        assertEquals(View.WEB, Settings().view)                     // the kit's default stays Web for its own checks
    }

    @Test fun galaxyOpensFilledAndShowOnlyObservedPathsHidesTheGuesses() {
        val ui = NetUi.opening(reducedMotion = false)
        assertTrue(ui.settings.fill)                                // filled from hop counts by default
        assertTrue(NetUi.opening(reducedMotion = true).settings.fill)
        val observed = ui.fill(false)                                // ticking "Show only observed paths"
        assertFalse(observed.settings.fill); assertEquals(View.GALAXY, observed.settings.view)
        assertEquals("Showing only observed paths.", observed.notice)
        assertTrue(observed.fill(true).settings.fill)                // unticking brings the guesses back
        assertTrue(ui.reset(null).settings.fill)                     // a reset keeps the choice
        assertFalse(Settings().fill)                                 // the kit's own default stays measured only
    }

    @Test fun singleHopsAndConnectByChangeOnlyTheGuesses() {
        val ui = NetUi.opening(reducedMotion = false)
        assertEquals(7, ui.settings.guessHops)                       // filled: every hop count
        val observed = ui.fill(false)
        assertEquals(0, observed.settings.guessHops)                 // observed paths only: no guesses
        val singles = observed.singles(true)                         // "Add single hops"
        assertEquals(1, singles.settings.guessHops)
        assertEquals("Added single hops. Dashed grey links to a direct neighbour are guesses.", singles.notice)
        assertEquals(0, singles.singles(false).settings.guessHops)
        assertEquals(7, singles.fill(true).settings.guessHops)       // unticking Show only observed paths fills everything again
        assertEquals("Showing observed paths and single hops.", singles.fill(true).fill(false).notice)
        assertEquals(Rule.BEST, ui.settings.connect)
        val byDistance = singles.connect(Rule.DISTANCE)
        assertEquals(Rule.DISTANCE, byDistance.settings.connect); assertEquals("Guesses now connect by distance.", byDistance.notice)
        val random = byDistance.connect(Rule.RANDOM)
        assertEquals(1, random.shuffle().settings.seed); assertEquals("Shuffled the random guesses.", random.shuffle().notice)
        val kept = random.shuffle().reset(null).settings                // a reset keeps every guess choice
        assertTrue(kept.singles); assertEquals(Rule.RANDOM, kept.connect); assertEquals(1, kept.seed); assertFalse(kept.fill)
        val guess = Link(PairId("a", "b"), true, false, null, null, 0, 0, guessed = true)
        assertTrue(NetText.linkDesc(guess, "My radio", Rule.DISTANCE).contains("one hop closer was picked by distance to draw it through"))
        assertTrue(NetText.linkDesc(guess, "My radio").contains("one hop closer was picked to draw it through"))
    }

    @Test fun isolateShowsOnlyPeersAndComesBack() {
        val ui = start().isolate()
        assertEquals("37 nodes  /  36 links", NetText.counts(ui.vis()))
        assertEquals("FOCUS", NetText.sub(ui.vis(), ui.settings).substringBefore("  "))
        assertEquals("150 nodes  /  495 links", NetText.counts(ui.isolate().vis()))
    }

    @Test fun northForkToPineRidgeShowsItsMeasuredEvidence() {
        val edge = PairId(id("North Fork"), pine)
        val ui = start().tap(null, edge, net)
        assertEquals(pine, ui.settings.selected)                   // the selection stays when it is an end
        val e = net.links.single { it.id == edge }
        assertEquals(214, e.packets); assertEquals("+6.5", NetText.snr(e.snr)); assertEquals(-94, e.rssi)
        assertEquals("Both", NetText.evidence(e))                     // dual evidence
        assertEquals("Signal measured at Pine Ridge. Also reported in a traceroute.", NetText.linkDesc(e, "Pine Ridge"))
        val back = ui.isolate()                                     // Back to node
        assertNull(back.settings.picked); assertEquals(pine, back.settings.selected)
        // a link not touching the selection selects its receiver
        val far = net.links.first { !it.touches(pine) }
        assertEquals(far.id.to, start().tap(null, far.id, net).settings.selected)
        // empty space clears the link only
        assertNull(ui.tap(null, null, net).settings.picked)
    }

    @Test fun traceOnlyLinksSayTheyAreNotMeasured() {
        val tr = net.links.first { it.trace && !it.neighbor }
        assertEquals("Reported route segment. No signal measurement for this hop.", NetText.linkDesc(tr, "x"))
        assertEquals("—", NetText.snr(tr.snr))
    }

    @Test fun galaxyOrbitsWithCommunityColoursUnlessMotionIsReduced() {
        val g = start().view(View.GALAXY, net, pine, reducedMotion = false)
        assertTrue(g.orbit); assertEquals(Hue.COMMUNITY, g.settings.hue); assertEquals("Pause orbit", g.spinLabel)
        assertFalse(start().view(View.GALAXY, net, pine, reducedMotion = true).orbit)
        val paused = g.spin(); assertFalse(paused.orbit); assertFalse(paused.flow); assertEquals("Orbit", paused.spinLabel)
        val again = paused.spin(); assertTrue(again.orbit && again.flow)
        val dragged = g.drag(30f, 0f, shift = false)               // rotating by hand stops both
        assertFalse(dragged.orbit || dragged.flow); assertTrue(dragged.camera.yaw > g.camera.yaw)
        val panned = g.drag(30f, 0f, shift = true)                  // Shift pans
        assertTrue(panned.orbit); assertEquals(30f, panned.camera.dx)
        // a colour the user picked survives the mode change
        assertEquals(Hue.BATTERY, start().color(Hue.BATTERY).view(View.GALAXY, net, pine, false).settings.hue)
        assertEquals("Show flow", start().spin().spinLabel)
    }

    @Test fun terrainCountsUnplacedNodesAndMovesASelectionWithoutAFix() {
        val t = start().view(View.TERRAIN, net, pine, false)
        assertEquals("115 nodes  /  329 links", NetText.counts(t.vis()))
        assertEquals("35 NO FIX  ·  24 H", NetText.sub(t.vis(), t.settings))
        val west = id("West Knoll")
        val chosen = start().choose(west, net).view(View.TERRAIN, net, pine, false)
        assertEquals(pine, chosen.settings.selected)
        assertEquals("West Knoll has no fix. Switched selection to Pine Ridge.", chosen.notice)
        // searching an unplaced node from Terrain opens Web and says why
        val found = t.choose(west, net, center = true, width = 974f, height = 664f)
        assertEquals(View.WEB, found.settings.view); assertEquals(west, found.settings.selected)
        assertEquals("No shared position. Showing Web.", found.notice)
    }

    @Test fun searchFindsByNameOrIdAndCentresTheNode() {
        val all = net.nodes.map { Findable(it.id, it.name, NetText.demoId(it.id), true, it.map != null) }
        val r = NetText.search("redwooD", all)
        assertEquals(listOf("Redwood"), r.map { it.name })
        assertEquals("MS-004", r.single().shortId)
        assertEquals(listOf("Redwood"), NetText.search("ms-004", all).map { it.name })
        assertTrue(NetText.search("zzz", all).isEmpty())
        assertEquals(6, NetText.search("a", all).size)
        val ui = start().copy(query = "redwood").choose(r.single().id, net, center = true, width = 974f, height = 664f)
        assertEquals("", ui.query); assertEquals("3", ui.settings.selected)
        val p = net.visible(ui.settings).project(ui.settings, ui.camera, 974f, 664f, false).points.single { it.n.id == "3" }
        assertEquals(487f, p.x, .01f); assertEquals(332f, p.y, .01f)
    }

    @Test fun filtersAndWindowsMatchTheReferenceAndResetRestoresThem() {
        fun links(f: Evidence, s: Long = 86400) = start().filter(f).window(s).vis().links.size
        assertEquals(354, links(Evidence.NEIGHBORS)); assertEquals(271, links(Evidence.TRACES)); assertEquals(130, links(Evidence.BOTH))
        assertEquals(403, links(Evidence.ALL, 3600)); assertEquals(83, links(Evidence.ALL, 900)); assertEquals(34, links(Evidence.ALL, 300))
        val changed = start().filter(Evidence.TRACES).window(900).color(Hue.BATTERY).size(Area.UNIFORM).ink(Ink.AGE).isolate()
        val reset = changed.reset(pine)
        assertEquals(495, reset.vis().links.size); assertEquals(Settings(selected = pine), reset.settings)
    }

    @Test fun escapeAndZoomBehave() {
        val ui = start().isolate().tap(null, net.links.first().id, net).copy(query = "x", sheet = Sheet.SETTINGS).escape()
        assertFalse(ui.settings.focus); assertNull(ui.settings.picked); assertEquals("", ui.query); assertNull(ui.sheet)
        assertEquals(1.28f, start().zoomIn().camera.zoom, 1e-6f)
        assertEquals(.78f, start().zoomOut().camera.zoom, 1e-6f)
        assertEquals(1f, start().view(View.TERRAIN, net, pine, false).zoomOut().camera.zoom)   // Terrain never zooms out past the ground
        assertEquals(Camera(), start().zoomIn().drag(5f, 5f, false).fit().camera)
    }

    @Test fun aLiveRefreshKeepsTheSelectionWhenItSurvives() {
        val ui = start().choose("3", net)
        assertEquals("3", ui.reconcile(net, pine).settings.selected)
        val smaller = Network(net.nodes.filter { it.id != "3" }, net.links.filter { !it.touches("3") })
        assertEquals(pine, ui.reconcile(smaller, pine).settings.selected)
    }
}
