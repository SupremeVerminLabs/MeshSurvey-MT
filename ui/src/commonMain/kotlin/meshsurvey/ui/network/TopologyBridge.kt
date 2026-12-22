package meshsurvey.ui.network

import meshsurvey.core.topology.Topology
import kotlin.math.*

/** A fix projected against the SAME map plane as the relief tile. Height is a normalized render offset. */
data class Anchor(val point: XY, val height: Float)
data class Placement(val web: XY, val galaxy: XYZ, val community: Int?)
data class BridgeResult(val network: Network, val inferred: Int, val omittedNodes: Int)

/** Run off the UI thread. Pass a single compatible network, protocol and receiver context.
 * Rebuild from observations and reports INSIDE the current time range before calling.
 * The upstream graph already contains aggregates. Do not age-filter a day of totals to estimate five minutes.
 * validIdentity must reject ambiguous, truncated or unresolved identities before drawing.
 * Extra signal values must be for THIS directed pair in the active window. */
fun Topology.Graph.asNetwork(
    nowMs: Long, validIdentity: (String)->Boolean, anchor: (Topology.Node)->Anchor?,
    layout: (List<String>,List<Link>)->Map<String,Placement> = ::settle,
    battery: Map<String,Int> = emptyMap(), measuredRssi: Map<PairId,Int> = emptyMap(),
    selected: String? = null,
    /** Fill the map: also keep "hop count" guesses (marked [Link.guessed]); relay-byte guesses are never drawn. */
    fill: Boolean = false,
): BridgeResult {
    val valid=nodes.filter { validIdentity(it.id) }.associateBy { it.id }
    val safe=links.filter { (it.kind!=Topology.Kind.INFERRED || (fill && it.isHopGuess)) && it.from in valid && it.to in valid &&
        it.from!=it.to && it.lastMs<=nowMs }
    val degree=mutableMapOf<String,MutableSet<String>>()
    for(e in safe) {
        degree.getOrPut(e.from){mutableSetOf()}.add(e.to)
        degree.getOrPut(e.to){mutableSetOf()}.add(e.from)
    }
    val all=degree.keys.sortedWith(compareByDescending<String>{it==selected}.thenByDescending {valid[it]?.isYours==true}
        .thenByDescending{degree[it]?.size ?: 0}.thenBy{it})
    val ids=all.take(150).toSet()
    val pairs=safe.filter { it.from in ids && it.to in ids }.groupBy { PairId(it.from,it.to) }
    val edges=pairs.map { (id,items) ->
        val obs=items.filter { it.kind==Topology.Kind.OBSERVED }
        val trace=items.any { it.kind==Topology.Kind.REPORTED && it.sources.any { tag -> tag=="trace" || tag=="traceroute" } }
        // A mixed aggregate cannot tell how many events were packets versus control responses.
        // A node-list entry adds no count, so receptions plus the node list still count packets; with no receptions there is none.
        val packets=obs.takeIf { rows -> rows.isNotEmpty() && rows.all { it.sources.all { s -> s=="receptions" || s=="node list" } } &&
            rows.any { "receptions" in it.sources } }?.sumOf { it.count }
        Link(id,obs.isNotEmpty(),trace,packets,items.mapNotNull{it.bestSnr}.maxOrNull(),measuredRssi[id],
            (nowMs-items.maxOf {it.lastMs})/1000L,items.flatMap { it.sources }.distinct().sorted().joinToString(),
            items.any { it.kind==Topology.Kind.REPORTED && "discovery" in it.sources }, guessed=items.all { it.isHopGuess },
            firstSeconds=(nowMs-items.minOf { it.firstMs }).coerceAtLeast(0)/1000L)
    }
    val positions=layout(ids.sorted(),edges)
    val radios=ids.map { id ->
        val n=valid.getValue(id)
        val p=positions.getValue(id)
        val fix=if(n.lat!=null && n.lon!=null) anchor(n) else null
        val role=when(n.kind?.uppercase()) {
            "ROUTER","ROUTER_LATE" -> Role.ROUTER
            "REPEATER" -> Role.REPEATER
            "CLIENT_BASE" -> Role.BASE
            "CLIENT" -> Role.CLIENT
            "CLIENT_MUTE" -> Role.MUTE
            else -> Role.UNKNOWN
        }
        Radio(id,n.label,role,battery[id]?.takeIf { it in 0..100 },p.community,p.web,p.galaxy,fix?.point,fix?.height ?: 0f)
    }
    return BridgeResult(Network(radios,edges),links.count { it.kind==Topology.Kind.INFERRED && !it.isHopGuess },all.size-ids.size)
}

