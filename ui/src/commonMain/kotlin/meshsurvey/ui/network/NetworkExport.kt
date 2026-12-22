package meshsurvey.ui.network

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * The saved picture of the web: the current graph drawn through the same [paintNetwork] as the screen (same labels, camera,
 * filter, selection and render time), a title band above and the keys below, like the reference's snapshot, plus what the
 * reference leaves out: which radio heard it (or that it is simulated), the evidence filter, the selection and when it was saved.
 * [width] × [height] is the graph viewport in dp; the picture is drawn at [scale] pixels per dp.
 */
object NetworkExport {
    fun fileName(view: View) = "MeshSurvey-" + when (view) { View.WEB -> "Web"; View.GALAXY -> "Galaxy"; View.TERRAIN -> "Terrain" } + ".png"

    /** Every line of text the picture carries, so tests can check them without reading pixels. */
    fun lines(data: NetData, ui: NetUi, visible: Visible, savedAt: String): List<String> {
        val s = ui.settings
        val mode = s.view.name
        val source = if (data.demo) "SIMULATED" else "LIVE  ·  heard by ${data.receiverName}"
        val sel = s.picked?.let { p -> data.network.byId[p.from]?.name + " → " + data.network.byId[p.to]?.name }
            ?: s.selected?.let { data.network.byId[it]?.name }?.let { name -> "$name  (${visible.stats[s.selected]?.peers ?: 0} peers)" }
            ?: "none"
        val size = NetText.areas.first { it.first == s.size }.second
        val window = NetText.windows.firstOrNull { it.first == s.seconds }?.second ?: NetworkFeed.windowLabel(s.seconds)
        val filter = NetText.filters.first { it.first == s.filter }.second
        return listOf(
            "MESHSURVEY  /  $mode   •   $source   /   ${NetText.counts(visible)}",
            "Selected: $sel    /    Show links: $filter" + (if (s.focus) "    /    Isolated" else "") + "    /    Saved $savedAt",
            "Size by $size    /    $window    /    Colour by ${NetText.hues.first { it.first == s.hue }.second}    /    Links by ${NetText.inks.first { it.first == s.ink }.second}",
        )
    }

    fun render(
        data: NetData, ui: NetUi, width: Int, height: Int, phone: Boolean, measurer: TextMeasurer, savedAt: String,
        seconds: Float = 4f, relief: ImageBitmap? = null, scale: Float = 2f,
    ): ImageBitmap {
        val s = ui.settings
        val visible = data.network.visible(s)
        val frame = visible.project(s, ui.camera, width.toFloat(), height.toFloat(), phone, seconds)
        val w = width.toFloat(); val h = height.toFloat()
        val img = ImageBitmap((w * scale).roundToInt(), ((h + 120) * scale).roundToInt())
        val text = lines(data, ui, visible, savedAt)
        val ink = Color(0xFFE3E9DA)
        val small = w < 520
        CanvasDrawScope().draw(Density(scale), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(img.width.toFloat(), img.height.toFloat())) {
            drawRect(Color(0xFF101A25))
            // The graph: same painter, labels and reserved boxes as on screen, offset 50 dp down.
            translate(0f, 50f * scale) {
                clipRect(0f, 0f, w * scale, h * scale) {
                    drawContext.size = Size(w * scale, h * scale)
                    paintNetwork(frame, s, phone, seconds, ui.flow, ui.camera, measurer, null, netReserved(w, h, phone),
                        relief = relief?.let { r -> { drawImage(r, dstSize = IntSize(w.roundToInt(), h.roundToInt())) } })
                }
            }
            drawContext.size = Size(img.width.toFloat(), img.height.toFloat())
            // Text and keys in dp, multiplied out here so the fonts are measured at the picture's own density.
            val k = scale
            fun line(t: String, x: Float, baseline: Float, size: Int, c: Color = ink, bold: Boolean = false) =
                drawText(measurer, t, Offset(x * k, (baseline - size * .93f) * k),
                    TextStyle(color = c, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
            line(text[0], 12f, 24f, 13, bold = true)
            line(text[1], 12f, 42f, 11, Color(0xFFA6B5BF))
            line(text[2], 12f, h + 69f, 12)
            val font = if (small) 10 else 12
            val gap = if (small) 16f else 21f
            fun keys(items: List<Pair<String, Int>>, y: Float) {
                var x = 12f
                for ((label, c) in items) {
                    drawRect(Color(0xff000000.toInt() or c), Offset(x * k, (y - 8) * k), Size(7f * k, 7f * k))
                    val layout = measurer.measure(label, TextStyle(fontSize = font.sp), density = Density(k))
                    line(label, x + 11, y, font)
                    x += 11 + layout.size.width / k + gap
                }
            }
            val nodes = NetText.nodeKey(s.hue).let { key -> if (s.hue == Hue.ROLE && visible.nodes.none { it.role == Role.UNKNOWN }) key.dropLast(1) else key }
            keys(nodes, h + 90f)
            keys(NetText.linkKey(s.ink), h + 109f)
        }
        return img
    }
}
