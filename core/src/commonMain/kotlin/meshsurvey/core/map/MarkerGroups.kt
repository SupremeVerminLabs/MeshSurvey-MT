package meshsurvey.core.map

import kotlin.math.floor

/**
 * Field Edition M2: markers closer together on screen than [radius] pixels are drawn as one numbered group, so a busy area
 * stays readable. Greedy and deterministic: higher priority first (then id), each marker joins the first group whose anchor
 * is within reach, otherwise it starts a group. The anchor is the group's first (most important) marker, so a group sits
 * on a real node rather than drifting with the average.
 */
object MarkerGroups {
    data class Pt(val id: Int, val x: Float, val y: Float, val priority: Int = 0)
    data class Group(val ids: List<Int>, val x: Float, val y: Float) { val size get() = ids.size }

    fun group(pts: List<Pt>, radius: Float): List<Group> {
        if (radius <= 0f) return pts.map { Group(listOf(it.id), it.x, it.y) }
        val order = pts.sortedWith(compareByDescending<Pt> { it.priority }.thenBy { it.id })
        val anchors = ArrayList<Pt>(); val members = ArrayList<MutableList<Int>>()
        val buckets = HashMap<Long, MutableList<Int>>() // grid cell of size radius -> anchor indexes
        fun cell(v: Float) = floor(v / radius).toLong()
        fun key(cx: Long, cy: Long) = cx * 1_000_003L + cy
        val r2 = radius * radius
        for (p in order) {
            val cx = cell(p.x); val cy = cell(p.y)
            var best = -1
            loop@ for (dx in -1L..1L) for (dy in -1L..1L) {
                for (i in buckets[key(cx + dx, cy + dy)] ?: continue) {
                    val a = anchors[i]; val ddx = a.x - p.x; val ddy = a.y - p.y
                    if (ddx * ddx + ddy * ddy <= r2 && (best < 0 || i < best)) best = i
                }
            }
            if (best >= 0) members[best] += p.id
            else { anchors += p; members += mutableListOf(p.id); buckets.getOrPut(key(cx, cy)) { ArrayList() } += anchors.size - 1 }
        }
        return anchors.indices.map { Group(members[it], anchors[it].x, anchors[it].y) }
    }

    /** The group whose drawn marker is nearest a tap, within [reach] pixels. */
    fun hit(groups: List<Group>, x: Float, y: Float, reach: Float): Group? =
        groups.map { it to ((it.x - x) * (it.x - x) + (it.y - y) * (it.y - y)) }.filter { it.second <= reach * reach }.minByOrNull { it.second }?.first
}
