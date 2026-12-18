package meshsurvey.ui.network

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Moving clips: the GIF writer read back by Java's own GIF reader, the clip plans, Free recording, and a real clip of the demo web. */
class NetworkClipTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }

    private fun read(bytes: ByteArray): Pair<javax.imageio.ImageReader, Int> {
        val reader = ImageIO.getImageReadersByFormatName("gif").next()
        reader.input = ImageIO.createImageInputStream(ByteArrayInputStream(bytes))
        return reader to reader.getNumImages(true)
    }

    @Test fun gifWriterRoundTripsThroughJavasGifReader() {
        val r = Random(7)
        val w = 401; val h = 257
        // Two frames of noise (thousands of colours, enough codes to force table resets) and one of two colours.
        val frames = List(3) { k ->
            IntArray(w * h) { i ->
                if (k == 2) (if ((i / w + i % w) % 7 == 0) 0xFF112233.toInt() else 0xFFC3E97E.toInt()) else (0xFF shl 24) or r.nextInt(0x1000000)
            }
        }
        val palette = Gif.palette(frames)
        val gif = GifWriter(w, h, palette)
        val delays = Gif.delays(3, 15)
        frames.forEachIndexed { i, f -> gif.frame(f, delays[i]) }
        val bytes = gif.finish()
        assertEquals("GIF89a", String(bytes, 0, 6))
        assertTrue(String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"), "loops")
        val (reader, n) = read(bytes)
        assertEquals(3, n)
        var err = 0L
        for (k in 0 until n) {
            val img = reader.read(k)
            assertEquals(w, img.width); assertEquals(h, img.height)
            for (y in 0 until h) for (x in 0 until w) {
                val src = frames[k][y * w + x]
                val got = img.getRGB(x, y) and 0xffffff
                // Every pixel decodes to exactly the palette colour it was written as: the compression is lossless.
                assertEquals(palette[gif.indexOf(src)], got, "frame $k pixel $x,$y")
                err += abs(((got shr 8) and 255) - ((src shr 8) and 255))
            }
        }
        assertTrue(err.toDouble() / (3 * w * h) < 12, "close colours (mean green error ${err.toDouble() / (3 * w * h)})")
        // A frame with two colours keeps them exactly.
        assertEquals(setOf(0x112233, 0xC3E97E), Gif.palette(listOf(frames[2])).take(2).toSet())
        // Delays: 15 fps adds up to the real time; 20 fps is 5 hundredths each.
        assertEquals(100, Gif.delays(15, 15).sum()); assertTrue(Gif.delays(15, 15).all { it == 6 || it == 7 })
        assertTrue(Gif.delays(100, 20).all { it == 5 })
    }

    @Test fun fixedLengthClipsPlanEveryFrameFromWhatsOnScreen() {
        val data = NetData.demo()
        val orbiting = NetUi(settings = Settings(view = View.GALAXY), camera = Camera(yaw = .5f), orbit = true, flow = true, hover = "x")
        val five = NetworkClip.plan(data, orbiting, 3f, ClipLength.FIVE, ClipMotion.NOW)
        assertEquals(100, five.size)                                           // 5 s at 20 fps
        assertEquals(.5f + NetworkClip.ORBIT_SPEED * 2f, five[40].ui.camera.yaw, 1e-4f)   // the screen's own orbit speed
        assertEquals(3f + 2f, five[40].seconds, 1e-4f)                         // flow keeps moving
        assertTrue(five.all { it.ui.hover == null })                           // no hover highlight in the clip
        assertEquals(200, NetworkClip.plan(data, orbiting, 0f, ClipLength.TEN, ClipMotion.NOW).size)
        assertEquals(450, NetworkClip.plan(data, orbiting, 0f, ClipLength.THIRTY, ClipMotion.NOW).size)   // 15 fps for 30 s
        // Paused: "as it moves now" wouldn't move, so the panel offers Flight path instead.
        assertTrue(NetworkClip.moving(orbiting))
        assertTrue(!NetworkClip.moving(orbiting.copy(orbit = false, flow = false)))

        // Flight path: one full turn, tilting up and zooming in and back; ends where it started, so the GIF loops.
        val still = orbiting.copy(orbit = false, flow = false)
        val flight = NetworkClip.plan(data, still, 0f, ClipLength.FIVE, ClipMotion.FLIGHT)
        val start = still.camera
        assertEquals(start, flight[0].ui.camera)
        val mid = flight[50].ui.camera
        assertEquals(start.yaw + PI.toFloat(), mid.yaw, 1e-4f)
        assertTrue(mid.zoom > start.zoom * 1.3f && mid.pitch > start.pitch + .3f)
        val end = NetworkClip.flight(start, View.GALAXY, 1f)
        assertEquals(start.yaw + 2 * PI.toFloat(), end.yaw, 1e-4f)
        assertEquals(start.zoom, end.zoom, 1e-4f); assertEquals(start.pitch, end.pitch, 1e-4f)
        assertTrue(flight.all { it.seconds == 0f })                              // flow paused stays paused
        // Web and Terrain: a zoom and drift that also comes back.
        val web = NetworkClip.flight(Camera(), View.WEB, 1f)
        assertEquals(Camera().zoom, web.zoom, 1e-4f); assertEquals(0f, web.dx, 1e-3f); assertEquals(0f, web.dy, 1e-3f)
        assertTrue(NetworkClip.flight(Camera(), View.TERRAIN, .5f).zoom > 1.2f)
        assertEquals("MeshSurvey-Galaxy.gif", NetworkClip.fileName(View.GALAXY))
    }

    @Test fun freeRecordingSamplesAtASteadyRateUpToTheLimit() {
        var n = 0
        val take = { n++; ClipFrame(NetData.demo(), NetUi(), n.toFloat()) }
        val rec = ClipRecorder(fps = 15, limitSeconds = 2)
        rec.tick(0f, take)
        assertEquals(1, rec.frames.size)
        repeat(16) { rec.tick(.0625f, take) }                                   // one second of 16 Hz screen frames
        assertEquals(16, rec.frames.size)                                        // frames at 0, 1/15 ... 15/15 s
        rec.tick(.5f, take)                                                       // a stall still keeps time
        assertEquals(23, rec.frames.size)
        assertTrue(rec.tick(5f, take))                                           // full at the limit
        assertEquals(30, rec.frames.size); assertEquals(2, rec.seconds)
    }

    @Test fun aRealClipOfTheDemoWebDecodesFrameForFrame() = runBlocking {
        val data = NetData.demo()
        val ui = NetUi(settings = Settings(view = View.GALAXY, selected = NetworkDemo.PINE_RIDGE), flow = true)
        val measurer = TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr)
        val frames = NetworkClip.plan(data, ui, 0f, ClipLength.FIVE, ClipMotion.FLIGHT)
        var last = 0f
        val bytes = NetworkClip.make(frames, NetworkClip.fps(ClipLength.FIVE), 960, 560, false, measurer, "2026-12-18 09:00", null,
            progress = { assertTrue(it >= last); last = it })
        assertEquals(1f, last)
        File(out, "clip-galaxy-flight.gif").writeBytes(bytes)
        val (reader, n) = read(bytes)
        assertEquals(100, n)
        val first = reader.read(0)
        assertEquals(NetworkClip.MAX_WIDTH, first.width)                       // 960 dp wide, scaled to 720 px
        assertEquals(((560 + 120) * NetworkClip.scaleFor(960)).let { kotlin.math.round(it).toInt() }, first.height)
        // The frame delay recorded in the file is 5 hundredths (20 fps).
        val meta = reader.getImageMetadata(10).getAsTree("javax_imageio_gif_image_1.0") as IIOMetadataNode
        val gce = meta.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
        assertEquals("5", gce.getAttribute("delayTime"))
        // It moves: the middle frame differs from the first.
        val mid = reader.read(50)
        var differ = 0
        for (y in 0 until first.height step 4) for (x in 0 until first.width step 4) if (first.getRGB(x, y) != mid.getRGB(x, y)) differ++
        assertTrue(differ > 500, "frames move ($differ samples differ)")
        println("NETWORK-CLIP galaxy flight: ${bytes.size / 1024} KB, $n frames, ${first.width}x${first.height}")
    }

    @Test fun framesArePaddedToMp4SizesByRepeatingTheEdge() {
        val px = intArrayOf(1, 2, 3, 4, 5, 6)                                   // 3 x 2
        assertEquals(listOf(1, 2, 3, 3, 4, 5, 6, 6, 4, 5, 6, 6, 4, 5, 6, 6), NetworkClip.pad(px, 3, 2, 4, 4).toList())
        assertTrue(NetworkClip.pad(px, 3, 2, 3, 2) === px)
        assertEquals("network-galaxy.mp4".substringAfterLast('.'), NetworkClip.fileName(View.GALAXY, ClipFormat.MP4).substringAfterLast('.'))
        assertEquals(ClipFormat.GIF, ClipSetup().format)                         // GIF stays the default
    }

    @Test fun aRealMp4ClipOfTheDemoWebPlaysBackFrameForFrame() = runBlocking {
        val data = NetData.demo()
        val ui = NetUi(settings = Settings(view = View.GALAXY, selected = NetworkDemo.PINE_RIDGE), flow = true)
        val measurer = TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr)
        val frames = NetworkClip.plan(data, ui, 0f, ClipLength.FIVE, ClipMotion.FLIGHT)
        var last = 0f
        val bytes = NetworkClip.make(frames, NetworkClip.fps(ClipLength.FIVE), 960, 560, false, measurer, "2026-12-18 09:00", null,
            progress = { assertTrue(it >= last); last = it }, format = ClipFormat.MP4)
        assertEquals(1f, last)
        assertEquals("ftyp", bytes.copyOfRange(4, 8).decodeToString())          // an MP4 file
        val file = File(out, "clip-galaxy-flight.mp4").apply { writeBytes(bytes) }
        val grab = org.jcodec.api.FrameGrab.createFrameGrab(org.jcodec.common.io.NIOUtils.readableChannel(file))
        // The grabber may reuse its picture, so frames 0 and 50 are copied out as they go by.
        var n = 0
        var first: java.awt.image.BufferedImage? = null; var mid: java.awt.image.BufferedImage? = null
        while (true) {
            val pic = grab.nativeFrame ?: break
            if (n == 0) first = org.jcodec.scale.AWTUtil.toBufferedImage(pic)
            if (n == 50) mid = org.jcodec.scale.AWTUtil.toBufferedImage(pic)
            n++
        }
        assertEquals(100, n)
        first!!; mid!!
        assertEquals(NetworkClip.MAX_WIDTH, first.width)
        assertTrue(first.height in 510..512, "height ${first.height}")
        // Close to what was drawn: compare the first frame with a fresh render of it.
        val scale = NetworkClip.scaleFor(960)
        val ref = NetworkExport.render(frames[0].data, frames[0].ui, 960, 560, false, measurer, "2026-12-18 09:00", frames[0].seconds, null, scale)
        val refPx = IntArray(ref.width * ref.height).also { ref.readPixels(it) }
        var err = 0L; var count = 0
        for (y in 0 until ref.height step 2) for (x in 0 until ref.width step 2) {
            val a = refPx[y * ref.width + x]; val b = first.getRGB(x, y)
            err += abs((a shr 16 and 0xff) - (b shr 16 and 0xff)) + abs((a shr 8 and 0xff) - (b shr 8 and 0xff)) + abs((a and 0xff) - (b and 0xff))
            count += 3
        }
        assertTrue(err.toDouble() / count < 16, "mean colour error ${err.toDouble() / count}")
        var differ = 0
        for (y in 0 until first.height step 4) for (x in 0 until first.width step 4) if (abs((first.getRGB(x, y) and 0xff) - (mid.getRGB(x, y) and 0xff)) > 24) differ++
        assertTrue(differ > 500, "frames move ($differ samples differ)")
        println("NETWORK-CLIP galaxy flight mp4: ${bytes.size / 1024} KB, $n frames, ${first.width}x${first.height}, mean error ${err.toDouble() / count}")
    }
}
