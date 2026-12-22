package meshsurvey.ui.network

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Dual-protocol universe (Vermin's spec item 15): the Meshtastic and the MeshCore webs drawn side by side on one shared map area,
 * with one camera, so where each network reaches can be compared. They are two separate networks: nothing here says the two can
 * talk to each other. A node with no known position sits on a ring outside the map area.
 */
object DualUniverse {
    /** One protocol's web: its graph, your radio's id in it, and lat/lon for the nodes that have one. */
    class Side(val protocol: String, val label: String, val network: Network, val anchor: String?, val positions: Map<String, Pair<Double, Double>>)

    /** Where a node goes: x and y in −1…1 inside the shared map area, or on the outer ring when [noFix]. */
    data class Spot(val x: Float, val y: Float, val noFix: Boolean)

    /** Places both sides' nodes on one shared map area (the box round every positioned node of both), north up. */
    fun place(sides: List<Side>): List<Map<String, Spot>> {
        val all = sides.flatMap { s -> s.network.nodes.mapNotNull { n -> s.positions[n.id] } }
        if (all.isEmpty()) return sides.map { s -> ring(s.network.nodes.map { it.id }) }
        val lat0 = all.minOf { it.first }; val lat1 = all.maxOf { it.first }; val lon0 = all.minOf { it.second }; val lon1 = all.maxOf { it.second }
        val kx = cos((lat0 + lat1) / 2 * PI / 180)
        val span = maxOf((lon1 - lon0) * kx, lat1 - lat0, 1e-6)
        val cx = (lon0 + lon1) / 2; val cy = (lat0 + lat1) / 2
        return sides.map { s ->
            val placed = s.network.nodes.mapNotNull { n -> s.positions[n.id]?.let { (la, lo) ->
                n.id to Spot(((lo - cx) * kx / span * 1.8).toFloat(), (-(la - cy) / span * 1.8).toFloat(), false) } }.toMap()
            placed + ring(s.network.nodes.map { it.id }.filter { it !in placed })
        }
    }

    private fun ring(ids: List<String>): Map<String, Spot> = ids.sorted().mapIndexed { i, id ->
        val a = 2 * PI * i / ids.size.coerceAtLeast(1) - PI / 2
        id to Spot((1.15 * cos(a)).toFloat(), (1.15 * sin(a)).toFloat(), true)
    }.toMap()

    val MESHTASTIC = 0x49e3bc
    val MESHCORE = 0xff9a5a
}

@Composable
fun DualUniverseView(sides: List<DualUniverse.Side>, phone: Boolean, modifier: Modifier = Modifier) {
    var zoom by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val spots = remember(sides) { DualUniverse.place(sides) }
    Column(modifier.background(NetPal.base).testTag("dual")) {
        val panes: @Composable (Modifier) -> Unit = { m ->
            sides.forEachIndexed { i, side ->
                Column(m.padding(6.dp)) {
                    val noFix = spots[i].values.count { it.noFix }
                    Text(side.label.uppercase(), color = rgbOf(if (side.protocol == "meshcore") DualUniverse.MESHCORE else DualUniverse.MESHTASTIC),
                        fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.testTag("dual.title.$i"))
                    Text("${side.network.nodes.size} nodes · ${side.network.links.size} links" + if (noFix > 0) " · $noFix without a position (outer ring)" else "",
                        color = NetPal.dim, fontFamily = NetMono, fontSize = 11.sp, modifier = Modifier.testTag("dual.count.$i"))
                    Universe(side, spots[i], zoom, pan, { z, p -> zoom = (zoom * z).coerceIn(.5f, 6f); pan += p },
                        Modifier.fillMaxSize().testTag("dual.canvas.$i"))
                }
            }
        }
        if (phone) Column(Modifier.weight(1f)) { panes(Modifier.weight(1f).fillMaxWidth()) }
        else Row(Modifier.weight(1f)) { panes(Modifier.weight(1f).fillMaxHeight()) }
        Text("Two separate networks on the same map area, moved and zoomed together. A line is a link inside one protocol; " +
            "nothing here means the two can talk to each other.", color = NetPal.dim, fontFamily = NetSans, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().background(NetPal.footer).padding(horizontal = 12.dp, vertical = 8.dp).testTag("dual.note"))
    }
}

private fun rgbOf(v: Int) = Color(0xff000000.toInt() or v)

@Composable
private fun Universe(side: DualUniverse.Side, spots: Map<String, DualUniverse.Spot>, zoom: Float, pan: Offset,
                     onMove: (Float, Offset) -> Unit, modifier: Modifier) {
    val tint = rgbOf(if (side.protocol == "meshcore") DualUniverse.MESHCORE else DualUniverse.MESHTASTIC)
    val move by rememberUpdatedState(onMove)
    Canvas(modifier.pointerInput(Unit) { detectTransformGestures { _, p, z, _ -> move(z, p) } }) {
        val r = minOf(size.width, size.height) / 2 * .78f * zoom
        val c = Offset(size.width / 2, size.height / 2) + pan
        fun at(id: String) = spots[id]?.let { c + Offset(it.x * r, it.y * r) }
        // The shared map area's frame, the same in both panes.
        drawRect(NetPal.line, c - Offset(.9f * r, .9f * r), androidx.compose.ui.geometry.Size(1.8f * r, 1.8f * r), style = Stroke(1f))
        for (l in side.network.links) {
            val a = at(l.id.from) ?: continue; val b = at(l.id.to) ?: continue
            val measured = l.neighbor && !l.guessed
            drawLine(tint.copy(alpha = if (measured) .75f else .4f), a, b, if (measured) 1.6f else 1.1f,
                pathEffect = if (measured) null else PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))
        }
        for (n in side.network.nodes) {
            val p = at(n.id) ?: continue
            val fix = spots[n.id]?.noFix == false
            if (n.id == side.anchor) drawCircle(Color.White, 9f, p, style = Stroke(2f))
            if (fix) drawCircle(tint, 4.5f, p) else drawCircle(tint, 4.5f, p, style = Stroke(1.5f))
        }
    }
}
