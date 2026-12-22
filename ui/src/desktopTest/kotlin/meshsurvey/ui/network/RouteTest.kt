package meshsurvey.ui.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RouteTest {
    private fun l(a: String, b: String, neighbor: Boolean = false, trace: Boolean = false, guessed: Boolean = false, source: String = "", s: Long = 60) =
        Link(PairId(a, b), neighbor, trace, null, null, null, s, source, guessed = guessed)

    @Test fun picksTheBestSupportedRouteAndOrdersItFromYourRadio() {
        val links = listOf(
            l("tower", "me", neighbor = true), l("ridge", "tower", source = "neighbour report"), l("cabin", "ridge", neighbor = true),
            // A shorter path that rests on a guess loses to the heard and reported one.
            l("cabin", "me", guessed = true, source = "hop count"),
        )
        val r = routeBetween("me", "cabin", links)
        assertEquals(listOf(PairId("tower", "me"), PairId("ridge", "tower"), PairId("cabin", "ridge")), r.map { it.id })
        assertTrue(r[1].reported); assertFalse(r[0].reported)
        // Only the guess is left: it is used, because it's all there is.
        assertEquals(listOf(PairId("cabin", "me")), routeBetween("me", "cabin", links.takeLast(1)).map { it.id })
    }

    @Test fun noRouteWhenNotJoined() {
        val links = listOf(l("tower", "me", neighbor = true), l("ridge", "cabin", trace = true))
        assertTrue(routeBetween("me", "cabin", links).isEmpty())
        assertTrue(routeBetween("me", "me", links).isEmpty())
        assertTrue(routeBetween("me", "nowhere", links).isEmpty())
    }

    @Test fun routeLinksAreTheHotOnes() {
        val net = Network(listOf("me", "tower", "ridge").map { Radio(it, it, Role.UNKNOWN, null, null, XY(0f, 0f), XYZ(0f, 0f, 0f), null) },
            listOf(l("tower", "me", neighbor = true), l("ridge", "tower", source = "contact path")))
        val s = Settings(selected = "ridge", route = routeBetween("me", "ridge", net.links).map { it.id })
        val frame = net.visible(s).project(s, Camera(), 400f, 300f, phone = false)
        assertTrue(frame.arcs.all { it.hot })
        assertEquals("Reported", NetText.evidence(net.links[1]))
        assertTrue(Settings(route = s.route).choose(net.nodes[0]).route.isEmpty())
    }
}
