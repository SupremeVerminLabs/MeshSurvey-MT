package meshsurvey.ui.network

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.getOrNull
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Drives the real Network view (the same NetworkView the app shows) with mouse, keyboard and text input, checks what it shows
 * against the kit's acceptance numbers, and keeps the six reference-size captures plus frame-by-frame recordings
 * (build/network-captures). These are offscreen Compose desktop renders on the build machine, not a phone or a Windows PC.
 */
@OptIn(ExperimentalTestApi::class)
class NetworkUiTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private val log = StringBuilder()
    private fun note(s: String) { log.appendLine(s); println("NETWORK-UI $s") }

    private fun shot(v: View) = NetUi(settings = Settings(view = v, selected = NetworkDemo.PINE_RIDGE), camera = Camera(yaw = .48f, pitch = .12f), flow = true)

    private fun png(img: ImageBitmap, name: String) = ImageIO.write(img.toAwtImage(), "png", File(out, name))

    /** Waits for work on other threads (the terrain relief raster) to land in the composition. */
    private fun ComposeUiTest.settle(ms: Long = 1500) { var t = 0L; while (t < ms) { Thread.sleep(100); t += 100; waitForIdle() } }

    @Test fun sixReferenceCaptures() {
        for (phone in listOf(true, false)) for (v in View.entries) {
            val (w, h) = if (phone) 412 to 892 else 1280 to 800
            runDesktopComposeUiTest(w, h) {
                mainClock.autoAdvance = false
                setContent { NetworkView(NetData.demo(), shot(v), {}, phone, clock = 4f) }
                settle(if (v == View.TERRAIN) 3000 else 800)
                val img = onRoot().captureToImage()
                assertEquals(w, img.width); assertEquals(h, img.height)
                val name = "${v.name.lowercase()}-${if (phone) "phone" else "windows"}.png"
                png(img, name)
                note("capture $name ${img.width}x${img.height}")
            }
        }
    }

    private class Recorder(val name: String, val scale: Float = 1f) {
        /** Kept as PNG bytes, so a long recording fits in the test's memory. */
        val frames = ArrayList<ByteArray>()
        fun add(img: ImageBitmap) {
            val a = img.toAwtImage()
            val w = (a.width * scale).toInt(); val h = (a.height * scale).toInt()
            val b = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            b.createGraphics().apply {
                setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                drawImage(a, 0, 0, w, h, null); dispose()
            }
            frames += java.io.ByteArrayOutputStream().also { ImageIO.write(b, "png", it) }.toByteArray()
        }
        /** Animated GIF, [delayCs] hundredths of a second per frame, looping. */
        fun write(dir: File, delayCs: Int = 12) {
            val writer = ImageIO.getImageWritersByFormatName("gif").next()
            File(dir, name).outputStream().use { os ->
                ImageIO.createImageOutputStream(os).use { ios ->
                    writer.output = ios
                    writer.prepareWriteSequence(null)
                    for ((i, bytes) in frames.withIndex()) {
                        val f = ImageIO.read(bytes.inputStream())
                        val param = writer.defaultWriteParam
                        val meta = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(f), param)
                        val root = meta.getAsTree(meta.nativeMetadataFormatName) as IIOMetadataNode
                        fun child(n: String) = (0 until root.length).map { root.item(it) as IIOMetadataNode }.firstOrNull { it.nodeName == n }
                            ?: IIOMetadataNode(n).also { root.appendChild(it) }
                        child("GraphicControlExtension").apply {
                            setAttribute("disposalMethod", "none"); setAttribute("userInputFlag", "FALSE")
                            setAttribute("transparentColorFlag", "FALSE"); setAttribute("transparentColorIndex", "0")
                            setAttribute("delayTime", (if (i == frames.lastIndex) delayCs * 8 else delayCs).toString())
                        }
                        if (i == 0) child("ApplicationExtensions").appendChild(IIOMetadataNode("ApplicationExtension").apply {
                            setAttribute("applicationID", "NETSCAPE"); setAttribute("authenticationCode", "2.0")
                            userObject = byteArrayOf(1, 0, 0)
                        })
                        meta.setFromTree(meta.nativeMetadataFormatName, root)
                        writer.writeToSequence(IIOImage(f, null, meta), param)
                    }
                    writer.endWriteSequence()
                }
            }
        }
    }

    private fun ComposeUiTest.has(text: String, substring: Boolean = false): Boolean {
        val found = onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        if (!found) println("NETWORK-UI missing '$text'; on screen: " + texts().joinToString(" | "))
        return found
    }

    private fun ComposeUiTest.texts(): List<String> {
        val out = ArrayList<String>()
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.forEach { out += it.text }
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.EditableText)?.let { out += "[" + it.text + "]" }
            n.children.forEach(::walk)
        }
        onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out
    }

    @Test fun desktopInteractionRecording() = runDesktopComposeUiTest(1280, 800) {
        val data = NetData.demo()
        val net = data.network
        var ui by mutableStateOf(NetUi(settings = Settings(selected = NetworkDemo.PINE_RIDGE), flow = true))
        val saved = ArrayList<File>()
        var cancelNext = false
        mainClock.autoAdvance = false
        setContent {
            NetworkView(data, ui, { ui = it }, phone = false, savedAt = { "2026-12-17 09:00" },
                savePng = { bytes, name, done ->
                    if (cancelNext) done(null) else File(out, "saved-$name").let { f -> f.writeBytes(bytes); saved += f; done(f.path) }
                })
        }
        val rec = Recorder("interaction-windows.gif", .75f)
        fun frames(n: Int = 2) = repeat(n) { mainClock.advanceTimeBy(80); waitForIdle(); rec.add(onAllNodes(isRoot())[0].captureToImage()) }
        fun visible() = net.visible(ui.settings)
        frames(4)

        // 07: Pine Ridge's numbers.
        val pine = visible().stats.getValue(NetworkDemo.PINE_RIDGE)
        assertEquals(Stats(36, 22, 14, 1927, 6), pine)
        assertTrue(has("PINE RIDGE"), "Pine Ridge title")
        for (v in listOf("36", "22", "14", "86")) assertTrue(has(v), "Pine Ridge stat $v shown")
        assertTrue(has("6s ago", substring = true), "age 6s")
        note("07 Pine Ridge: peers 36, in 22, out 14, battery ${net.byId.getValue(NetworkDemo.PINE_RIDGE).battery}%, age 6s shown")

        // 06: find Redwood by typing, choose the result, go through every view, then filter.
        onNodeWithTag("netFind").performTextInput("redwooD"); frames(3)
        val red = net.find("redwooD").single()
        onNodeWithTag("netResult" + NetText.search("redwooD", data.all).indexOfFirst { it.id == red.id }).performClick(); frames(3)
        assertEquals(red.id, ui.settings.selected); assertEquals("", ui.query)
        for (mode in listOf("Galaxy", "Terrain", "Web")) {
            onNodeWithTag("netMode$mode").performClick(); frames(4)
            assertEquals(View.valueOf(mode.uppercase()), ui.settings.view, "after clicking $mode (notice ${ui.notice})")
            val s = ui.settings.selected
            note("06 $mode: selected ${s?.let { net.byId[it]?.name }}")
        }
        assertEquals(red.id, ui.settings.selected, "Redwood kept through the views")
        // A missing-fix node searched from Terrain switches to Web with an explanation.
        onNodeWithTag("netModeTerrain").performClick(); frames(2)
        val unplaced = net.nodes.first { it.map == null }
        onNodeWithTag("netFind").performTextInput(unplaced.name); frames(2)
        onNodeWithTag("netResult" + NetText.search(unplaced.name, data.all).indexOfFirst { it.id == unplaced.id }).performClick(); frames(3)
        assertEquals(View.WEB, ui.settings.view); assertEquals(unplaced.id, ui.settings.selected)
        assertNotNull(ui.notice, "explanation shown"); note("06 unplaced ${unplaced.name} from Terrain: switched to Web, notice \"${ui.notice}\"")
        // Same label, different radios stay apart.
        val dup = Network(net.nodes + net.nodes[1].copy(id = "dup-1"), net.links)
        assertEquals(2, dup.find(net.nodes[1].name).count { it.name == net.nodes[1].name }, "duplicate label kept as two radios")

        // 11: link filters and windows through the real dropdowns.
        onNodeWithTag("netModeWeb").performClick(); frames(1)
        fun pick(label: String, option: String) {
            onNodeWithContentDescription(label).performClick(); frames(4)
            // The menu entry, not the field: when the option is the current value the field shows the same text; the menu is the later root.
            onAllNodes(hasText(option) and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performClick(); frames(4)
        }
        val expect = listOf(Triple("Show links", "Neighbors", 354), Triple("Show links", "Traceroutes", 271), Triple("Show links", "Both sources", 130),
            Triple("Show links", "All evidence", 495), Triple("Heard within", "1 hour", 403), Triple("Heard within", "15 minutes", 83),
            Triple("Heard within", "5 minutes", 34))
        for ((label, option, links) in expect) {
            pick(label, option)
            assertEquals(links, visible().links.size, "$option links")
            assertTrue(has("$links links", substring = true), "count shown for $option")
            note("11 $option: ${visible().links.size} links shown")
        }
        onNodeWithText("Reset").performClick(); frames(2)
        assertEquals(495, visible().links.size); note("11 Reset: 495 links")

        // 07: isolate Pine Ridge, restore, then another radio.
        ui = ui.choose(NetworkDemo.PINE_RIDGE, net); frames(2)
        onNodeWithText("ISOLATE PEERS").performClick(); frames(3)
        assertEquals(37 to 36, visible().nodes.size to visible().links.size); assertTrue(has("37 nodes  /  36 links"))
        note("07 isolate Pine Ridge: 37 nodes, 36 links")
        onNodeWithText("SHOW FULL MESH").performClick(); frames(2)
        assertEquals(150 to 495, visible().nodes.size to visible().links.size)
        ui = ui.choose(red.id, net); frames(1)
        val redPeers = visible().stats.getValue(red.id).peers
        onNodeWithText("ISOLATE PEERS").performClick(); frames(2)
        assertEquals(redPeers + 1, visible().nodes.size); note("07 isolate ${red.name}: ${visible().nodes.size} nodes, ${visible().links.size} links")
        onNodeWithText("SHOW FULL MESH").performClick(); frames(1)

        // 08: North Fork → Pine Ridge from the list, then the same curve on the canvas.
        ui = ui.choose(NetworkDemo.PINE_RIDGE, net); frames(2)
        val north = net.nodes.first { it.name == "North Fork" }
        val nf = net.links.first { it.id == PairId(north.id, NetworkDemo.PINE_RIDGE) }
        val rows = visible().incident.filter { e -> net.byId[if (e.id.from == NetworkDemo.PINE_RIDGE) e.id.to else e.id.from]?.name == "North Fork" }
        onAllNodes(hasText("North Fork") and hasClickAction())[rows.indexOf(nf)].performClick(); frames(3)
        assertEquals(nf.id, ui.settings.picked)
        assertTrue(has("214") && has("+6.5") && has("−94"), "link numbers shown"); assertTrue(nf.both)
        note("08 list: North Fork → Pine Ridge both=${nf.both}, ${nf.packets} packets, ${nf.snr} dB, ${nf.rssi} dBm")
        onNodeWithText("BACK TO NODE").performClick(); frames(1)
        val graph = onNodeWithTag("netGraph").fetchSemanticsNode().size
        fun frame() = net.visible(ui.settings).project(ui.settings, ui.camera, graph.width.toFloat(), graph.height.toFloat(), false)
        // A visible stretch of the curve: not under a node and not closer to another curve, as a person would click it.
        val fr = frame(); val arc = fr.arcs.first { it.e.id == nf.id }
        val mid = (10..90).map { arc.at(it / 100f) }.first { q -> fr.hitNode(q.x, q.y, 4f) == null && fr.hitLink(q.x, q.y, 4f)?.id == nf.id }
        onNodeWithTag("netGraph").performMouseInput { click(Offset(mid.x, mid.y)) }; frames(3)
        assertEquals(nf.id, ui.settings.picked, "curve click picks the same link"); note("08 canvas: clicked the curve at ${mid.x},${mid.y}")
        val trace = net.links.first { it.trace && !it.neighbor }
        ui = ui.tap(null, trace.id, net); frames(2)
        assertTrue(trace.snr == null && trace.rssi == null && trace.packets == null)
        assertTrue(onAllNodesWithText("—").fetchSemanticsNodes().size >= 3, "trace-only link shows dashes")
        assertTrue(has("No signal measurement", substring = true)); note("08 trace-only link: SNR, RSSI and packets shown as —")
        ui = ui.copy(settings = ui.settings.copy(picked = null)); frames(1)

        // 03: zoom at the cursor and pan move the graph and its hit targets together; Fit restores.
        val center = Offset(graph.width / 2f, graph.height / 2f)
        onNodeWithTag("netGraph").performMouseInput { moveTo(center); scroll(-4f) }; frames(2)
        val zoomed = ui.camera.zoom
        assertTrue(zoomed > 1f, "wheel zoomed"); note("03 wheel: zoom ${"%.2f".format(zoomed)}")
        onNodeWithTag("netGraph").performMouseInput { moveTo(center); press(); moveBy(Offset(60f, 30f)); moveBy(Offset(60f, 30f)); release() }; frames(2)
        assertNotEquals(0f, ui.camera.dx); note("03 drag: dx ${"%.1f".format(ui.camera.dx)} dy ${"%.1f".format(ui.camera.dy)}")
        val target = frame().points.filter { it.x in 40f..(graph.width - 340f) && it.y in 120f..(graph.height - 120f) }
            .first { it.n.id != ui.settings.selected }
        onNodeWithTag("netGraph").performMouseInput { click(Offset(target.x, target.y)) }; frames(2)
        assertEquals(target.n.id, ui.settings.selected, "hit target moved with the zoomed, panned graph")
        note("03 click after zoom and pan selects ${target.n.name}")
        onNodeWithContentDescription("Fit").performClick(); frames(2)
        assertEquals(1f, ui.camera.zoom); assertEquals(0f, ui.camera.dx)

        // 04: Galaxy depth rotation by drag in both axes, orbit, pause, resume, community colour, a manual colour kept across views.
        onNodeWithTag("netModeGalaxy").performClick(); frames(2)
        assertEquals(Hue.COMMUNITY, ui.settings.hue)
        val before = ui.camera
        onNodeWithTag("netGraph").performMouseInput { moveTo(center); press(); moveBy(Offset(80f, 0f)); moveBy(Offset(0f, 50f)); release() }; frames(2)
        assertNotEquals(before.yaw, ui.camera.yaw); assertNotEquals(before.pitch, ui.camera.pitch)
        note("04 drag: yaw ${"%.2f".format(before.yaw)}→${"%.2f".format(ui.camera.yaw)}, pitch ${"%.2f".format(before.pitch)}→${"%.2f".format(ui.camera.pitch)}")
        onNodeWithText(ui.spinLabel).performClick(); frames(1)
        val y0 = ui.camera.yaw; frames(12)
        assertTrue(ui.orbit && ui.camera.yaw > y0, "orbit turns"); note("04 orbit: yaw +${"%.3f".format(ui.camera.yaw - y0)} in ~1 s")
        onNodeWithText("Pause orbit").performClick(); frames(1)
        val y1 = ui.camera.yaw; frames(6); assertEquals(y1, ui.camera.yaw, "paused")
        onNodeWithText("Orbit").performClick(); frames(4); assertTrue(ui.orbit)
        pick("Node color", "Battery")
        onNodeWithTag("netModeWeb").performClick(); frames(2)
        assertEquals(Hue.BATTERY, ui.settings.hue, "manual colour kept across views"); note("04 manual Battery colour kept in Web")

        // 09/10: every node colour, size and link colour, with the legend following.
        for ((h, name) in NetText.hues) { pick("Node color", name); assertEquals(h, ui.settings.hue); assertTrue(has(NetText.nodeKey(h).first().first)) }
        for ((a, name) in NetText.areas) { pick("Node size", name); assertEquals(a, ui.settings.size) }
        for ((k, name) in NetText.inks) { pick("Link color", name); assertEquals(k, ui.settings.ink); assertTrue(has(NetText.linkKey(k).first().first)) }
        note("09/10 colours, sizes and link colours changed through the dropdowns; legend keys followed")
        pick("Link color", "Evidence"); pick("Node color", "Role")
        onNodeWithText("Pause flow").performClick(); frames(1); assertTrue(!ui.flow)
        onNodeWithText("Show flow").performClick(); frames(1); assertTrue(ui.flow)

        // 12: change a filter, save, open the saved PNG; then a cancelled save.
        pick("Show links", "Neighbors")
        onNodeWithContentDescription("Save picture").performClick(); frames(3)
        val file = saved.single()
        val pic = assertNotNull(ImageIO.read(file), "saved PNG opens")
        assertTrue(pic.width >= 974 && pic.height > 664, "picture size ${pic.width}x${pic.height}")
        assertTrue(has("Saved MeshSurvey-Web.png"))
        note("12 saved ${file.name}: ${pic.width}x${pic.height}, opened with ImageIO")
        mainClock.advanceTimeBy(3000); frames(1)
        cancelNext = true
        onNodeWithContentDescription("Save picture").performClick(); frames(3)
        assertTrue(has("Not saved.")); assertEquals(1, saved.size); note("12 cancelled save: \"Not saved.\", no file")

        // Escape clears search and selection focus.
        onNodeWithTag("netFind").performTextInput("pine"); frames(1)
        onNodeWithTag("netFind").performKeyInput { pressKey(Key.Escape) }; frames(2)
        assertEquals("", ui.query); note("Escape cleared the search")

        rec.write(out); note("recording ${rec.name}: ${rec.frames.size} frames")
        File(out, "network-ui-windows.txt").writeText(log.toString())
    }

    @Test fun phoneInteractionRecording() = runDesktopComposeUiTest(412, 892) {
        val data = NetData.demo()
        val net = data.network
        var ui by mutableStateOf(NetUi(settings = Settings(selected = NetworkDemo.PINE_RIDGE), flow = true))
        mainClock.autoAdvance = false
        setContent { NetworkView(data, ui, { ui = it }, phone = true) }
        val rec = Recorder("interaction-phone.gif")
        fun frames(n: Int = 2) = repeat(n) { mainClock.advanceTimeBy(80); waitForIdle(); rec.add(onAllNodes(isRoot())[0].captureToImage()) }
        frames(3)
        for (mode in listOf("Galaxy", "Terrain", "Web")) { onNodeWithTag("netMode$mode").performClick(); frames(4) }
        onNodeWithContentDescription("Display settings").performClick(); frames(3)
        assertEquals(Sheet.SETTINGS, ui.sheet, "settings sheet open"); assertTrue(has("NETWORK DETAILS"), "settings sheet title")
        onNodeWithContentDescription("Close details").performClick(); frames(2)
        assertEquals(null, ui.sheet)
        val graph = onNodeWithTag("netGraph").fetchSemanticsNode().size
        val f = net.visible(ui.settings).project(ui.settings, ui.camera, graph.width.toFloat(), graph.height.toFloat(), true)
        val p = f.points.first { it.n.id != ui.settings.selected && it.x in 40f..(graph.width - 40f) && it.y in 80f..(graph.height - 80f) }
        onNodeWithTag("netGraph").performMouseInput { click(Offset(p.x, p.y)) }; frames(3)
        assertEquals(p.n.id, ui.settings.selected); note("phone tap selects ${p.n.name}")
        assertTrue(has(p.n.name.uppercase()), "mobile bar names the tapped radio")
        onNodeWithTag("netMobileDetails").performClick(); frames(3)
        assertEquals(Sheet.DETAILS, ui.sheet); frames(2)
        rec.write(out); note("recording ${rec.name}: ${rec.frames.size} frames")
        File(out, "network-ui-phone.txt").writeText(log.toString())
    }

    /** 15: 30 seconds of Galaxy at 60 frames a second on this machine's CPU, offscreen (not a device frame clock). */
    @Test fun galaxyFrameTimes() {
        var ui by mutableStateOf(NetUi(settings = Settings(view = View.GALAXY, selected = NetworkDemo.PINE_RIDGE), orbit = true, flow = true))
        val data = NetData.demo()
        val scene = ImageComposeScene(1280, 800, Density(1f)) { NetworkView(data, ui, { ui = it }, phone = false) }
        val times = ArrayList<Double>()
        val frame = 1_000_000_000L / 60
        try {
            repeat(30) { scene.render(it * frame) }   // warm up
            for (i in 0 until 1800) {
                val t0 = System.nanoTime(); scene.render((30 + i) * frame); times += (System.nanoTime() - t0) / 1e6
            }
        } finally { scene.close() }
        times.sort()
        val mean = times.average(); val p95 = times[(times.size * .95).toInt()]; val max = times.last()
        val over = times.count { it > 1000.0 / 60 }
        note("15 galaxy 150 nodes, 1800 frames offscreen: mean ${"%.1f".format(mean)} ms, p95 ${"%.1f".format(p95)} ms, max ${"%.1f".format(max)} ms, $over over 16.7 ms; " +
            "cpus ${Runtime.getRuntime().availableProcessors()}, ${System.getProperty("os.name")} ${System.getProperty("os.arch")}")
        assertTrue(ui.camera.yaw > .25f + 5f, "orbit advanced through the frames")
        File(out, "network-frametimes.txt").writeText(log.toString())
    }

    /** 14: the narrow layout with 130 % text: every control still on screen and inside the window. */
    @Test fun narrowLayoutWithLargerText() = runDesktopComposeUiTest(360, 780) {
        val data = NetData.demo()
        var ui by mutableStateOf(NetUi(settings = Settings(selected = NetworkDemo.PINE_RIDGE), flow = false))
        mainClock.autoAdvance = false
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides Density(1f, 1.3f)) {
                NetworkView(data, ui, { ui = it }, phone = true)
            }
        }
        repeat(3) { mainClock.advanceTimeBy(80); waitForIdle() }
        val tags = listOf("netModeWeb", "netModeGalaxy", "netModeTerrain", "netFind", "netGraph", "netMobileDetails")
        for (t in tags) {
            val b = onNodeWithTag(t).fetchSemanticsNode().boundsInRoot
            assertTrue(b.width > 0 && b.left >= 0f && b.right <= 360.5f && b.bottom <= 780.5f, "$t inside the window: $b")
        }
        for (d in listOf("Save picture", "Zoom in", "Zoom out", "Fit", "Display settings")) {
            val b = onNodeWithContentDescription(d).fetchSemanticsNode().boundsInRoot
            assertTrue(b.width >= 32f && b.right <= 360.5f && b.bottom <= 780.5f, "$d inside the window and big enough: $b")
        }
        val counts = onNode(hasText("150 nodes", substring = true)).fetchSemanticsNode().boundsInRoot
        val find = onNodeWithTag("netFind").fetchSemanticsNode().boundsInRoot
        assertTrue(!counts.overlaps(find), "the counts stay clear of the search box: $counts, $find")
        png(onRoot().captureToImage(), "narrow-large-text-phone.png")
        onNodeWithContentDescription("Display settings").performClick(); repeat(3) { mainClock.advanceTimeBy(80); waitForIdle() }
        for (label in listOf("Node color", "Node size", "Link color", "Show links", "Heard within"))
            assertTrue(onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot.right <= 360.5f, "$label inside the sheet")
        png(onRoot().captureToImage(), "narrow-large-text-sheet.png")
        note("14 narrow 360x780 at 130 % text: modes, search, graph, buttons and the settings sheet stay inside the window")
    }

    /** 16: a second topology with other IDs and counts, through the real bridge and view: nothing is hardcoded to the demo. */
    @Test fun secondTopologyHasItsOwnAnswers() {
        val rnd = kotlin.random.Random(7)
        val ids = (0 until 41).map { "mt:!" + (0x2a000000 + it * 977).toString(16).padStart(8, '0') }
        val nodes = ids.mapIndexed { i, id -> meshsurvey.core.topology.Topology.Node(id, "Site ${'A' + i % 26}${i / 26}", null, null, i == 0) }
        val links = buildList {
            for (i in 1 until ids.size) add(meshsurvey.core.topology.Topology.Link(ids[rnd.nextInt(i)], ids[i], meshsurvey.core.topology.Topology.Kind.OBSERVED,
                1 + rnd.nextInt(40), 0, 1_000_000L - rnd.nextLong(0, 600_000), -3.0 + rnd.nextInt(12), setOf("receptions")))
            repeat(23) { val a = rnd.nextInt(ids.size); val b = (a + 1 + rnd.nextInt(ids.size - 1)) % ids.size
                add(meshsurvey.core.topology.Topology.Link(ids[a], ids[b], meshsurvey.core.topology.Topology.Kind.REPORTED, 2, 0, 900_000L, null, setOf("traceroute"))) }
        }
        val g = meshsurvey.core.topology.Topology.Graph(nodes, links, 0, 0)
        val bridged = g.asNetwork(1_000_000L, { true }, { null }, selected = ids[0])
        val net = bridged.network
        assertTrue(net.nodes.size != 150 && net.links.size != 495)
        val data = NetData(net, ids[0], net.nodes.map { Findable(it.id, it.name, it.id.removePrefix("mt:"), true, false) }, demo = false, receiverName = "Site A0")
        runDesktopComposeUiTest(1280, 800) {
            var ui by mutableStateOf(NetUi(flow = false).choose(ids[0], net))
            mainClock.autoAdvance = false
            setContent { NetworkView(data, ui, { ui = it }, phone = false) }
            fun settle() = repeat(3) { mainClock.advanceTimeBy(80); waitForIdle() }
            settle()
            val v = net.visible(ui.settings)
            assertTrue(has("${v.nodes.size} nodes  /  ${v.links.size} links"))
            val peers = v.stats.getValue(ids[0]).peers
            onNodeWithText("ISOLATE PEERS").performClick(); settle()
            assertEquals(peers + 1, net.visible(ui.settings).nodes.size)
            assertTrue(has("LIVE"), "real data is labelled live, not simulated")
            png(onRoot().captureToImage(), "second-topology-windows.png")
            note("16 second topology: ${net.nodes.size} nodes, ${net.links.size} links; Site A0 has $peers peers, isolate shows ${peers + 1}")
        }
    }

    /** 05: terrain counts on the demo, and the labelled flat-grid fallback when no relief is cached. */
    @Test fun terrainCountsAndFallback() {
        val net = NetworkDemo.network
        val v = net.visible(Settings(view = View.TERRAIN, selected = NetworkDemo.PINE_RIDGE))
        assertEquals(115 to 329, v.nodes.size to v.links.size); assertEquals(35, v.missingFixes)
        runDesktopComposeUiTest(1280, 800) {
            mainClock.autoAdvance = false
            setContent { NetworkView(NetData.demo().copy(relief = null), shot(View.TERRAIN), {}, phone = false, clock = 4f) }
            settle(400)
            assertTrue(has("NO TERRAIN CACHED", substring = true), "fallback label")
            assertTrue(has("35 NO FIX", substring = true))
            png(onRoot().captureToImage(), "terrain-fallback-windows.png")
        }
        // 2x zoom keeps stems on the relief: both use the same camera transform.
        runDesktopComposeUiTest(1280, 800) {
            mainClock.autoAdvance = false
            setContent { NetworkView(NetData.demo(), shot(View.TERRAIN).copy(camera = Camera(zoom = 2f, yaw = .48f, pitch = .12f)), {}, phone = false, clock = 4f) }
            settle(3000)
            png(onRoot().captureToImage(), "terrain-zoom2-windows.png")
        }
        note("05 terrain: 115 nodes, 329 links, 35 without a fix; flat-grid fallback labelled")
    }
}
