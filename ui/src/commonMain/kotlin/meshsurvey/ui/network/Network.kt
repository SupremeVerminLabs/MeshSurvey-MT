package meshsurvey.ui.network

import kotlin.math.*

enum class View { WEB, GALAXY, TERRAIN }
enum class Hue { ROLE, BATTERY, RECENCY, COMMUNITY }
enum class Area { PEERS, PACKETS, BATTERY, UNIFORM }
enum class Ink { EVIDENCE, SNR, RSSI, AGE }
enum class Evidence { ALL, NEIGHBORS, TRACES, BOTH }
enum class Role { ROUTER, REPEATER, BASE, CLIENT, MUTE, UNKNOWN }
data class XY(val x: Float, val y: Float)
data class XYZ(val x: Float, val y: Float, val z: Float)
data class Radio(
    val id: String, val name: String, val role: Role,
    val battery: Int?, val group: Int?, val flat: XY, val space: XYZ,
    val map: XY?, val height: Float = 0f
)
/** How a hop-count guess picks the node one hop closer (mirrors core's Topology.GuessRule, which this file can't see). */
enum class GuessBy { BEST, DISTANCE, SIGNAL, ROLE, RANDOM }

data class PairId(val from: String, val to: String)
data class Link(
    val id: PairId, val neighbor: Boolean, val trace: Boolean,
    val packets: Int?, val snr: Double?, val rssi: Int?, val seconds: Long,
    val source: String = "", val reportedOther: Boolean = false,
    /** Fill the map: drawn from hop counts only, through a node one hop closer that was picked, not measured. */
    val guessed: Boolean = false,
    /** Seconds since this link was first seen in the window; null when unknown (then [seconds] stands in). */
    val firstSeconds: Long? = null,
) {
    /** Network evolution: whether this link existed at [cursor] seconds ago, and whether it was still being heard then. */
    fun bornBy(cursor: Long) = (firstSeconds ?: seconds) >= cursor
    fun quietAt(cursor: Long) = seconds > cursor
    val both get() = neighbor && trace
    fun touches(key: String?) = key == id.from || key == id.to
    fun matches(f: Evidence) = when (f) {
        Evidence.ALL -> true
        Evidence.NEIGHBORS -> neighbor
        Evidence.TRACES -> trace
        Evidence.BOTH -> both
    }
}
data class Network(val nodes: List<Radio>, val links: List<Link>) {
    val byId = nodes.associateBy { it.id }
    init {
        require(byId.size == nodes.size)
        require(links.distinctBy { it.id }.size == links.size) { "Aggregate by directed pair first" }
        require(links.all { it.id.from in byId && it.id.to in byId && it.id.from != it.id.to &&
            it.seconds >= 0 && (it.packets ?: 0) >= 0 })
    }
    fun find(q: String) = nodes.filter { it.name.contains(q.trim(), true) || it.id.contains(q.trim(), true) }
}
data class Settings(
    val view: View = View.WEB, val color: Hue? = null, val size: Area = Area.PEERS,
    val ink: Ink = Ink.EVIDENCE, val filter: Evidence = Evidence.ALL, val seconds: Long = 86400,
    val selected: String? = null, val focus: Boolean = false, val picked: PairId? = null,
    /** Fill the map (live Galaxy only): also draw the node list's farther nodes, linked by guesses from hop counts. */
    val fill: Boolean = false,
    /** With Show only observed paths ticked: still add guesses for nodes one hop out, each linked to a direct neighbour. */
    val singles: Boolean = false,
    /** How a guess picks the node one hop closer, and the seed for the random pick. */
    val connect: GuessBy = GuessBy.BEST,
    val seed: Int = 0,
    /** "How does it reach me?": the links of the route from your radio to the selected node, drawn bright; empty = off. */
    val route: List<PairId> = emptyList(),
    /** Packet replay: the legs of the traceroute being stepped through (a null end is an unnamed relay) and the current leg. */
    val replay: List<Pair<String?, String?>> = emptyList(),
    val replayStep: Int = 0,
    /** Bridge View's what-if: this node and its links are left out and the groups that remain are coloured. Nothing is changed on a radio. */
    val hidden: String? = null,
    /** Network evolution: show the graph as it stood this many seconds ago (null: as now). Links not yet heard then are left out. */
    val evolve: Long? = null,
    /** Dependency simulator: nodes taken out of the shown graph for a what-if (with [hidden]). Nothing is changed on a radio. */
    val removed: Set<String> = emptySet(),
    /** Living Galaxy: recently heard nodes glow, busy ones grow, and each group slowly circles its own centre. Galaxy only. */
    val living: Boolean = false,
) {
    /** Every node left out of the what-if: Bridge View's one plus the dependency simulator's. */
    val out get() = if (hidden == null) removed else removed + hidden
    /** How many hops out the guesses reach: everything when filled, one with single hops, none for observed paths only. */
    val guessHops get() = if (fill) 7 else if (singles) 1 else 0
    val hue get() = color ?: if (view == View.GALAXY) Hue.COMMUNITY else Hue.ROLE
    fun choose(r: Radio) = copy(selected = r.id, picked = null, focus = false, route = emptyList(), replay = emptyList(), hidden = null,
        view = if (view == View.TERRAIN && r.map == null) View.WEB else view)
}
data class Stats(val peers: Int, val incoming: Int, val outgoing: Int, val packets: Long, val age: Long?)
data class Visible(val nodes: List<Radio>, val links: List<Link>, val stats: Map<String, Stats>,
                   val missingFixes: Int, val incident: List<Link>)
