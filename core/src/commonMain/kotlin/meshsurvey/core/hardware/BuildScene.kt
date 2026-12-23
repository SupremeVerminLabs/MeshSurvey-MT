package meshsurvey.core.hardware

import kotlin.math.max

/**
 * A build drawn at real size. [Layout.BENCH] lays every part out side by side, which is the honest view for comparing sizes;
 * [Layout.ASSEMBLED] puts boards and batteries in the case, the antenna on top and the panel above it, as a rough picture
 * of the finished node (positions are a guess, not a fit check). Parts with a pack model at the chosen level use it.
 */
object BuildScene {
    enum class Layout(val label: String) { BENCH("Side by side"), ASSEMBLED("Put together") }

    /**
     * Loaded models by catalog id (for the chosen level), with how to place them. [mounts] gives, by catalog id, a module's
     * child-to-base transform per slot (row by row, metres) from a catalog pack, so slotted modules sit on their base.
     */
    class Models(val byId: Map<String, Pair<GlbModel, HwAsset>>, val mounts: Map<String, Map<String, DoubleArray>> = emptyMap())

    private const val GAP = 0.012

    fun scene(b: NodeBuild, cat: HardwareCatalog, level: VisualLevel, layout: Layout, models: Models = Models(emptyMap())): PartScene {
        val parts = b.lines.flatMap { l -> cat[l.itemId]?.let { i -> List(l.qty.coerceAtMost(12)) { i to l } } ?: emptyList() }
        return if (layout == Layout.BENCH) bench(parts, level, models) else assembled(parts, level, models)
    }

    private fun addPart(sc: PartScene, item: HwItem, level: VisualLevel, models: Models, x: Double, y: Double, z: Double, lying: Boolean = false) {
        val m = models.byId[item.id]
        if (m != null) {
            val o = m.second.offsetMm
            sc.add(m.first, m.second.scaleToMeters, (m.second.rotationDeg?.getOrNull(1) ?: 0.0).toInt(),
                doubleArrayOf(x + (o?.get(0) ?: 0.0) / 1000, y + (o?.get(1) ?: 0.0) / 1000, z + (o?.get(2) ?: 0.0) / 1000))
            return
        }
        if (lying && item.category == HwCategory.FEEDLINE) { // a coil on the bench
            HwVisuals.edges(sc, x, y, z, 0.06, 0.06, 0.008)
            return
        }
        if (lying && (item.category == HwCategory.ANTENNA)) {
            val s = HwVisuals.drawSizeMm(item).map { it / 1000 }
            sc.addBox(doubleArrayOf(x - s[2] / 2, y, z - s[0] / 4), doubleArrayOf(x + s[2] / 2, y + s[0] / 2, z + s[0] / 4), HwVisuals.BLACK)
            return
        }
        HwVisuals.addPlaceholder(sc, item, level, x, y, z)
    }

    /** Footprint used for laying parts out, in metres (along X, along Z). Antennas and cables lie down on the bench. */
    private fun footprint(i: HwItem, lying: Boolean): Pair<Double, Double> {
        val s = HwVisuals.drawSizeMm(i).map { it / 1000 }
        return when {
            lying && i.category == HwCategory.ANTENNA -> s[2] to s[0]
            lying && i.category == HwCategory.FEEDLINE -> 0.06 to 0.06
            else -> s[0] to s[1]
        }
    }

    private fun bench(parts: List<Pair<HwItem, BuildLine>>, level: VisualLevel, models: Models): PartScene = PartScene().apply {
        // Rows of up to about 40 cm, biggest parts first so the row heights stay tidy.
        val sorted = parts.sortedWith(compareBy<Pair<HwItem, BuildLine>> { it.first.category == HwCategory.ANTENNA }
            .thenByDescending { (i, _) -> footprint(i, true).let { it.first * it.second } })
        var x = 0.0; var z = 0.0; var rowDepth = 0.0
        for ((i, _) in sorted) {
            val (w, d) = footprint(i, true)
            if (x > 0 && x + w > 0.4) { x = 0.0; z += rowDepth + GAP; rowDepth = 0.0 }
            addPart(this, i, if (level == VisualLevel.DEPLOYED) VisualLevel.POPULATED else level, models, x + w / 2, 0.0, z + d / 2, lying = true)
            x += w + GAP; rowDepth = max(rowDepth, d)
        }
    }

