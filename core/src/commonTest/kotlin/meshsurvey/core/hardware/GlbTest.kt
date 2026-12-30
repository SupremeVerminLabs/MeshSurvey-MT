package meshsurvey.core.hardware

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Builds tiny .glb files in memory, so the tests carry no third-party model. */
internal object TestGlb {
    /** An axis-aligned box from [lo] to [hi] (file units), one node with [nodeJson] extras (for example a translation). */
    fun box(lo: FloatArray, hi: FloatArray, nodeJson: String = "", extraJson: String = "", mode: Int = 4): ByteArray {
        val pos = FloatArray(24) { i -> val c = i / 3; val k = i % 3; if ((c shr k) and 1 == 1) hi[k] else lo[k] }
        val faces = intArrayOf(0, 1, 3, 0, 3, 2, 4, 6, 7, 4, 7, 5, 0, 4, 5, 0, 5, 1, 2, 3, 7, 2, 7, 6, 0, 2, 6, 0, 6, 4, 1, 5, 7, 1, 7, 3)
        val bin = ByteArray(24 * 4 + faces.size * 2)
        pos.forEachIndexed { i, f -> put32(bin, i * 4, f.toRawBits()) }
        faces.forEachIndexed { i, v -> bin[96 + i * 2] = v.toByte(); bin[97 + i * 2] = (v shr 8).toByte() }
        val json = """{"asset":{"version":"2.0","generator":"test"},"scene":0,"scenes":[{"nodes":[0]}],
            "nodes":[{"mesh":0$nodeJson}],"meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0,"mode":$mode}]}],
            "materials":[{"name":"mask","pbrMetallicRoughness":{"baseColorFactor":[0.1,0.2,0.3,1],"metallicFactor":0.5,"roughnessFactor":0.4}}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":8,"type":"VEC3"},{"bufferView":1,"componentType":5123,"count":${faces.size},"type":"SCALAR"}],
            "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":96},{"buffer":0,"byteOffset":96,"byteLength":${faces.size * 2}}],
            "buffers":[{"byteLength":${bin.size}}]$extraJson}"""
        return pack(json.encodeToByteArray(), bin)
    }

    fun pack(json: ByteArray, bin: ByteArray): ByteArray {
        val j = json + ByteArray((4 - json.size % 4) % 4) { 0x20 }
        val b = bin + ByteArray((4 - bin.size % 4) % 4)
        val out = ByteArray(12 + 8 + j.size + 8 + b.size)
        put32(out, 0, 0x46546C67); put32(out, 4, 2); put32(out, 8, out.size)
        put32(out, 12, j.size); put32(out, 16, 0x4E4F534A); j.copyInto(out, 20)
        put32(out, 20 + j.size, b.size); put32(out, 24 + j.size, 0x004E4942); b.copyInto(out, 28 + j.size)
        return out
    }

    private fun put32(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte(); b[o + 2] = (v shr 16).toByte(); b[o + 3] = (v shr 24).toByte() }
}

class GlbTest {
    // a 10 x 2 x 10 mm "module" in metres whose origin sits near one edge, like a WisBlock sensor's connector
    private val module = TestGlb.box(floatArrayOf(-0.005f, 0f, -0.002f), floatArrayOf(0.005f, 0.002f, 0.008f))
    private val sidecar = """{"schemaVersion":1,"sku":"TEST1","name":"Test sensor","sizeMm":{"width":10,"depth":10,"pcbThickness":0.75},
        "cadEnvelopeMm":{"width":10,"depth":10,"height":2},"glb":{"metersPerUnit":1,"boundsMm":[[-5,0,-2],[5,2,8]]},
        "baseExample":{"sku":"RAK19007","slotCentersMm":{"A":[39.25,1.8,1.79],"B":[39.25,14.8,1.79]},"mountTransformVerified":false,"allowedSlots":null}}"""

    @Test
    fun readsTrianglesBoundsAndMaterials() {
        val m = Glb.read(module)
        assertEquals(12, m.triangles)
        assertEquals("mask", m.materials.single().name)
        assertEquals(0.5f, m.materials.single().metallic)
        assertEquals(-0.005, m.bounds.first[0], 1e-7); assertEquals(0.008, m.bounds.second[2], 1e-7)
        assertTrue(m.warnings.isEmpty(), m.warnings.toString())
    }