fun Network.visible(s: Settings): Visible {
    val gone = s.out
    val eligible = links.filter { it.seconds <= s.seconds && it.matches(s.filter) && it.id.from !in gone && it.id.to !in gone &&
        (s.evolve == null || (it.bornBy(s.evolve) && it.seconds - s.evolve <= EVOLVE_FADE_S)) }
    val missing = eligible.flatMap { listOf(it.id.from, it.id.to) }.toSet().filter { byId.getValue(it).map == null }.toSet()
    val usable = if (s.view == View.TERRAIN) eligible.filter { it.id.from !in missing && it.id.to !in missing } else eligible
    val inc = usable.groupBy { it.id.to }
    val out = usable.groupBy { it.id.from }
    val metrics = byId.keys.associateWith { key ->
        val a = inc[key].orEmpty()
        val b = out[key].orEmpty()
        val peers = (a.map { it.id.from } + b.map { it.id.to }).toSet()
        Stats(peers.size, a.size, b.size, a.sumOf { it.packets?.toLong() ?: 0L }, (a + b).minOfOrNull { it.seconds })
    }
    val incident = usable.filter { it.touches(s.selected) }.sortedBy { it.seconds }
    val lines = if (s.focus && s.selected != null) incident else usable
    val ids = lines.flatMap { listOf(it.id.from, it.id.to) }.toSet()
    return Visible(nodes.filter { it.id !in gone && (it.id in ids || it.id == s.selected) && (s.view != View.TERRAIN || it.map != null) },
        lines, metrics, missing.size, incident)
}
object Swatches {
    const val UNKNOWN = 0x8190a3
    val role = listOf(0xff885a,0xffcc63,0x49e3bc,0x60baff,0xb697ff,UNKNOWN)
    val groups = listOf(0x88d8ff,0xd28dff,0xf98eaa,0x4bf3d0,0xf2b252,0xafed67,0x81a6ff,0xff8860)
    val level = listOf(0x51e5b1,0xf7cb68,0xff826b,UNKNOWN)
    val sources = listOf(0x4edfdc,0xff865e,0xe6cafc,0x8aa8fb)
    fun band(value: Number?, hi: Int, mid: Int) = when {
        value == null || !value.toDouble().isFinite() -> UNKNOWN
        value.toDouble() >= hi -> level[0]
        value.toDouble() >= mid -> level[1]
        else -> level[2]
    }
    fun node(n: Radio, st: Stats, h: Hue) = when(h) {
        Hue.ROLE -> role[n.role.ordinal]
        Hue.BATTERY -> band(n.battery,65,30)
        Hue.RECENCY -> band(st.age?.let { -it },-900,-3600)
        Hue.COMMUNITY -> n.group?.let { groups[it.mod(8)] } ?: UNKNOWN
    }
    fun edge(e: Link, k: Ink) = when(k) {
        Ink.SNR -> band(e.snr,0,-10)
        Ink.RSSI -> band(e.rssi,-100,-120)
        Ink.AGE -> band(-e.seconds,-900,-3600)
        Ink.EVIDENCE -> if (e.guessed) UNKNOWN else sources[when {e.both -> 2; e.trace -> 1; e.neighbor -> 0; else -> 3}]
    }
    fun radius(n: Radio, st: Stats, a: Area): Float = when(a) {
        Area.PEERS -> 2.2 + st.peers.toDouble().pow(.81)*.77
        Area.PACKETS -> 2.4 + sqrt(st.packets.toDouble())*.235
        Area.BATTERY -> 2.5 + (n.battery ?: 0)*.094
        Area.UNIFORM -> 5.0
    }.toFloat()
}
data class Camera(val zoom: Float=1f, val dx: Float=0f, val dy: Float=0f,
                  val yaw: Float=.25f, val pitch: Float=.12f) {
    // Cursor is relative to viewport center, in dp.
    fun scale(factor: Float, x: Float=0f, y: Float=0f, terrain: Boolean=false): Camera {
        val z = (zoom*factor).coerceIn(if (terrain) 1f else .42f,5.5f)
        return copy(zoom=z, dx=(dx-x)*z/zoom+x, dy=(dy-y)*z/zoom+y)
    }
    fun drag(x: Float, y: Float, rotate: Boolean) = if (rotate)
        copy(yaw=yaw+x*.009f,pitch=(pitch+y*.009f).coerceIn(-1.5f,1.5f))
        else copy(dx=dx+x,dy=dy+y)
}
data class Point(val n: Radio, val x: Float,val y: Float,val z: Float,val r: Float,val stem: Float,val rgb: Int,
                 /** Living Galaxy: how lit the node is (0.25 long quiet to 1 just heard), and seconds since it was heard. */
                 val life: Float = 1f, val age: Long? = null)
