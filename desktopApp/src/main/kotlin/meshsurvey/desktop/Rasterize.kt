package meshsurvey.desktop

import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import org.jetbrains.skia.svg.SVGDOM
import org.jetbrains.skia.svg.SVGLength
import java.io.File

/**
 * Developer helper, not used by the app itself: `--rasterize-svg <inDir> <outDir> <maxPx>` turns each .svg in a folder
 * into a .png no larger than maxPx on its long side, with a transparent background. Used once to make the bundled device
 * pictures (Android can't draw SVG files directly). See docs/credits/DEVICE_PICTURES.md.
 */
object Rasterize {
    fun run(args: List<String>): Int {
        val i = args.indexOf("--rasterize-svg")
        val inDir = File(args[i + 1]); val outDir = File(args[i + 2]).apply { mkdirs() }; val max = args[i + 3].toInt()
        var n = 0
        for (f in inDir.listFiles { x -> x.extension == "svg" }.orEmpty().sortedBy { it.name }) {
            val dom = SVGDOM(Data.makeFromBytes(f.readBytes()))
            val root = dom.root ?: continue
            val vb = root.viewBox
            val w0 = vb?.width ?: root.width.value; val h0 = vb?.height ?: root.height.value
            val s = max / maxOf(w0, h0)
            val w = (w0 * s).toInt().coerceAtLeast(1); val h = (h0 * s).toInt().coerceAtLeast(1)
            root.width = SVGLength(w.toFloat()); root.height = SVGLength(h.toFloat())
            dom.setContainerSize(w.toFloat(), h.toFloat())
            val surf = Surface.makeRasterN32Premul(w, h)
            dom.render(surf.canvas)
            val png = surf.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG) ?: continue
            File(outDir, f.nameWithoutExtension + ".png").writeBytes(png.bytes)
            println("${f.name} -> ${w}x$h"); n++
        }
        return if (n > 0) 0 else 1
    }
}