    private fun assembled(parts: List<Pair<HwItem, BuildLine>>, level: VisualLevel, models: Models): PartScene = PartScene().apply {
        val inside = setOf(HwCategory.BASEBOARD, HwCategory.CORE, HwCategory.MODULE, HwCategory.DEVICE, HwCategory.DEV_BOARD,
            HwCategory.TRANSCEIVER, HwCategory.CUSTOM, HwCategory.BATTERY, HwCategory.CHARGER, HwCategory.CONNECTOR)
        // A base with a model plus modules that have a transform for their slot are drawn as one board stack.
        val baseLine = parts.firstOrNull { (i, _) -> i.category == HwCategory.BASEBOARD && models.byId[i.id] != null }
        val stacked = if (baseLine == null) emptyList() else parts.filter { (i, l) -> l.slot != null && models.byId[i.id] != null &&
            models.mounts[i.id]?.containsKey(l.slot) == true }.distinctBy { it.second.slot }
        val inner = parts.filter { it.first.category in inside } - stacked.toSet()
        val box = parts.firstOrNull { it.first.category == HwCategory.ENCLOSURE }?.first
        val units = parts.filter { it.first.category in setOf(HwCategory.SOLAR_REPEATER, HwCategory.HANDHELD) }
        val exploded = level == VisualLevel.EXPLODED
        val partLevel = when (level) { VisualLevel.ENCLOSED, VisualLevel.TRANSPARENT, VisualLevel.DEPLOYED -> VisualLevel.POPULATED; else -> level }
        // Inner parts side by side on the case floor.
        var x = 0.0; var widest = 0.0; var deepest = 0.0; var tallest = 0.0
        val placed = mutableListOf<Triple<HwItem, Double, Double>>()
        for ((i, _) in inner) {
            val s = HwVisuals.drawSizeMm(i).map { it / 1000 }
            placed += Triple(i, x + s[0] / 2, s[1]); x += s[0] + GAP / 2
            deepest = max(deepest, s[1]); tallest = max(tallest, s[2])
        }
        widest = max(0.0, x - GAP / 2)
        val bs = box?.let { HwVisuals.drawSizeMm(it).map { v -> v / 1000 } }
        val caseW = bs?.get(0) ?: (widest + 0.012); val caseD = bs?.get(1) ?: (deepest + 0.012); val caseH = bs?.get(2) ?: (tallest + 0.012)
        val floor = 0.004
        placed.forEachIndexed { k, (i, cx, _) ->
            val lift = if (exploded) (k + 1) * 0.02 else 0.0
            addPart(this, i, partLevel, models, cx - widest / 2, floor + lift, 0.0)
            if (baseLine != null && i == baseLine.first) for ((mi, ml) in stacked) {
                val m = models.mounts.getValue(mi.id).getValue(ml.slot!!).copyOf()
                val model = models.byId.getValue(mi.id)
                val apart = if (exploded) (if (ml.slot == "C" || ml.slot == "D") -0.012 else 0.012) else 0.0
                m[3] += cx - widest / 2; m[7] += floor + lift + apart
                addTransformed(model.first, model.second.scaleToMeters, m)
            }
        }
        var top = caseH
        units.forEachIndexed { k, (u, _) ->
            val s = HwVisuals.drawSizeMm(u).map { it / 1000 }
            addPart(this, u, level, models, caseW / 2 + GAP + s[0] / 2 + k * (s[0] + GAP), 0.0, 0.0)
        }
        if (box != null || level == VisualLevel.ENCLOSED || level == VisualLevel.TRANSPARENT || level == VisualLevel.DEPLOYED) {
            val lift = if (exploded) (placed.size + 2) * 0.02 else 0.0
            when {
                level == VisualLevel.TRANSPARENT || exploded -> HwVisuals.edges(this, 0.0, lift, 0.0, caseW, caseD, caseH)
                else -> addBox(doubleArrayOf(-caseW / 2, lift, -caseD / 2), doubleArrayOf(caseW / 2, lift + caseH, caseD / 2), HwVisuals.CASE)
            }
            top = caseH + lift
        }
        // Cable runs up from the case to the antenna (at most 1 m drawn), antenna above it.
        val cable = parts.firstOrNull { it.first.feedline != null }
        val cableUp = cable?.let { (i, l) -> minOf(1.0, (l.metres ?: i.feedline?.metres ?: 0.3)) } ?: 0.0
        if (cable != null) addBox(doubleArrayOf(caseW / 2 - 0.006, top, -0.003), doubleArrayOf(caseW / 2, top + cableUp, 0.003), HwVisuals.BLACK)
        parts.firstOrNull { it.first.category == HwCategory.ANTENNA }?.let { (a, _) ->
            addPart(this, a, partLevel, models, caseW / 2 - 0.003, top + cableUp + if (exploded) 0.02 else 0.0, 0.0)
        }
        // Panels flat above the case, then mounts and the pole behind it.
        var panelY = top + 0.03 + if (exploded) 0.04 else 0.0
        for ((p, _) in parts.filter { it.first.category == HwCategory.SOLAR_PANEL }) {
            addPart(this, p, partLevel, models, -caseW / 4, panelY, 0.0)
            panelY += HwVisuals.drawSizeMm(p)[2] / 1000 + 0.01
        }
        val mounts = parts.filter { it.first.category == HwCategory.MOUNT }
        mounts.forEachIndexed { k, (m, _) -> addPart(this, m, partLevel, models, -caseW / 2 + k * 0.07, caseH / 2, -caseD / 2 - 0.03) }
        if (level == VisualLevel.DEPLOYED) addBox(doubleArrayOf(-0.02, -0.4, -caseD / 2 - 0.09), doubleArrayOf(0.02, top + cableUp + 0.4, -caseD / 2 - 0.05), HwVisuals.POLE)
    }
}