data class Arc(val e: Link,val start: XY,val delta: XY,val bow: XY,val rgb: Int,val hot: Boolean) {
    fun at(t: Float) = XY(start.x + delta.x*t + bow.x*4*t*(1-t), start.y + delta.y*t + bow.y*4*t*(1-t))
    val volume get() = (ln1p((e.packets ?: 0).toDouble())/5.65).toFloat().coerceAtMost(1.6f)
    fun phase(time: Float, seed: Int) = (time*(.071f+volume*.165f)+seed*.61803f)%1f
}
data class Frame(val points: List<Point>, val arcs: List<Arc>) {
    fun hitNode(x: Float,y: Float,pad: Float=6f): Point? {
        var best: Point?=null
        var dist=pad
        for (p in points) {
            val d=hypot(x-p.x,y-p.y)-p.r
            if (d<=dist) { best=p; dist=d }
        }
        return best
    }
    fun hitLink(x: Float,y: Float,pad: Float=6f): Link? {
        var result: Link?=null
        var best=pad*pad
        for (a in arcs) {
            var p=a.start
            for (step in 1..32) {
                val q=a.at(step/32f)
                val u=q.x-p.x
                val v=q.y-p.y
                val f=(((x-p.x)*u+(y-p.y)*v)/(u*u+v*v).coerceAtLeast(.00001f)).coerceIn(0f,1f)
                val ex=x-p.x-u*f
                val ey=y-p.y-v*f
                if (ex*ex+ey*ey<best) { best=ex*ex+ey*ey; result=a.e }
                p=q
            }
        }
        return result
    }
}
fun Visible.project(s: Settings, c: Camera, width: Float, height: Float, phone: Boolean, t: Float = 0f): Frame {
    val living = s.living && s.view == View.GALAXY
    // Living Galaxy: each community's centre in the galaxy's ground plane, and the busiest node's packet count.
    val centres = if (!living) emptyMap() else nodes.filter { it.group != null }.groupBy { it.group!! }
        .mapValues { (_, g) -> XY(g.map { it.space.x }.average().toFloat(), g.map { it.space.z }.average().toFloat()) }
    val busiest = if (!living) 0L else stats.values.maxOfOrNull { it.packets } ?: 0L
    // Bridge View: colour each group that remains without the hidden node.
    val groupOf=if (s.out.isEmpty()) null else components(nodes.map { n -> n.id }.toSet(), links).flatMapIndexed { i, g -> g.map { id -> id to i } }.toMap()
    val points=nodes.map { n ->
        var z=0f
        var stem=0f
        val x: Float
        val y: Float
        val factor: Float
        when(s.view) {
            View.WEB -> {
                x=n.flat.x*width*(if(phone) .429f else .438f)
                y=n.flat.y*height*(if(phone) .382f else .392f)
                factor=1f
            }
            View.GALAXY -> {
                var (a,b,d)=n.space
                if (living) {
                    val o=n.group?.let { centres[it] } ?: XY(0f,0f)
                    val turn=liveTurn(t,hypot(a-o.x,d-o.y))
                    val ra=(a-o.x)*cos(turn)-(d-o.y)*sin(turn); val rd=(a-o.x)*sin(turn)+(d-o.y)*cos(turn)
                    a=o.x+ra; d=o.y+rd
                }
                val u=a*cos(c.yaw)-d*sin(c.yaw)
                val v=a*sin(c.yaw)+d*cos(c.yaw)
                z=v*cos(c.pitch)-b*sin(c.pitch)
                val scale=min(width*.485f,height*.45f)*(1+.18f*z)
                x=u*scale; y=(b*cos(c.pitch)+v*sin(c.pitch))*scale
                factor=.72f+.23f*z
            }
            View.TERRAIN -> {
                val (a,b)=requireNotNull(n.map)
                x=a*width*(if(phone) .415f else .43f)*(1+.17f*b)
                stem=min(62f,height*.036f+stats.getValue(n.id).peers*.95f)
                y=(.08f+.35f*b-.11f*n.height)*height-stem
                z=b*.25f
                factor=.78f
            }
        }
        val st=stats.getValue(n.id)
        val radius=Swatches.radius(n,st,s.size)*(if(phone) .74f else 1f)*c.zoom.pow(.35f).coerceIn(.65f,1.55f)*factor*
            (if (living) liveSize(st.packets,busiest) else 1f)
        val tint=groupOf?.get(n.id)?.let { Swatches.groups[it.mod(8)] } ?: Swatches.node(n,st,s.hue)
        Point(n,width/2+c.dx+x*c.zoom,height/2+c.dy+y*c.zoom,z,radius,stem*c.zoom,tint,
            if (living) liveGlow(st.age) else 1f, st.age)
    }.sortedWith(compareBy<Point> { it.n.id == s.selected }.thenBy { it.z })
    val byId=points.associateBy { it.n.id }
    val pairs=links.map { it.id }.toSet()
    val arcs=links.map { e ->
        val a=byId.getValue(e.id.from)
        val b=byId.getValue(e.id.to)
        val u=b.x-a.x
        val v=b.y-a.y
        val k=when(s.view) { View.WEB -> .038f; View.GALAXY -> .125f; View.TERRAIN -> 0f }
        // Terrain arcs all bow straight up, so A->B and B->A would coincide: give a reciprocal pair a small sideways offset.
        val side=if(s.view==View.TERRAIN && PairId(e.id.to,e.id.from) in pairs) 3.5f/hypot(u,v).coerceAtLeast(1f) else 0f
        val bow=if(s.view==View.TERRAIN) XY(-v*side,-min(hypot(u,v)*.2f,height*.14f)+u*side) else XY(-v*k,u*k)
        Arc(e,XY(a.x,a.y),XY(u,v),bow,Swatches.edge(e,s.ink),
            if (s.route.isNotEmpty() && s.picked==null) e.id in s.route else s.picked?.let { it==e.id } ?: e.touches(s.selected))
    }.sortedBy { it.hot }
    return Frame(points,arcs)
}

