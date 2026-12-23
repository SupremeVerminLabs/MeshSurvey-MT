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
        assertEquals("Slot B is already taken by LONG", b.single().reason)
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
}
