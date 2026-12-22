package meshsurvey.core.hardware

import kotlin.math.max

/**
 * Plain shapes for catalog entries that have no model yet, at each [VisualLevel]: a board slab, a block for the parts on it,
 * a case, a see-through case drawn as its edges, an exploded stack and an installed view on a pole. Sizes come from the
 * entry; where it has none, a typical size for its kind is used and [placeholderNote] says so. Everything is in metres,
 * with the part's origin at the centre of its underside, so pack models can replace a shape without moving.
 */
object HwVisuals {
    val BOARD = GlbMaterial("board", 0.10f, 0.28f, 0.16f, 1f, 0.05f, 0.6f)
    val CHIP = GlbMaterial("parts", 0.18f, 0.18f, 0.20f, 1f, 0.2f, 0.5f)
    val METAL = GlbMaterial("metal", 0.72f, 0.72f, 0.74f, 1f, 0.9f, 0.35f)
    val CASE = GlbMaterial("case", 0.86f, 0.87f, 0.85f, 1f, 0.0f, 0.7f)
    val EDGE = GlbMaterial("case edge", 0.30f, 0.55f, 0.85f, 1f, 0.0f, 0.5f)
    val BLACK = GlbMaterial("black", 0.08f, 0.08f, 0.09f, 1f, 0.0f, 0.6f)
    val PANEL = GlbMaterial("solar cells", 0.08f, 0.12f, 0.30f, 1f, 0.4f, 0.3f)
    val BATTERY = GlbMaterial("battery", 0.15f, 0.40f, 0.75f, 1f, 0.1f, 0.5f)
    val POLE = GlbMaterial("pole", 0.55f, 0.55f, 0.55f, 1f, 0.6f, 0.4f)

    /** Size in mm (width X, depth Z, height Y) used for drawing, from the entry or a typical size for its kind. */
    fun drawSizeMm(i: HwItem): DoubleArray {
        i.sizeMm?.let { s -> return doubleArrayOf(s[0], s[1], s.getOrNull(2) ?: defaultHeight(i)) }
        return when (i.category) {
            HwCategory.MODULE -> doubleArrayOf(10.0, 10.0, 2.5)
            HwCategory.CORE -> doubleArrayOf(20.0, 30.0, 4.5)
            HwCategory.BASEBOARD -> doubleArrayOf(60.0, 30.0, 6.0)
            HwCategory.DEVICE, HwCategory.DEV_BOARD, HwCategory.CUSTOM -> doubleArrayOf(50.0, 26.0, 8.0)
            HwCategory.TRANSCEIVER -> doubleArrayOf(16.0, 16.0, 2.5)
            HwCategory.HANDHELD -> doubleArrayOf(60.0, 110.0, 20.0)
            HwCategory.SOLAR_REPEATER -> doubleArrayOf(160.0, 120.0, 60.0)
            HwCategory.ANTENNA -> doubleArrayOf(12.0, 12.0, antennaLengthMm(i))
            HwCategory.FEEDLINE -> doubleArrayOf(6.0, ((i.feedline?.metres ?: 1.0) * 1000).coerceAtMost(1500.0), 6.0)
            HwCategory.CONNECTOR -> doubleArrayOf(10.0, 20.0, 10.0)
            HwCategory.BATTERY -> doubleArrayOf(40.0, 60.0, 8.0)
            HwCategory.SOLAR_PANEL -> i.solar?.watts.let { w -> val side = 80.0 * kotlin.math.sqrt(max(1.0, w ?: 1.0)); doubleArrayOf(side * 1.3, side, 3.0) }
            HwCategory.CHARGER -> doubleArrayOf(30.0, 40.0, 10.0)
            HwCategory.ENCLOSURE -> doubleArrayOf(100.0, 68.0, 50.0)
            HwCategory.MOUNT -> doubleArrayOf(60.0, 40.0, 40.0)
        }
    }

