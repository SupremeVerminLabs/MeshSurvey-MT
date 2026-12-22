package meshsurvey.core.hardware

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ArPlacementTest {
    private fun near(a: Float, b: Float, eps: Float = 1e-4f) = assertTrue(abs(a - b) < eps, "$a vs $b")

    /** A 60 × 30 mm board 2 mm thick, sitting 5 mm up and off to one side, plus one translucent lid triangle. */
    private fun board(): GlbModel {
        val x0 = 0.10f; val x1 = 0.16f; val y0 = 0.005f; val y1 = 0.007f; val z0 = -0.02f; val z1 = 0.01f
        val pos = floatArrayOf(x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, x0, y0, z0, x1, y0, z0)
        val top = GlbPrimitive(pos, intArrayOf(0, 2, 1, 0, 3, 2, 0, 1, 1, 4, 5, 99), 0) // a flat one and a broken one too
        val lid = GlbPrimitive(floatArrayOf(x0, y1, z0, x1, y1, z0, x1, y1, z1), intArrayOf(0, 2, 1), 1)
        return GlbModel(listOf(lid, top), listOf(GlbMaterial("pcb", 0.1f, 0.5f, 0.2f, 1f, 0f, 0.5f), GlbMaterial("lid", 1f, 1f, 1f, 0.3f, 0f, 0.1f)), emptyList(), null)
    }

    @Test fun meshStandsOnItsFootprintAtRealSize() {
        val m = ArMesh.from(board())
        near(m.sizeX, 0.06f); near(m.sizeZ, 0.03f); near(m.sizeY, 0.002f)
        near(m.min[1], 0f); near(m.min[0], -0.03f); near(m.max[2], 0.015f)
        assertEquals(3, m.triangles)
        assertTrue(m.warnings.single().startsWith("2 triangles were left out"))
        // Opaque first, translucent last, so the lid is drawn after the board.
        assertEquals(1f, m.batches.first().a); assertEquals(0.3f, m.batches.last().a)
        // Top faces wound counter-clockwise from above point up.
        near(m.batches.first().data[4], 1f)
        assertEquals("60 × 30 × 2.0 mm", m.sizeText())
    }

    @Test fun emptyModelIsRefusedPlainly() {
        assertFailsWith<GlbException> { ArMesh.from(GlbModel(emptyList(), emptyList(), emptyList(), null)) }
    }

    @Test fun triangleLimitIsReported() {
        val m = ArMesh.from(board(), maxTriangles = 1)
        assertEquals(1, m.triangles)
        assertTrue(m.warnings.single().contains("limit"))
    }

    @Test fun matricesMoveTurnAndProject() {
        val t = Mat4.translation(1f, 2f, 3f)
        val p = Mat4.apply(Mat4.multiply(t, Mat4.rotationY(90f)), 1f, 0f, 0f)
        // +X turned 90° counter-clockwise from above points to -Z, then moved.
        near(p[0], 1f); near(p[1], 2f); near(p[2], 2f)
        val id = Mat4.multiply(Mat4.identity(), t)
        for (i in 0..15) near(id[i], t[i])
        // A camera 1 m in front looking at the origin sees it straight ahead, 1 m away.
        val v = Mat4.lookAt(0f, 0f, 1f, 0f, 0f, 0f)
        val o = Mat4.apply(v, 0f, 0f, 0f)
        near(o[0], 0f); near(o[1], 0f); near(o[2], -1f)
        val proj = Mat4.perspective(90f, 1f, 0.1f, 10f)
        near(proj[0], 1f); near(proj[11], -1f)
    }

    @Test fun poseKeepsRealSizeUnlessTurnedOff() {
        val p = ArPose()
        assertEquals(1f, p.pinched(2f).effectiveScale)
        val free = p.withRealSize(false).pinched(2f)
        near(free.effectiveScale, 2f)
        assertEquals("Not real size: 200%", free.sizeLabel())
        assertEquals(1f, free.withRealSize(true).effectiveScale)
        near(p.turned(200f).yawDeg, -160f)
        near(free.pinched(100f).scale, ArPose.MAX_SCALE)
        // On a surface 1 m up, a point 10 cm along +X of the model lands 1 m up at real size.
        val q = Mat4.apply(p.modelMatrix(Mat4.translation(0f, 1f, 0f)), 0.1f, 0f, 0f)
        near(q[0], 0.1f); near(q[1], 1f)
    }

    @Test fun twistAndPinchFollowTheFingers() {
        // Second finger swings from straight right to straight down: clockwise on screen, so a negative yaw.
        near(ArGestures.twistYawDeg(0f, 0f, 100f, 0f, 0f, 0f, 0f, 100f), -90f)
        near(ArGestures.pinchRatio(0f, 0f, 100f, 0f, 0f, 0f, 200f, 0f), 2f)
        assertEquals(1f, ArGestures.pinchRatio(0f, 0f, 0f, 0f, 0f, 0f, 50f, 0f))
    }

    @Test fun orbitFitsAndClamps() {
        val m = ArMesh.from(board())
        val o = Orbit.fitting(m)
        assertTrue(o.distM >= 0.08f)
        near(o.dragged(0f, 1000f).pitchDeg, 85f)
        near(o.zoomed(1000f).distM, 0.05f)
        val eye = Mat4.apply(o.view(m), 0f, m.sizeY / 2, 0f)
        near(eye[2], -o.distM, 1e-3f)
    }

    @Test fun previewsRoundTripAndRefuseOddPictureNames() {
        val a = ArPreview("ar_1", "Hilltop solar", 1000L, "ar_1.png", "Floor", 15f, 1f, true, 1.4f, "60 × 30 × 2 mm")
        val back = ArPreviews.decode(ArPreviews.encode(listOf(a)))
        assertEquals(listOf(a), back)
        assertEquals("Floor · real size · 1.4 m away · 60 × 30 × 2 mm", ArPreviews.describe(a))
        val bad = ArPreviews.encode(listOf(a.copy(picture = "../secrets.png"), a.copy(id = "x", picture = "x.jpg")))
        assertEquals(emptyList(), ArPreviews.decode(bad))
        assertEquals(emptyList(), ArPreviews.decode("not json"))
    }

    @Test fun screenPixelsAreFlippedIntoBitmapOrder() {
        // 1 × 2 image: bottom row red, top row blue, as glReadPixels returns it.
        val px = byteArrayOf(255.toByte(), 0, 0, 255.toByte(), 0, 0, 255.toByte(), 255.toByte())
        val out = rgbaBottomUpToArgb(px, 1, 2)
        assertEquals(0xFF0000FF.toInt(), out[0]); assertEquals(0xFFFF0000.toInt(), out[1])
    }
}