/** A link of another radio's report (a neighbour report or a MeshCore contact path), not measured by your radio. */
val Link.reported get() = !neighbor && !trace && !guessed && (source.contains("neighbour report") || source.contains("contact path"))

/** What one hop costs when choosing the likeliest route: heard or traced 1, another radio's report 1.6, a guess 4, +0.1 an hour old. */
fun Link.routeCost(): Double = (if (guessed) 4.0 else if (neighbor || trace) 1.0 else 1.6) + seconds / 36_000.0

/**
 * The likeliest route between [home] (your radio) and [target] over [links], taking each link in either direction: the one with
 * the lowest total [routeCost]. Ordered from [home] outward; empty when the two aren't joined or are the same node.
 */
fun routeBetween(home: String, target: String, links: List<Link>): List<Link> {
    if (home == target) return emptyList()
    val adj = HashMap<String, MutableList<Pair<String, Link>>>()
    for (l in links) {
        adj.getOrPut(l.id.from) { mutableListOf() } += l.id.to to l
        adj.getOrPut(l.id.to) { mutableListOf() } += l.id.from to l
    }
    if (home !in adj || target !in adj) return emptyList()
    val dist = HashMap<String, Double>().apply { put(home, 0.0) }
    val via = HashMap<String, Pair<String, Link>>()
    val done = HashSet<String>()
    while (true) {
        val cur = dist.filterKeys { it !in done }.minByOrNull { it.value }?.key ?: break
        if (cur == target) break
        done += cur
        for ((next, l) in adj[cur].orEmpty()) {
            if (next in done) continue
            val d = dist.getValue(cur) + l.routeCost()
            if (d < (dist[next] ?: Double.MAX_VALUE)) { dist[next] = d; via[next] = cur to l }
        }
    }
    if (target !in via) return emptyList()
    val out = ArrayList<Link>()
    var at = target
    while (at != home) { val (prev, l) = via.getValue(at); out += l; at = prev }
    return out.reversed()
}