    private fun defaultHeight(i: HwItem) = when (i.category) {
        HwCategory.MODULE -> 2.5; HwCategory.CORE -> 4.5; HwCategory.DEV_BOARD -> 4.0; HwCategory.TRANSCEIVER -> 2.5
        else -> 6.0
    }

    private fun antennaLengthMm(i: HwItem): Double = i.antenna?.lengthMm ?: when ((i.antenna?.kind ?: "").lowercase()) {
        "stub" -> 50.0; "whip" -> 180.0; "fibreglass omni" -> 900.0; "yagi" -> 600.0; else -> 150.0
    }

    /** True when [drawSizeMm] had to use a typical size because the entry has none. */
    fun placeholderNote(i: HwItem): String? = when {
        i.sizeMm == null -> "Drawn at a typical size for ${i.category.label.lowercase()}: this entry has no size filled in"
        i.sizeMm.size < 3 -> "Height not filled in, so it's drawn at a typical height"
        else -> null
    }

    private fun isBoard(c: HwCategory) = c in setOf(HwCategory.BASEBOARD, HwCategory.CORE, HwCategory.MODULE, HwCategory.DEVICE,
        HwCategory.DEV_BOARD, HwCategory.TRANSCEIVER, HwCategory.CUSTOM)

    /** The plain shape for [item] at [level]. */
    fun placeholder(item: HwItem, level: VisualLevel): PartScene = PartScene().apply { addPlaceholder(this, item, level, 0.0, 0.0, 0.0) }

    /** Adds [item]'s shape with its underside centre at ([x], [y], [z]) metres. */
    fun addPlaceholder(sc: PartScene, item: HwItem, level: VisualLevel, x: Double, y: Double, z: Double) {
        val s = drawSizeMm(item).map { it / 1000 }
        val (w, d, h) = Triple(s[0], s[1], s[2])
        fun box(x0: Double, y0: Double, z0: Double, x1: Double, y1: Double, z1: Double, m: GlbMaterial) =
            sc.addBox(doubleArrayOf(x + x0, y + y0, z + z0), doubleArrayOf(x + x1, y + y1, z + z1), m)
        when {
            isBoard(item.category) -> {
                val t = minOf(0.0016, h)
                val parts = (h - t).coerceAtLeast(0.0)
                val lift = if (level == VisualLevel.EXPLODED) max(0.008, w * 0.3) else 0.0
                box(-w / 2, 0.0, -d / 2, w / 2, t, d / 2, BOARD)
                if (level != VisualLevel.BARE && parts > 0) box(-w * 0.32, t + lift, -d * 0.32, w * 0.32, t + lift + parts, d * 0.32, CHIP)
                if (level == VisualLevel.EXPLODED && item.connectors.isNotEmpty())
                    item.connectors.forEachIndexed { k, _ -> val cx = -w / 2 + w * (k + 1) / (item.connectors.size + 1); box(cx - 0.002, -lift / 2 - 0.002, -d / 2, cx + 0.002, -lift / 2, -d / 2 + 0.004, METAL) }
                when (level) {
                    VisualLevel.ENCLOSED -> enclosure(sc, x, y, z, w, d, h, solid = true)
                    VisualLevel.TRANSPARENT -> enclosure(sc, x, y, z, w, d, h, solid = false)
                    VisualLevel.DEPLOYED -> { enclosure(sc, x, y, z, w, d, h, solid = true); deployed(sc, x, y, z, w, d, h) }
                    else -> {}
                }
            }
            item.category == HwCategory.ANTENNA -> {
                box(-0.004, 0.0, -0.004, 0.004, 0.012, 0.004, METAL)
                box(-w / 4, 0.012, -d / 4, w / 4, h, d / 4, BLACK)
            }
            item.category == HwCategory.SOLAR_PANEL -> {
                box(-w / 2, 0.0, -d / 2, w / 2, h * 0.4, d / 2, METAL)
                box(-w / 2 + 0.003, h * 0.4, -d / 2 + 0.003, w / 2 - 0.003, h, d / 2 - 0.003, PANEL)
            }
            item.category == HwCategory.BATTERY -> box(-w / 2, 0.0, -d / 2, w / 2, h, d / 2, BATTERY)
            item.category == HwCategory.FEEDLINE -> box(-w / 2, 0.0, -d / 2, w / 2, h, d / 2, BLACK)
            item.category == HwCategory.CONNECTOR || item.category == HwCategory.MOUNT -> box(-w / 2, 0.0, -d / 2, w / 2, h, d / 2, METAL)
            item.category == HwCategory.ENCLOSURE -> if (level == VisualLevel.TRANSPARENT) edges(sc, x, y, z, w, d, h) else box(-w / 2, 0.0, -d / 2, w / 2, h, d / 2, CASE)
            else -> { // complete units: a case, with the board inside when see-through
                if (level == VisualLevel.TRANSPARENT || level == VisualLevel.EXPLODED) {
                    box(-w * 0.4, 0.004, -d * 0.4, w * 0.4, 0.0056, d * 0.4, BOARD)
                    box(-w * 0.2, 0.0056, -d * 0.2, w * 0.2, 0.0056 + h * 0.2, d * 0.2, CHIP)
                    if (level == VisualLevel.TRANSPARENT) edges(sc, x, y, z, w, d, h) else box(-w / 2, h + 0.02, -d / 2, w / 2, h * 1.1 + 0.02, d / 2, CASE)
                } else box(-w / 2, 0.0, -d / 2, w / 2, h, d / 2, CASE)
                if (level == VisualLevel.DEPLOYED) deployed(sc, x, y, z, w, d, h)
            }
        }
    }

