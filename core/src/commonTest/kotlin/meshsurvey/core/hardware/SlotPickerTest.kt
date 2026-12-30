package meshsurvey.core.hardware

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The tap-a-slot picker: which modules a slot lists, which are refused and why, and where each slot is marked. */
class SlotPickerTest {
    private val base = PartSidecar.parse("""{"schemaVersion":2,"sku":"BASE","slotType":"base","slots":{"A":{"side":"top"},"B":{"side":"top"},"C":{"side":"bottom"}}}""")
    private fun mod(sku: String, slots: Map<String, Double>, covers: Map<String, List<String>> = emptyMap()) = PartSidecar.parse(buildString {
        append("""{"schemaVersion":2,"sku":"$sku","slotType":"sensor","baseSku":"BASE","allowedSlots":[${slots.keys.joinToString { "\"$it\"" }}],""")
        append(""""placementBySlot":{${covers.entries.joinToString { (s, r) -> "\"$s\":{\"reserves\":[${r.joinToString { "\"$it\"" }}]}" }}},""")
        append(""""mountsToBaseMeters":{${slots.entries.joinToString { (s, x) -> "\"$s\":[[1,0,0,$x],[0,1,0,0.004],[0,0,1,0],[0,0,0,1]]" }}},""")
        append(""""glb":{"metersPerUnit":1,"boundsMm":[[-5,0,-5],[5,2,5]]}}""")
    })

    private val small = mod("SMALL", mapOf("A" to 0.01, "B" to 0.02))
    private val long = mod("LONG", mapOf("A" to 0.01), mapOf("A" to listOf("A", "B")))
    private val under = mod("UNDER", mapOf("C" to 0.0))

    @Test fun aSlotListsOnlyModulesThatFitIt() {
        val c = Assembly.choices(base, listOf(small, long, under), "A", emptyMap())
        assertEquals(listOf("LONG", "SMALL"), c.map { it.module.sku })
        assertTrue(c.all { it.fits })
        assertEquals(listOf("UNDER"), Assembly.choices(base, listOf(small, long, under), "C", emptyMap()).map { it.module.sku })
    }

    @Test fun modulesThatWouldClashAreRefusedWithTheReason() {
        // SMALL sits in B, so a long board in A (which also covers B) is refused; SMALL itself still fits A.
        val c = Assembly.choices(base, listOf(small, long), "A", mapOf("B" to small))
        assertNull(c.first { it.module.sku == "SMALL" }.reason)
        assertEquals("LONG in A also covers B, which SMALL is using", c.first { it.module.sku == "LONG" }.reason)
        assertEquals("SMALL", c.first().module.sku) // fitting ones first
        // LONG in A covers B, so nothing can go in B.
        val b = Assembly.choices(base, listOf(small), "B", mapOf("A" to long))
        assertEquals("Slot B is covered by LONG in A", b.single().reason)
    }

    @Test fun theModuleAlreadyInTheSlotDoesNotBlockItsReplacement() {
        val c = Assembly.choices(base, listOf(small, long), "A", mapOf("A" to small))
        assertTrue(c.all { it.fits })
    }

    @Test fun slotsAreMarkedWhereTheirModulesSit() {
        val at = Assembly.slotAnchors(base, listOf(small, long, under))
        assertEquals(setOf("A", "B", "C"), at.keys)
        assertEquals(0.01, at.getValue("A")[0], 1e-9)
        assertEquals(0.02, at.getValue("B")[0], 1e-9)
        assertEquals(0.005, at.getValue("A")[1], 1e-9) // 4 mm up plus the middle of a 2 mm tall box
    }

    @Test fun screenPositionsFollowTheCamera() {
        val cam = PartCamera(doubleArrayOf(0.0, 0.0, 0.0), 0.0, 0.0, 10.0)
        val p = assertNotNull(SoftRender.toScreen(cam, 200, 100, doubleArrayOf(0.001, 0.002, 0.0)))
        assertEquals(110.0, p[0], 1e-9); assertEquals(30.0, p[1], 1e-9)
    }

    @Test fun aModulesFootprintIsItsBoxWhereItSits() {
        val f = assertNotNull(Assembly.footprint(base, small, "B"))
        assertEquals(8, f.size)
        assertEquals(0.015, f.minOf { it[0] }, 1e-9); assertEquals(0.025, f.maxOf { it[0] }, 1e-9)
        assertEquals(0.004, f.minOf { it[1] }, 1e-9); assertEquals(0.006, f.maxOf { it[1] }, 1e-9)
        assertNull(Assembly.footprint(base, under, "A")) // no transform for that slot
    }

    @Test fun theCovererOfASlotIsNamed() {
        assertEquals("A", Assembly.coverer(base, "B", mapOf("A" to long))?.first)
        assertNull(Assembly.coverer(base, "A", mapOf("A" to long))) // its own anchor isn't "covered"
        assertNull(Assembly.coverer(base, "B", mapOf("A" to small)))
    }

    @Test fun nameTagsDoNotSitOnEachOther() {
        // Two circles side by side, close together: the second tag can't go below (the first one is there), so it moves.
        val circles = listOf(MarkerLayout.Circle(100f, 100f, 20f), MarkerLayout.Circle(130f, 100f, 20f))
        val spots = MarkerLayout.place(circles, listOf(80f to 16f, 80f to 16f), 400f, 400f)
        val a = assertNotNull(spots[0]); val b = assertNotNull(spots[1])
        assertEquals(124f, a.y) // below the first circle
        val overlap = a.x < b.x + 80f && a.x + 80f > b.x && a.y < b.y + 16f && a.y + 16f > b.y
        assertTrue(!overlap)
        // No room anywhere: the tag is left out rather than drawn over something.
        val crowd = MarkerLayout.place(listOf(MarkerLayout.Circle(10f, 10f, 10f), MarkerLayout.Circle(30f, 10f, 10f)), listOf(null, 40f to 20f), 40f, 20f)
        assertNull(crowd[1])
    }

    @Test fun slotCirclesThatTouchArePushedApart() {
        val out = MarkerLayout.separate(listOf(MarkerLayout.Circle(100f, 100f, 20f), MarkerLayout.Circle(110f, 100f, 20f), MarkerLayout.Circle(300f, 300f, 20f)), 400f, 400f, gap = 4f)
        assertTrue(kotlin.math.hypot(out[1].x - out[0].x, out[1].y - out[0].y) >= 43.9f)
        assertEquals(300f, out[2].x); assertEquals(300f, out[2].y) // one far away is left alone
        // Pushed toward an edge, a circle stays inside the view.
        val edge = MarkerLayout.separate(listOf(MarkerLayout.Circle(20f, 50f, 20f), MarkerLayout.Circle(25f, 50f, 20f)), 400f, 400f)
        assertTrue(edge.all { it.x >= 20f })
        assertTrue(kotlin.math.hypot(edge[1].x - edge[0].x, edge[1].y - edge[0].y) >= 43.9f)
    }

    @Test fun theOutlineOfABoxIsItsConvexHull() {
        val h = MarkerLayout.hull(listOf(0f to 0f, 10f to 0f, 10f to 10f, 0f to 10f, 5f to 5f))
        assertEquals(4, h.size)
        assertTrue((5f to 5f) !in h)
    }
}