/**
 * Groups of [nodes] joined by [links] taken either way (weakly connected components), largest first; a node with no link is a
 * group of its own. Bridge View uses it to count what stays joined when one node is left out.
 */
fun components(nodes: Set<String>, links: List<Link>): List<Set<String>> {
    val parent = HashMap<String, String>().apply { nodes.forEach { put(it, it) } }
    fun find(x: String): String { var r = x; while (parent[r] != r) r = parent.getValue(r); var y = x; while (parent[y] != r) { val n = parent.getValue(y); parent[y] = r; y = n }; return r }
    for (l in links) if (l.id.from in parent && l.id.to in parent) { val a = find(l.id.from); val b = find(l.id.to); if (a != b) parent[a] = b }
    return nodes.groupBy { find(it) }.values.map { it.toSet() }.sortedWith(compareByDescending<Set<String>> { it.size }.thenBy { it.minOrNull() })
}

/** Bridge View: how many groups the shown links make with and without [node]. */
data class BridgeSplit(val before: Int, val after: Int, val groups: List<Set<String>>)

fun bridgeSplit(node: String, nodes: Set<String>, links: List<Link>): BridgeSplit {
    val before = components(nodes, links).size
    val left = nodes - node
    val after = components(left, links.filter { !it.touches(node) })
    return BridgeSplit(before, after.size, after)
}

/** Network evolution: a link last heard this long before the cursor has faded out of the replay. */
const val EVOLVE_FADE_S = 900L
/** Dependency simulator: the nodes that no longer reach [anchor] over [links] (either way) once [removed] are taken out. */
fun cutOff(anchor: String, nodes: Set<String>, links: List<Link>, removed: Set<String>): Set<String> {
    if (anchor in removed) return nodes - removed
    val left = links.filter { it.id.from !in removed && it.id.to !in removed }
    val adj = HashMap<String, MutableList<String>>()
    for (l in left) { adj.getOrPut(l.id.from) { mutableListOf() } += l.id.to; adj.getOrPut(l.id.to) { mutableListOf() } += l.id.from }
    val seen = HashSet<String>().apply { add(anchor) }
    val queue = ArrayDeque(listOf(anchor))
    while (queue.isNotEmpty()) for (n in adj[queue.removeFirst()].orEmpty()) if (seen.add(n)) queue += n
    return nodes - removed - seen
}

/**
 * Dependency simulator: which single nodes the most others depend on to reach [anchor]: each node with how many it would cut off
 * if it alone went quiet (on top of [removed]), most first, only those that cut off any. Your own radio is never listed.
 */
fun critical(anchor: String, nodes: Set<String>, links: List<Link>, removed: Set<String> = emptySet(), limit: Int = 5): List<Pair<String, Int>> {
    val base = cutOff(anchor, nodes, links, removed).size
    return (nodes - removed - anchor).map { n -> n to cutOff(anchor, nodes, links, removed + n).size - base }
        .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }).take(limit)
}
/** Living Galaxy: how lit a node is from seconds since it was last heard. 1 just now, halving every 15 minutes, never under 0.25. */
fun liveGlow(ageSeconds: Long?): Float = if (ageSeconds == null) .25f else (.25 + .75 * .5.pow(ageSeconds.coerceAtLeast(0) / 900.0)).toFloat()

/** Living Galaxy: size from packets heard, against the busiest node shown: 0.8 for none to 1.5 for the busiest. */
fun liveSize(packets: Long, busiest: Long): Float = if (busiest <= 0) 1f else (.8 + .7 * sqrt(packets.coerceAtLeast(0).toDouble() / busiest)).toFloat()

/** Living Galaxy: the angle (radians) a node has circled its group's centre after [t] seconds; nodes nearer the centre go faster. */
fun liveTurn(t: Float, fromCentre: Float): Float = t * .22f / (.35f + fromCentre)

/** A node heard in the last [LIVE_PULSE_S] seconds sends out a ring. */
const val LIVE_PULSE_S = 20L