    @Test
    fun appliesNodeTransforms() {
        // moved 1 mm up and turned 90 degrees about +Y (quaternion), then scaled x2
        val g = TestGlb.box(floatArrayOf(0f, 0f, 0f), floatArrayOf(0.001f, 0.001f, 0.002f),
            nodeJson = ""","translation":[0,0.001,0],"rotation":[0,0.70710678,0,0.70710678],"scale":[2,2,2]""")
        val (lo, hi) = Glb.read(g).bounds
        // x' = z * 2, z' = -x * 2
        assertEquals(0.0, lo[0], 1e-7); assertEquals(0.004, hi[0], 1e-7)
        assertEquals(0.001, lo[1], 1e-7); assertEquals(0.003, hi[1], 1e-7)
        assertEquals(-0.002, lo[2], 1e-7); assertEquals(0.0, hi[2], 1e-7)
    }

    @Test
    fun reportMatchesSidecarAndFlagsMillimetreModels() {
        val r = PartCheck.report(Glb.read(module), PartSidecar.parse(sidecar))
        assertTrue(r.checks.any { it.startsWith("Bounds match the sidecar") }, r.lines().toString())
        assertTrue(r.checks.any { it.startsWith("Size matches the CAD envelope") }, r.lines().toString())
        assertTrue(r.warnings.isEmpty(), r.warnings.toString())
        assertEquals(10.0, r.sizeMm[0], 1e-6); assertEquals(2.0, r.sizeMm[1], 1e-6)

        // same box written in millimetres but labelled metres: a part 10 m wide
        val mm = TestGlb.box(floatArrayOf(-5f, 0f, -2f), floatArrayOf(5f, 2f, 8f))
        val bad = PartCheck.report(Glb.read(mm), PartSidecar.parse(sidecar))
        assertTrue(bad.warnings.any { "millimetres" in it }, bad.warnings.toString())
        assertTrue(bad.warnings.any { it.startsWith("Bounds differ") }, bad.warnings.toString())
    }

    @Test
    fun warnsInsteadOfDroppingSilently() {
        val lines = Glb.read(TestGlb.box(floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f), extraJson = ""","extensionsUsed":["KHR_materials_clearcoat"],"animations":[{}]"""))
        assertTrue(lines.warnings.any { "KHR_materials_clearcoat" in it }, lines.warnings.toString())
        assertTrue(lines.warnings.any { "Animations" in it }, lines.warnings.toString())
        assertFailsWith<GlbException> { Glb.read(TestGlb.box(floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f), extraJson = ""","extensionsRequired":["KHR_draco_mesh_compression"]""")) }
        assertFailsWith<GlbException> { Glb.read(TestGlb.box(floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f), mode = 1)) } // lines only: nothing to draw
        assertFailsWith<GlbException> { Glb.read("not a model at all".encodeToByteArray()) }
    }

    @Test
    fun slotAPlacementTurnsThePartOntoTheBoard() {
        val m = Glb.read(module)
        val mount = PartCheck.mount(m, PartSidecar.parse(sidecar), "A")!!
        // the module reaches 8 mm toward +Z; slot A is 1.8 mm from the board edge, so only a half turn keeps it on the board
        assertEquals(180, mount.yawDeg)
        assertEquals(0.0392500, mount.positionM[0], 1e-9); assertEquals(0.00179, mount.positionM[1], 1e-9); assertEquals(-0.0018, mount.positionM[2], 1e-9)
        assertTrue(mount.overhangMm < 0.25, mount.notes.toString())
        assertTrue(mount.notes.any { "not verified" in it }); assertTrue(mount.notes.any { "not reviewed" in it })
        assertEquals(null, PartCheck.mount(m, PartSidecar.parse(sidecar), "Z"))
    }

    @Test
    fun rendersAPictureWithTheGizmoOnTop() {
        val scene = PartScene().apply { add(Glb.read(module)) }
        val (target, ppmm) = SoftRender.fit(scene, 35.0, 30.0, 200, 160)
        val img = SoftRender.render(scene, PartCamera(target, 35.0, 30.0, ppmm), 200, 160, supersample = 1, gizmoMm = 6.0)
        assertEquals(200 * 160, img.argb.size)
        val partPixels = img.argb.count { it != SoftRender.BACKGROUND }
        assertTrue(partPixels > 200 * 160 / 10, "part covers $partPixels pixels")
        val giz = img.gizmo!!
        // top view: +X to the right, +Z toward the bottom of the screen
        val top = SoftRender.render(scene, PartCamera(target, 0.0, 90.0, ppmm), 200, 160, supersample = 1, gizmoMm = 4.0).gizmo!!
        assertTrue(top[2] > top[0] + 5, "X points right"); assertTrue(top[7] > top[1] + 5, "Z points down the screen")
        assertTrue(giz[5] < giz[1] - 5, "Y points up in a raised view")
    }
}

