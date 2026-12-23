package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Four-wire I²C wiring between a host board and a sensor breakout, from a catalog pack's `telemetry/profiles.json` and the
 * breakouts' `telemetry` blocks in its catalog. It shows which host pad goes to which breakout pad and nothing more: no
 * live readings, no bus scan, no firmware driver table. Pad positions on the breakout are millimetres from its upper-left
 * corner seen from the component side; the host's pads are drawn in two rows as listed, not to scale.
 *
 * Physical pad, printed label, GPIO number and the board file's internal net name are kept apart, because mixing them up
 * is how wrong wiring happens (an internal net called "5.0V" is a name, not an instruction to apply 5 V).
 */
object WiringGuide {
    class Port(val role: String, val pad: String, val label: String, val side: String, val row: Int)
    class Host(val id: String, val name: String, val orientation: String, val left: List<String>, val right: List<String>,
               val ports: Map<String, Port>, val sources: List<String>, val note: String)
    class Pin(val pin: Int, val header: String, val xMm: Double, val yMm: Double, val net: String, val label: String, val role: String?)
    class Module(val id: String, val name: String, val label: String, val widthMm: Double, val heightMm: Double, val pins: List<Pin>,
                 val assumedAddress: String?, val metrics: String, val relatedRak: String?, val credit: String?, val productUrl: String?)
    class Wire(val signal: String, val role: String, val hostPad: String, val hostLabel: String, val header: String, val pin: Int,
               val sensorLabel: String, val sourceNet: String)
    class Connection(val host: String, val module: String, val wires: List<Wire>)
    class Guide(val hosts: Map<String, Host>, val modules: Map<String, Module>, val connections: List<Connection>,
                val roleColours: Map<String, String>, val roleNames: Map<String, String>, val scope: String, val reference: String?) {
        fun connection(host: String, module: String) = connections.firstOrNull { it.host == host && it.module == module }
        fun modulesFor(host: String) = connections.filter { it.host == host }.mapNotNull { modules[it.module] }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.strings(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
    private val SIGNAL_ROLE = mapOf("3V3" to "V", "GND" to "G", "SDA" to "D", "SCL" to "C")

    /** Reads the pack's profiles and catalog; null when the pack has no wiring data. */
    fun load(profilesText: String, catalogText: String?): Guide? {
        val p = runCatching { json.parseToJsonElement(profilesText) as JsonObject }.getOrNull() ?: return null
        val hosts = (p["hosts"] as? JsonObject)?.mapNotNull { (id, v) ->
            val h = v as? JsonObject ?: return@mapNotNull null
            val ports = (h["ports"] as? JsonObject)?.mapNotNull { (role, pv) ->
                val a = (pv as? JsonArray)?.mapNotNull { it as? JsonPrimitive } ?: return@mapNotNull null
                if (a.size < 4) return@mapNotNull null
                role to Port(role, a[0].content, a[1].content, a[2].content, a[3].intOrNull ?: return@mapNotNull null)
            }?.toMap() ?: emptyMap()
            id to Host(id, h.s("name") ?: id, h.s("orientation") ?: "", h.strings("left"), h.strings("right"), ports, h.strings("sources"), h.s("note") ?: "")
        }?.toMap() ?: emptyMap()
        if (hosts.isEmpty()) return null
        val records = catalogText?.let { runCatching { json.parseToJsonElement(it) as JsonArray }.getOrNull() }?.mapNotNull { it as? JsonObject } ?: emptyList()
        val modules = records.mapNotNull { r ->
            val t = r["telemetry"] as? JsonObject ?: return@mapNotNull null
            val id = r.s("id") ?: return@mapNotNull null
            val size = (t["sizeMm"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }?.takeIf { it.size == 2 } ?: return@mapNotNull null
            val pins = (t["header"] as? JsonArray)?.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                Pin((o["pin"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null, o.s("header") ?: "", o.d("x") ?: return@mapNotNull null,
                    o.d("y") ?: return@mapNotNull null, o.s("net") ?: "", o.s("label") ?: "", o.s("role"))
            } ?: emptyList()
            id to Module(id, r.s("name") ?: id, t.s("label") ?: id, size[0], size[1], pins, t.s("assumedAddress"), t.s("metrics") ?: "",
                t.s("relatedRAK"), t.s("license"), r.s("productUrl")?.takeIf { it.startsWith("https://") })
        }.toMap()
        val connections = (p["connections"] as? JsonArray)?.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val wires = (o["wires"] as? JsonArray)?.mapNotNull { w ->
                val x = w as? JsonObject ?: return@mapNotNull null
                val sig = x.s("signal") ?: return@mapNotNull null
                Wire(sig, SIGNAL_ROLE[sig] ?: sig, x.s("hostPad") ?: "", x.s("hostLabel") ?: "", x.s("sensorHeader") ?: "",
                    (x["sensorPin"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null, x.s("sensorLabel") ?: "", x.s("sourceNet") ?: "")
            } ?: emptyList()
            Connection(o.s("host") ?: return@mapNotNull null, o.s("module") ?: return@mapNotNull null, wires)
        }?.filter { it.host in hosts } ?: emptyList()
        val roles = (p["roles"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.let { k to it } }?.toMap() ?: emptyMap()
        return Guide(hosts, modules, connections, roles.mapValues { it.value.getOrNull(1) ?: "#cccccc" }, roles.mapValues { it.value.getOrNull(0) ?: it.key },
            p.s("scope") ?: "", p.s("reference"))
    }

    /** What two sensors' assumed addresses mean on one bus. Assumed, never measured: a scan is the only confirmation. */
    fun addressCheck(a: Module, b: Module): String {
        val x = a.assumedAddress; val y = b.assumedAddress
        return when {
            x == null || y == null -> "One of these has no assumed address in the pack, so a clash can't be judged. Confirm with a bus scan."
            x.equals(y, ignoreCase = true) -> "Possible clash: ${a.label} and ${b.label} are both assumed at $x. On one bus they'd answer to the same " +
                "address unless one is set to its other address (often a pad or pin). Confirm with a bus scan."
            else -> "Assumed at $x and $y, so no address clash is expected. Confirm with a bus scan; drivers can still conflict."
        }
    }

    /** One line per wire, keeping the physical pad, the printed label and the board file's net name apart. */
    fun wireLines(g: Guide, hostId: String, moduleId: String): List<String> {
        val host = g.hosts[hostId] ?: return emptyList()
        val conn = g.connection(hostId, moduleId) ?: return emptyList()
        return conn.wires.map { w ->
            val label = if (w.hostLabel.isNotBlank() && w.hostLabel != w.hostPad) " (${w.hostLabel})" else ""
            "${g.roleNames[w.role] ?: w.signal}: ${host.name} pad ${w.hostPad}$label to ${w.header} pin ${w.pin} ${w.sensorLabel}" +
                (if (w.sourceNet.isNotBlank()) " · board file net ${w.sourceNet}" else "")
        }
    }

    /** Plain cautions for this pair, from the pack's constraints and what its pads are called. Shown on screen and in the export. */
    fun cautions(g: Guide, hostId: String, moduleId: String): List<String> {
        val host = g.hosts[hostId] ?: return emptyList()
        val mod = g.modules[moduleId] ?: return emptyList()
        val conn = g.connection(hostId, moduleId) ?: return emptyList()
        val out = mutableListOf<String>()
        out += "Disconnect power before changing wires. Confirm the board revision, 3.3 V rail headroom, a common ground, pull-ups, " +
            "address straps and the firmware you'll run. Leave pins that aren't shown alone."
        if (host.name.contains("V3.2")) out += "Drawn for the Heltec V3.2 (J3, the left row). Don't use these pad positions on a V3.7 or another " +
            "revision without checking its own printed labels."
        if (host.note.isNotBlank()) out += host.note
        conn.wires
            .filter { Regex("""\b5(\.0)?\s?V|_5V""", RegexOption.IGNORE_CASE).containsMatchIn(it.sourceNet) }
            .map { it.sourceNet }.distinct().forEach { net ->
                out += "The board file calls one of these nets \"$net\". That's a name inside the file, not a reason to apply 5 V: wire to 3V3 as shown."
            }
        val wired = conn.wires.map { "${it.header}.${it.pin}" }.toSet()
        mod.pins.filter { "${it.header}.${it.pin}" !in wired && it.label.equals("3Vo", ignoreCase = true) }.forEach { _ ->
            out += "Leave 3Vo unconnected. It's the breakout's own regulator output; never tie it to VIN."
        }
        val labels = mod.pins.map { it.label.uppercase().replace("−", "-") }
        if (labels.any { it == "VIN+" || it == "VIN-" }) out += "VIN+ and VIN− are measuring terminals, not power. The supply pad is VIN. " +
            "No load measurement path is drawn here."
        else if (mod.metrics.contains("current", ignoreCase = true)) out += "No load measurement path is drawn here; only logic and power."
        out += "The address shown for ${mod.label} (${mod.assumedAddress ?: "none in the pack"}) is an assumption. Confirm it with a bus scan."
        if (mod.name.contains("#2652")) out += "Adafruit #2652 is drawn from the original board file. Newer store revisions can look different."
        return out.distinct()
    }

    // ---- Drawing, shared by the screen and the SVG export ----

    sealed class Shape {
        class Box(val x: Double, val y: Double, val w: Double, val h: Double, val fill: String, val stroke: String, val radius: Double = 1.0) : Shape()
        class Pad(val x: Double, val y: Double, val r: Double, val fill: String, val stroke: String, val key: String) : Shape()
        class Lead(val points: List<Pair<Double, Double>>, val colour: String, val width: Double, val role: String, val dim: Boolean) : Shape()
        class Label(val x: Double, val y: Double, val text: String, val size: Double, val colour: String, val anchor: String = "start") : Shape()
    }

    /** A place on the drawing that picks a route when tapped: a wired pad or a lead corner, with its role. */
    class Hit(val x: Double, val y: Double, val role: String)

    class Drawing(val width: Double, val height: Double, val shapes: List<Shape>, val hits: List<Hit> = emptyList()) {
        /** The role under ([x], [y]) mm, within [radius] mm of a wired pad or a lead; null for none. */
        fun roleAt(x: Double, y: Double, radius: Double = 2.5): String? =
            hits.minByOrNull { (it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) }
                ?.takeIf { (it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) <= radius * radius }?.role
    }

    private const val PITCH = 2.54
    private fun textW(t: String, size: Double) = t.length * size * 0.56

    /**
     * The host on the left with its two pad rows, the breakout on the right to scale, and a lead per wire. [highlight] is a
     * role (V, G, D, C) to follow alone, or null for all. Units are millimetres. With [forExport], the wire list, cautions,
     * scope and credit are written under the drawing so a saved file stands on its own.
     */
    fun draw(g: Guide, hostId: String, moduleId: String, highlight: String?, forExport: Boolean = false): Drawing? {
        val host = g.hosts[hostId] ?: return null
        val mod = g.modules[moduleId] ?: return null
        val conn = g.connection(hostId, moduleId) ?: return null
        val rows = maxOf(host.left.size, host.right.size)
        val hostW = 30.0; val hostH = rows * PITCH + 10.0
        val n = conn.wires.size
        val hx = 4.0 + n * 1.6; val hy = 22.0
        val gap = 26.0
        val mx = hx + hostW + gap; val my = hy + 6.0 + maxOf(0.0, (hostH - mod.heightMm) / 2)
        val shapes = mutableListOf<Shape>()
        val hits = mutableListOf<Hit>()
        // Header: host with its revision and how it's viewed, then the breakout and how it's viewed.
        val modTitle = "${mod.label} (${mod.name.substringAfter(" · ", mod.name)})"
        shapes += Shape.Label(4.0, 6.0, "${host.name} to $modTitle", 3.4, "#e8eef5")
        shapes += Shape.Label(4.0, 11.0, "Host: ${host.name} · ${host.orientation}", 2.3, "#9fb0c2")
        shapes += Shape.Label(4.0, 15.0, "Breakout: $modTitle · component side up, pads where the board file puts them", 2.3, "#9fb0c2")
        shapes += Shape.Label(4.0, 19.0, if (highlight == null) "Showing all wires" else "Following ${g.roleNames[highlight] ?: highlight}", 2.3,
            highlight?.let { g.roleColours[it] } ?: "#cfd9e3")
        shapes += Shape.Box(hx, hy, hostW, hostH, "#1b2a3a", "#4b6178", 1.5)
        fun padPos(side: String, row: Int): Pair<Double, Double> = (if (side == "left") hx + 2.5 else hx + hostW - 2.5) to (hy + 5.0 + row * PITCH + PITCH / 2)
        val used = conn.wires.associateBy { it.hostPad }
        listOf("left" to host.left, "right" to host.right).forEach { (side, list) ->
            list.forEachIndexed { row, name ->
                val (x, y) = padPos(side, row)
                val port = host.ports.values.firstOrNull { it.side == side && it.row == row }
                val wired = port != null && used.containsKey(port.pad)
                val colour = port?.let { g.roleColours[it.role] } ?: "#7d8b99"
                val dim = highlight != null && port?.role != highlight
                shapes += Shape.Pad(x, y, 0.8, if (wired && !dim) colour else "#2d3d4e", if (wired) colour else "#7d8b99", "host:${port?.pad ?: "$side$row"}")
                // A wired pad shows its physical pad id beside the label printed in the pinout, so the two are never confused.
                val text = if (wired) (if (side == "left") "$name · ${port!!.pad}" else "${port!!.pad} · $name") else name
                shapes += Shape.Label(if (side == "left") x + 1.6 else x - 1.6, y + 0.8, text, 1.9,
                    if (dim) "#5d6d7e" else if (wired) "#ffffff" else "#a9b6c3", if (side == "left") "start" else "end")
                if (wired) hits += Hit(x, y, port!!.role)
            }
        }
        shapes += Shape.Label(mx, my - 2.0 - maxOf(0.0, 5.5 - (mod.pins.minOfOrNull { it.yMm } ?: 6.0)), modTitle, 3.0, "#e8eef5")
        shapes += Shape.Box(mx, my, mod.widthMm, mod.heightMm, "#173226", "#4f8a6a", 1.2)
        val pinPos = mod.pins.associate { "${it.header}.${it.pin}" to ((mx + it.xMm) to (my + it.yMm)) }
        mod.pins.sortedBy { it.xMm }.forEachIndexed { k, p ->
            val (x, y) = pinPos.getValue("${p.header}.${p.pin}")
            val wire = conn.wires.firstOrNull { it.header == p.header && it.pin == p.pin }
            val colour = wire?.let { g.roleColours[it.role] } ?: "#7d8b99"
            val dim = highlight != null && wire?.role != highlight
            shapes += Shape.Pad(x, y, 0.75, if (wire != null && !dim) colour else "#2d3d4e", if (wire != null) colour else "#7d8b99", "mod:${p.header}.${p.pin}")
            // Neighbouring pads are 2.54 mm apart, so labels stagger at two heights above them, clear of the leads coming up from below.
            shapes += Shape.Label(x, if (k % 2 == 0) y - 1.6 else y - 3.8, p.label, 1.6, if (dim) "#5d6d7e" else "#cfd9e3", "middle")
            if (wire != null) hits += Hit(x, y, wire.role)
        }
        // Leads: out of the host on the pad's own side, down below both boards in a lane per wire, across, and up into the
        // breakout pad, so no lead crosses a board.
        val bottom = maxOf(hy + hostH, my + mod.heightMm) + 4.0
        conn.wires.forEachIndexed { i, w ->
            val port = host.ports.values.firstOrNull { it.pad == w.hostPad } ?: return@forEachIndexed
            val (sx, sy) = padPos(port.side, port.row)
            val (tx, ty) = pinPos["${w.header}.${w.pin}"] ?: return@forEachIndexed
            val outX = if (port.side == "left") hx - 1.5 - i * 1.6 else hx + hostW + 1.5 + i * 1.6
            val laneY = bottom + i * 1.6
            val pts = listOf(sx to sy, outX to sy, outX to laneY, tx to laneY, tx to ty)
            shapes += Shape.Lead(pts, g.roleColours[w.role] ?: "#cccccc", if (highlight == w.role) 0.9 else 0.6, w.role, highlight != null && highlight != w.role)
            // Tapping anywhere along a lead follows it: a hit every few millimetres.
            pts.zipWithNext().forEach { (a, b) ->
                val len = kotlin.math.hypot(b.first - a.first, b.second - a.second); val steps = (len / 3.0).toInt().coerceAtLeast(1)
                for (s in 0..steps) hits += Hit(a.first + (b.first - a.first) * s / steps, a.second + (b.second - a.second) * s / steps, w.role)
            }
        }
        var height = bottom + n * 1.6 + 4.0
        var width = maxOf(mx + mod.widthMm + 6.0, mx + textW(modTitle, 3.0) + 4.0)
        listOf(shapes[0], shapes[1], shapes[2]).forEach { s -> if (s is Shape.Label) width = maxOf(width, s.x + textW(s.text, s.size) + 4.0) }
        if (forExport) {
            val footer = mutableListOf<Pair<String, Double>>()
            footer += "Wires" to 2.6
            wireLines(g, hostId, moduleId).forEach { footer += it to 2.1 }
            footer += "Before you wire" to 2.6
            cautions(g, hostId, moduleId).forEach { footer += it to 2.0 }
            if (g.scope.isNotBlank()) footer += g.scope to 2.0
            mod.credit?.let { footer += "Breakout pad positions: $it" to 1.9 }
            if (host.sources.isNotEmpty()) footer += "Host references: ${host.sources.joinToString(" ")}" to 1.9
            footer += "No live readings, bus scan or driver table. Made by MeshSurvey from the hardware pack on this device." to 1.9
            // Long lines wrap at the drawing's width.
            val maxChars = { size: Double -> ((width - 8.0) / (size * 0.56)).toInt().coerceAtLeast(40) }
            var y = height + 2.0
            for ((text, size) in footer) {
                for (line in wrap(text, maxChars(size))) { y += size * 1.45; shapes += Shape.Label(4.0, y, line, size, if (size > 2.4) "#e8eef5" else "#b7c4d1") }
                if (size > 2.4) y += 0.6
            }
            height = y + 4.0
        }
        // Draw leads under pads.
        val ordered = shapes.filterIsInstance<Shape.Box>() + shapes.filterIsInstance<Shape.Lead>().sortedBy { !it.dim } +
            shapes.filter { it is Shape.Pad || it is Shape.Label }
        return Drawing(width, height, ordered, hits)
    }

    internal fun wrap(text: String, max: Int): List<String> {
        val out = mutableListOf<String>(); var cur = StringBuilder()
        for (word in text.split(' ')) {
            if (cur.isNotEmpty() && cur.length + 1 + word.length > max) { out += cur.toString(); cur = StringBuilder() }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(word)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    /** The active drawing as a standalone SVG (millimetre units), with the wire list and cautions under it. */
    fun exportSvg(g: Guide, hostId: String, moduleId: String, highlight: String?): String? {
        val d = draw(g, hostId, moduleId, highlight, forExport = true) ?: return null
        val host = g.hosts.getValue(hostId); val mod = g.modules.getValue(moduleId)
        return svg(d, "${host.name} to ${mod.label} wiring · ${host.orientation}")
    }

    /** A file name for the export, like heltec-v3-2-bme680-wiring.svg. */
    fun fileName(g: Guide, hostId: String, moduleId: String): String {
        fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return "${slug(g.hosts[hostId]?.name?.substringAfter("Heltec ")?.substringAfter("Seeed ") ?: hostId)}-${slug(g.modules[moduleId]?.label ?: moduleId)}-wiring.svg"
    }

    /** The drawing as a standalone SVG (millimetre units), for export. */
    fun svg(d: Drawing, title: String): String = buildString {
        fun n(v: Double) = ((kotlin.math.round(v * 100)) / 100.0).toString()
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        append("""<svg xmlns="http://www.w3.org/2000/svg" width="${n(d.width)}mm" height="${n(d.height)}mm" viewBox="0 0 ${n(d.width)} ${n(d.height)}">""")
        append("<title>${esc(title)}</title>")
        append("""<rect width="100%" height="100%" fill="#0f1720"/>""")
        for (s in d.shapes) when (s) {
            is Shape.Box -> append("""<rect x="${n(s.x)}" y="${n(s.y)}" width="${n(s.w)}" height="${n(s.h)}" rx="${n(s.radius)}" fill="${s.fill}" stroke="${s.stroke}" stroke-width="0.3"/>""")
            is Shape.Pad -> append("""<circle cx="${n(s.x)}" cy="${n(s.y)}" r="${n(s.r)}" fill="${s.fill}" stroke="${s.stroke}" stroke-width="0.25"/>""")
            is Shape.Lead -> append("""<polyline points="${s.points.joinToString(" ") { "${n(it.first)},${n(it.second)}" }}" fill="none" stroke="${s.colour}" stroke-width="${n(s.width)}" stroke-linejoin="round" stroke-linecap="round"${if (s.dim) " opacity=\"0.25\"" else ""}/>""")
            is Shape.Label -> append("""<text x="${n(s.x)}" y="${n(s.y)}" font-family="sans-serif" font-size="${n(s.size)}" fill="${s.colour}" text-anchor="${s.anchor}">${esc(s.text)}</text>""")
        }
        append("</svg>")
    }
}
