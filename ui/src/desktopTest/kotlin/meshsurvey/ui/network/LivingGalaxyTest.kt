package meshsurvey.ui.network

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Living Galaxy (Vermin's spec item 11): glow from recency, size from traffic, groups circling their own centres. */
class LivingGalaxyTest {
    private fun near(a: Float, b: Float, tol: Float = 1e-3f) = assertTrue(abs(a - b) <= tol, "$a vs $b")

    @Test fun glowHalvesEveryFifteenMinutesWithAFloor() {
        near(liveGlow(0), 1f); near(liveGlow(900), .625f); near(liveGlow(1800), .4375f)
        near(liveGlow(null), .25f); assertTrue(liveGlow(86_400) in .25f..0.2501f)
    }

    @Test fun sizeFollowsTrafficAgainstTheBusiest() {
        near(liveSize(0, 400), .8f); near(liveSize(400, 400), 1.5f); near(liveSize(100, 400), 1.15f); near(liveSize(5, 0), 1f)
    }

    // Two communities: A round (0,0) and B round (1,0) in the galaxy's ground plane, each node 0.2 from its centre.
    private fun r(id: String, g: Int, x: Float, z: Float) = Radio(id, id, Role.UNKNOWN, null, g, XY(0f, 0f), XYZ(x, 0f, z), null)
    private fun l(a: String, b: String, packets: Int, age: Long) = Link(PairId(a, b), true, false, packets, 2.0, null, age)
    private val net = Network(listOf(r("a1", 0, .2f, 0f), r("a2", 0, -.2f, 0f), r("b1", 1, 1.2f, 0f), r("b2", 1, .8f, 0f)),
        listOf(l("a2", "a1", 300, 5), l("b2", "b1", 30, 3600), l("b1", "a1", 3, 60)))

    @Test fun groupsCircleTheirOwnCentresAndKeepTheirSpacing() {
        val s = Settings(view = View.GALAXY, living = true)
        val v = net.visible(s)
        val p0 = v.project(s, Camera(yaw = 0f, pitch = 1.5f), 800f, 800f, false, 0f).points.associateBy { it.n.id }
        val p1 = v.project(s, Camera(yaw = 0f, pitch = 1.5f), 800f, 800f, false, 8f).points.associateBy { it.n.id }
        assertTrue(hypot(p1.getValue("a1").x - p0.getValue("a1").x, p1.getValue("a1").y - p0.getValue("a1").y) > 5f)   // it moved
        fun gap(m: Map<String, Point>, a: String, b: String) = hypot(m.getValue(a).x - m.getValue(b).x, m.getValue(a).y - m.getValue(b).y)
        near(gap(p0, "a1", "a2"), gap(p1, "a1", "a2"), 1f)     // a group turns as one, about its middle
        near(gap(p0, "b1", "b2"), gap(p1, "b1", "b2"), 1f)
        // Recently heard and busy nodes are brighter and bigger.
        assertTrue(p0.getValue("a1").life > p0.getValue("b1").life)
        assertTrue(p0.getValue("a1").r > p0.getValue("b2").r)
    }

    @Test fun offMeansTheGalaxyIsAsBefore() {
        val s = Settings(view = View.GALAXY)
        val v = net.visible(s)
        val p0 = v.project(s, Camera(), 800f, 800f, false, 0f).points
        val p1 = v.project(s, Camera(), 800f, 800f, false, 8f).points
        assertEquals(p0.map { it.x to it.y }, p1.map { it.x to it.y })
        assertTrue(p0.all { it.life == 1f })
        // Living has no effect outside Galaxy either.
        val web = Settings(view = View.WEB, living = true)
        assertTrue(net.visible(web).project(web, Camera(), 800f, 800f, false, 8f).points.all { it.life == 1f })
    }
}