class AssemblyTest {
    private val base = PartSidecar.parse("""{"schemaVersion":2,"sku":"BASE","slotType":"base","allowedSlots":[],
        "glb":{"metersPerUnit":1,"boundsMm":[[0,-1,-30],[60,1,0]]},
        "slots":{"A":{"side":"top","moduleToBaseMeters":[[-1,0,0,0.0392501],[0,1,0,0.0011711],[0,0,-1,-0.0018001],[0,0,0,1]]},
                 "C":{"side":"bottom","moduleToBaseMeters":[[1,0,0,0.0392501],[0,-1,0,-0.0001246],[0,0,-1,-0.0018001],[0,0,0,1]]},
                 "IO":{"side":"top","moduleToBaseMeters":null}}}""")
    private fun module(sku: String, slots: String) = PartSidecar.parse("""{"schemaVersion":2,"sku":"$sku","baseSku":"BASE",
        "allowedSlots":$slots,"glb":{"metersPerUnit":1}}""")

    @Test
    fun readsSlotTransformsAndRefusesWhatTheSidecarsDont() {
        assertTrue(base.isBase)
        assertEquals(3, base.slots.size)
        assertEquals(null, base.slots["IO"]!!.moduleToBase)
        val s1 = module("S1", """["A","C","IO"]"""); val s2 = module("S2", """["A","C"]""")
        assertEquals(listOf("A", "C"), Assembly.usableSlots(base, s1))
        assertEquals(mapOf("A" to "S1", "C" to "S2"), Assembly.autoPlace(base, listOf(s1, s2)).mapValues { it.value.sku })
        assertTrue(Assembly.refuse(base, s2, "A", mapOf("A" to s1))!!.contains("taken"))
        assertTrue(Assembly.refuse(base, s1, "IO", emptyMap())!!.contains("no supported mate"))
        assertTrue(Assembly.refuse(base, module("S3", "null"), "A", emptyMap())!!.contains("reviewed"))
        assertTrue(Assembly.refuse(base, module("S4", """["B"]"""), "A", emptyMap())!!.contains("isn't allowed"))
        assertEquals(null, Assembly.refuse(base, s1, "C", emptyMap()))
    }

    private val base4 = PartSidecar.parse("""{"schemaVersion":2,"sku":"BASE","slotType":"base","allowedSlots":[],"glb":{"metersPerUnit":1},
        "slots":{"A":{"slotType":"sensor","moduleToBaseMeters":[[1,0,0,0],[0,1,0,0],[0,0,1,0],[0,0,0,1]]},
                 "B":{"slotType":"sensor","moduleToBaseMeters":[[1,0,0,0],[0,1,0,0],[0,0,1,0.013],[0,0,0,1]]},
                 "C":{"slotType":"sensor","moduleToBaseMeters":[[1,0,0,0],[0,-1,0,0],[0,0,-1,0],[0,0,0,1]]},
                 "CORE":{"slotType":"core","moduleToBaseMeters":[[1,0,0,0.02],[0,1,0,0],[0,0,1,0],[0,0,0,1]]}}}""")
    private val gnss = PartSidecar.parse("""{"schemaVersion":2,"sku":"GNSS","slotType":"sensor","baseSku":"BASE","allowedSlots":["A","C"],
        "glb":{"metersPerUnit":1},"validation":{"electrical":"not-verified"},
        "placementBySlot":{"A":{"reserves":["A","B"],"interfaces":["I2C","UART"]},"C":{"reserves":["C"],"interfaces":["I2C"]}}}""")
    private fun sensor(sku: String) = PartSidecar.parse("""{"schemaVersion":2,"sku":"$sku","slotType":"sensor","baseSku":"BASE",
        "allowedSlots":["A","B","C"],"glb":{"metersPerUnit":1}}""")
    private fun core(sku: String) = PartSidecar.parse("""{"schemaVersion":2,"sku":"$sku","slotType":"core","baseSku":"BASE",
        "allowedSlots":["CORE"],"glb":{"metersPerUnit":1}}""")

