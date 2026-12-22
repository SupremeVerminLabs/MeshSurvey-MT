package meshsurvey.core.planner

/**
 * Lines where a value on an n × n grid crosses a level (marching squares), as segments in fractional grid indices: 4 floats each,
 * (i1, j1, i2, j2). NaN cells are left out, so an unknown area never draws an edge. Used for the wireframe's signal thresholds
 * and for coverage outlines (history trails).
 */
object Contours {
    fun segments(v: FloatArray, n: Int, level: Float): FloatArray {
        val out = ArrayList<Float>()
        fun cross(a: Float, b: Float) = (level - a) / (b - a)
        for (j in 0 until n - 1) for (i in 0 until n - 1) {
            val a = v[j * n + i]; val b = v[j * n + i + 1]; val c = v[(j + 1) * n + i + 1]; val d = v[(j + 1) * n + i]
            if (a.isNaN() || b.isNaN() || c.isNaN() || d.isNaN()) continue
            val code = (if (a >= level) 1 else 0) or (if (b >= level) 2 else 0) or (if (c >= level) 4 else 0) or (if (d >= level) 8 else 0)
            if (code == 0 || code == 15) continue
            // edge points: bottom (a-b), right (b-c), top (d-c), left (a-d)
            val bot = floatArrayOf(i + cross(a, b), j.toFloat())
            val rig = floatArrayOf(i + 1f, j + cross(b, c))
            val top = floatArrayOf(i + cross(d, c), j + 1f)
            val lef = floatArrayOf(i.toFloat(), j + cross(a, d))
            fun seg(p: FloatArray, q: FloatArray) { out += p[0]; out += p[1]; out += q[0]; out += q[1] }
            when (code) {
                1, 14 -> seg(lef, bot)
                2, 13 -> seg(bot, rig)
                3, 12 -> seg(lef, rig)
                4, 11 -> seg(rig, top)
                6, 9 -> seg(bot, top)
                7, 8 -> seg(lef, top)
                5 -> { seg(lef, top); seg(bot, rig) }
                10 -> { seg(lef, bot); seg(rig, top) }
            }
        }
        return out.toFloatArray()
    }
}
