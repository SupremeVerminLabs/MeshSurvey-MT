package meshsurvey.ui.network

import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Finds the design kit copied into the repository (tools/network-kit), whatever directory the test runs from. */
internal fun kitDir(): File {
    var d: File? = File(System.getProperty("user.dir")).absoluteFile
    while (d != null) {
        File(d, "tools/network-kit").takeIf { it.isDirectory }?.let { return it }
        d = d.parentFile
    }
    error("tools/network-kit not found above ${System.getProperty("user.dir")}")
}

private fun dataRows(name: String) = File(kitDir(), "reference/$name.tsv").readLines().filter { it.isNotBlank() }.map { it.split('\t') }

/** Regression checks added beside the kit's own tests (which run unchanged in NetworkKitTest). */
class NetworkDataTest {
    @Test fun demoNetworkIsTheKitSample() {
        val demo = NetworkDemo.network
        val nodes = dataRows("nodes")
        assertEquals(150, demo.nodes.size); assertEquals(495, demo.links.size)
        for (c in nodes) {
            val n = demo.byId.getValue(c[0])
            assertEquals(c[1], n.name); assertEquals(Role.entries[c[2].toInt()], n.role)
            assertEquals(c[3].toIntOrNull(), n.battery); assertEquals(c[4].toInt(), n.group)
            assertEquals(XY(c[5].toFloat(), c[6].toFloat()), n.flat)
            assertEquals(XYZ(c[7].toFloat(), c[8].toFloat(), c[9].toFloat()), n.space)
            assertEquals(if (c[10] == "-") null else XY(c[10].toFloat(), c[11].toFloat()), n.map)
            assertTrue(abs(c[12].toFloat() - n.height) < 1e-6f, "height of ${n.name}")
        }
        val edges = dataRows("edges")
        for ((i, c) in edges.withIndex()) {
            val e = demo.links[i]
            assertEquals(PairId(c[0], c[1]), e.id)
            assertEquals(c[2] != "1", e.neighbor); assertEquals(c[2] != "0", e.trace)
            assertEquals(c[3].toIntOrNull(), e.packets); assertEquals(c[4].toDoubleOrNull(), e.snr)
            assertEquals(c[5].toIntOrNull(), e.rssi); assertEquals(c[6].toLong(), e.seconds)
        }
    }

    @Test fun demoReliefHeightsMatchTheReference() {
        for (c in dataRows("nodes")) if (c[10] != "-")
            assertTrue(abs(DemoRelief.elev(c[10].toDouble(), c[11].toDouble()) - c[12].toDouble()) < 1e-9, "elev at ${c[1]}")
    }

    /** The relief port draws the same ground as the reference browser, pixel for pixel or within one level of rounding. */
    @Test fun demoGroundMatchesTheReferenceGround() {
        for ((tag, phone) in listOf("windows" to false, "phone" to true)) {
            val ref = ImageIO.read(File(kitDir(), "reference/terrain-$tag-ground.png"))
            val px = ReliefRaster.render(ref.width, ref.height, phone, DemoRelief::river, DemoRelief::elev)
            var exact = 0; var near = 0
            for (y in 0 until ref.height) for (x in 0 until ref.width) {
                val a = ref.getRGB(x, y); val b = px[y * ref.width + x]
                if (a == b) exact++
                else if ((0..3).all { s -> abs(((a ushr (s * 8)) and 0xff) - ((b ushr (s * 8)) and 0xff)) <= 2 }) near++
            }
            val total = ref.width * ref.height
            assertTrue(exact + near >= total * 0.995, "$tag ground: $exact exact, $near near of $total")
        }
    }

    @Test fun mapPlaneRoundTripsAndKeepsEveryFixOnScreen() {
        val fixes = listOf(38.90 to -120.85, 38.95 to -120.80, 38.86 to -120.92)
        val p = MapPlane.around(fixes)!!
        for ((la, lo) in fixes) {
            val xy = p.toXY(la, lo)
            assertTrue(abs(xy.x) <= .821f && abs(xy.y) <= .821f)
            val (la2, lo2) = p.toLatLon(xy.x.toDouble(), xy.y.toDouble())
            assertTrue(abs(la2 - la) < 1e-5 && abs(lo2 - lo) < 1e-5)
        }
        // south is down the screen, east is right
        assertTrue(p.toXY(38.86, -120.85).y > p.toXY(38.95, -120.85).y)
        assertTrue(p.toXY(38.9, -120.80).x > p.toXY(38.9, -120.92).x)
        assertEquals(null, MapPlane.around(listOf(0.0 to 0.0)))
    }

    /**
     * A second, different topology (other IDs, sizes and counts) checked against a brute-force count, so a renderer or filter
     * that only knows the demo's answers fails here.
     */
    @Test fun secondTopologyCountsAreComputedNotRemembered() {
        val ids = (0 until 37).map { "node-${it * 7 + 3}" }
        var seed = 12345L
        fun rnd(n: Int): Int { seed = (seed * 6364136223846793005L + 1442695040888963407L); return ((seed ushr 33) % n).toInt() }
        val links = LinkedHashMap<PairId, Link>()
        repeat(90) {
            val a = ids[rnd(ids.size)]; val b = ids[rnd(ids.size)]
            if (a != b) links[PairId(a, b)] = Link(PairId(a, b), rnd(3) != 1, rnd(3) != 0, rnd(400).takeIf { it % 5 != 0 },
                (rnd(30) - 20).toDouble(), -80 - rnd(50), rnd(100_000).toLong())
        }
        val placed = settle(ids, links.values.toList())
        val net = Network(ids.mapIndexed { i, id ->
            val p = placed.getValue(id)
            Radio(id, "Radio $i", Role.entries[i % 6], (i * 13 % 101).takeIf { i % 4 != 0 }, p.community, p.web, p.galaxy,
                if (i % 3 == 0) null else XY(p.web.x * .8f, p.web.y * .8f), (i % 5) / 5f)
        }, links.values.toList())
        val chosen = ids[5]
        for (view in View.entries) for (filter in Evidence.entries) for (window in listOf(86400L, 3600L, 900L, 300L)) for (focus in listOf(false, true)) {
            val s = Settings(view = view, filter = filter, seconds = window, selected = chosen, focus = focus)
            val v = net.visible(s)
            val eligible = net.links.filter { it.seconds <= window && it.matches(filter) }
            val unplaced = eligible.flatMap { listOf(it.id.from, it.id.to) }.toSet().filter { net.byId.getValue(it).map == null }
            val usable = if (view == View.TERRAIN) eligible.filter { it.id.from !in unplaced && it.id.to !in unplaced } else eligible
            val inc = usable.filter { it.id.to == chosen }; val out = usable.filter { it.id.from == chosen }
            val st = v.stats.getValue(chosen)
            assertEquals(inc.size, st.incoming); assertEquals(out.size, st.outgoing)
            assertEquals((inc.map { it.id.from } + out.map { it.id.to }).toSet().size, st.peers)
            assertEquals(inc.sumOf { (it.packets ?: 0).toLong() }, st.packets)
            assertEquals(unplaced.size, v.missingFixes)
            assertEquals(if (focus) inc.size + out.size else usable.size, v.links.size, "$s")
            // every drawn link has both ends drawn, and the projection keeps one point per drawn node
            val drawn = v.nodes.map { it.id }.toSet()
            assertTrue(v.links.all { it.id.from in drawn && it.id.to in drawn })
            val f = v.project(s, Camera(), 974f, 664f, false)
            assertEquals(v.nodes.size, f.points.size); assertEquals(v.links.size, f.arcs.size)
        }
    }
}