    private fun enclosure(sc: PartScene, x: Double, y: Double, z: Double, w: Double, d: Double, h: Double, solid: Boolean) {
        val m = 0.006
        val (ew, ed, eh) = Triple(w + 2 * m, d + 2 * m, h + 2 * m)
        if (solid) sc.addBox(doubleArrayOf(x - ew / 2, y - m, z - ed / 2), doubleArrayOf(x + ew / 2, y - m + eh, z + ed / 2), CASE)
        else edges(sc, x, y - m, z, ew, ed, eh)
    }

    /** A box drawn as its twelve edges, for a see-through case. */
    fun edges(sc: PartScene, x: Double, y: Double, z: Double, w: Double, d: Double, h: Double) {
        val t = max(0.0008, minOf(w, d, h) * 0.02)
        val xs = listOf(-w / 2, w / 2 - t); val zs = listOf(-d / 2, d / 2 - t); val ys = listOf(0.0, h - t)
        for (a in xs) for (b in zs) sc.addBox(doubleArrayOf(x + a, y, z + b), doubleArrayOf(x + a + t, y + h, z + b + t), EDGE)
        for (a in ys) for (b in zs) sc.addBox(doubleArrayOf(x - w / 2, y + a, z + b), doubleArrayOf(x + w / 2, y + a + t, z + b + t), EDGE)
        for (a in xs) for (b in ys) sc.addBox(doubleArrayOf(x + a, y + b, z - d / 2), doubleArrayOf(x + a + t, y + b + t, z + d / 2), EDGE)
    }

    /** A short pole section behind the unit and a stub antenna on top: enough to read as installed, at true scale. */
    private fun deployed(sc: PartScene, x: Double, y: Double, z: Double, w: Double, d: Double, h: Double) {
        val r = 0.02
        sc.addBox(doubleArrayOf(x - r, y - 0.3, z - d / 2 - 0.012 - 2 * r), doubleArrayOf(x + r, y + h + 0.3, z - d / 2 - 0.012), POLE)
        sc.addBox(doubleArrayOf(x - 0.003, y + h + 0.006, z - 0.003), doubleArrayOf(x + 0.003, y + h + 0.006 + 0.12, z + 0.003), BLACK)
    }
}