    @Test
    fun longBoardReservesTheNextSlotInEitherOrder() {
        assertEquals(listOf("A", "B"), gnss.reserves("A")); assertEquals(listOf("C"), gnss.reserves("C"))
        val t = sensor("T")
        // GNSS first: B is covered
        val withGnss = mapOf("A" to gnss)
        assertEquals(mapOf("A" to "GNSS", "B" to "GNSS"), Assembly.occupancy(base4, withGnss))
        assertTrue(Assembly.refuse(base4, t, "B", withGnss)!!.contains("covered by GNSS in A"))
        // sensor first: GNSS can't go in A, but C is fine
        val withT = mapOf("B" to t)
        assertTrue(Assembly.refuse(base4, gnss, "A", withT)!!.contains("also covers B"))
        assertEquals(null, Assembly.refuse(base4, gnss, "C", withT))
        // moving GNSS to C frees B
        val (moved, bumped) = Assembly.place(base4, gnss, "C", withGnss)
        assertTrue(bumped.isEmpty()); assertEquals(mapOf("C" to "GNSS"), Assembly.occupancy(base4, moved))
        assertEquals(null, Assembly.refuse(base4, t, "B", moved))
        // placing GNSS in A over a sensor in B takes the sensor off
        val (over, off) = Assembly.place(base4, gnss, "A", withT)
        assertEquals(listOf("T"), off); assertEquals(setOf("A"), over.keys)
        assertTrue(Assembly.notes(base4, over).any { it.contains("also covering B") && it.contains("I2C or UART") })
        assertTrue(Assembly.notes(base4, over).any { it.contains("Fit only") })
    }

    @Test
    fun coresSwapAndNeverStack() {
        val c1 = core("C1"); val c2 = core("C2")
        assertTrue(Assembly.fitReason(base4, c1, "A")!!.contains("isn't allowed"))
        val odd = PartSidecar.parse("""{"schemaVersion":2,"sku":"ODD","slotType":"core","baseSku":"BASE","allowedSlots":["A"],"glb":{"metersPerUnit":1}}""")
        assertTrue(Assembly.fitReason(base4, odd, "A")!!.contains("takes a sensor"))
        assertTrue(Assembly.fitReason(base4, sensor("T"), "CORE") != null)
        val one = mapOf("CORE" to c1)
        assertTrue(Assembly.refuse(base4, c2, "CORE", one)!!.contains("taken by C1"))
        val (swapped, off) = Assembly.place(base4, c2, "CORE", one)
        assertEquals(listOf("C1"), off); assertEquals(mapOf("CORE" to "C2"), Assembly.occupancy(base4, swapped))
        assertEquals(setOf("CORE"), Assembly.autoPlace(base4, listOf(c1, c2)).keys)
    }

    @Test
    fun slotTransformTurnsAndFlipsTheModule() {
        val box = Glb.read(TestGlb.box(floatArrayOf(-0.005f, 0f, -0.0019f), floatArrayOf(0.005f, 0.0023f, 0.0083f)))
        val b = BuilderPart(Glb.read(TestGlb.box(floatArrayOf(0f, -0.001f, -0.03f), floatArrayOf(0.06f, 0.001f, 0f))), base)
        val m = BuilderPart(box, module("S1", """["A","C"]"""))
        val top = Assembly.scene(b, mapOf("A" to m)); val under = Assembly.scene(b, mapOf("C" to m))
        fun yRange(sc: PartScene, from: Int): Pair<Float, Float> {
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            for (i in from * 9 until sc.n * 9 step 3) { lo = minOf(lo, sc.pos[i + 1]); hi = maxOf(hi, sc.pos[i + 1]) }
            return lo to hi
        }
        val baseTris = b.model.triangles
        val (tLo, tHi) = yRange(top, baseTris); val (uLo, uHi) = yRange(under, baseTris)
        assertTrue(tLo > 0.0011 && tHi < 0.0035, "top slot sits above the board: $tLo..$tHi")
        assertTrue(uHi < -0.0001 && uLo > -0.0025, "bottom slot hangs under the board: $uLo..$uHi")
    }
}