/** A Fill the map guess (from hop counts), as opposed to a relay-byte guess. */
val Topology.Link.isHopGuess get() = kind==Topology.Kind.INFERRED && sources==setOf("hop count")

/** Bounded layout for live data. No fixture coordinates, ID-based communities or geography assumptions.
 * Cache by topology and reuse prior positions for incremental updates in the host. */
fun settle(ids: List<String>, links: List<Link>): Map<String,Placement> {
    if(ids.isEmpty()) return emptyMap()
    require(ids.size<=150)
    val index=ids.withIndex().associate { it.value to it.index }
    val springs=links.map { e ->
        val w=(1+ln1p((e.packets ?: 0).toDouble())*.11)*(.8+.2*exp(-e.seconds/3600.0))
        Triple(index.getValue(e.id.from),index.getValue(e.id.to),w)
    }
    val n=ids.size
    val neighbors=Array(n){mutableSetOf<Int>()}
    for((i,j) in springs){neighbors[i]+=j;neighbors[j]+=i}
    // Deterministic local label propagation. Isolates keep unknown community.
    val groups=IntArray(n){it}
    repeat(12) {
        for(i in ids.indices) if(neighbors[i].isNotEmpty()) {
            val votes=neighbors[i].groupingBy { groups[it] }.eachCount()
            val best=votes.values.maxOrNull() ?: continue
            if((votes[groups[i]] ?: 0)<best) groups[i]=votes.filterValues { it==best }.keys.minOrNull()!!
        }
    }
    val palette=groups.distinct().sorted()
    fun solve(d:Int): Array<DoubleArray> {
        val p=Array(n){ i -> DoubleArray(d) { axis ->
            val phase=i*2.3999632297
            when(axis) {0->cos(phase);1->sin(phase);else->sin(i*1.721+1)} * sqrt((i+.5)/n)
        }}
        val forces=Array(n){DoubleArray(d)}
        val mass=DoubleArray(n){1+.2*ln1p(neighbors[it].size.toDouble())}
        repeat(220) { pass ->
            for(i in p.indices) for(k in 0 until d) forces[i][k]=-.05*p[i][k]
            for(i in p.indices) for(j in 0 until i) {
                var dist=.0001
                for(k in 0 until d){val a=p[i][k]-p[j][k];dist+=a*a}
                val factor=(if(d==2).00055 else .00165)*mass[i]*mass[j]/dist
                for(k in 0 until d) {
                    val a=(p[i][k]-p[j][k])*factor
                    forces[i][k]+=a;forces[j][k]-=a
                }
            }
            for((i,j,w) in springs) for(k in 0 until d) {
                val a=(p[i][k]-p[j][k])*.072*w
                forces[i][k]-=a;forces[j][k]+=a
            }
            for(i in p.indices) for(k in 0 until d)
                p[i][k]+=forces[i][k].coerceIn(-.045,.045)*(.65*(1-pass/220.0)+.05)
        }
        for(k in 0 until d) {
            val mean=p.sumOf { it[k] }/n
            for(row in p) row[k]-=mean
        }
        val radius=p.maxOf { row -> sqrt(row.sumOf { it*it }) }.coerceAtLeast(.001)
        for(k in 0 until d) {
            val max=if(d==3) radius else p.maxOf { abs(it[k]) }.coerceAtLeast(.001)
            for(row in p) row[k]/=max
        }
        return p
    }
    val a=solve(2);val b=solve(3)
    return ids.indices.associate { i ->
        ids[i] to Placement(XY(a[i][0].toFloat(),a[i][1].toFloat()),
            XYZ(b[i][0].toFloat(),b[i][1].toFloat(),b[i][2].toFloat()),
            if(neighbors[i].isEmpty()) null else palette.indexOf(groups[i]))
    }
}
