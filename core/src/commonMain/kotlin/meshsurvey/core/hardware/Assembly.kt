package meshsurvey.core.hardware

/** A part as loaded for the builder: its model and its sidecar. */
class BuilderPart(val model: GlbModel, val sidecar: PartSidecar) {
    val sku get() = sidecar.sku
}

/**
 * Modules on a base, using the base sidecar's per-slot transforms (schema 2) or, for catalog packs, each module's own
 * transform for that slot. A module goes only in a slot its own sidecar
 * allows and the base has a transform for; one module per slot. Placement is a visual estimate (the sidecars mark every
 * transform as unverified), never a collision or fit check.
 */
object Assembly {
    /** Whether [base] carries its own per-module transforms (catalog packs from 14 on); then those alone decide fit. */
    private fun perBase(base: PartSidecar) = base.childMounts.isNotEmpty()

    /** [module]'s transform into [slot] of [base]: the base's own entry, else the module's (one-base packs), else the slot's. */
    fun mountOf(base: PartSidecar, module: PartSidecar, slot: String): DoubleArray? =
        if (perBase(base)) base.childMounts[module.sku]?.get(slot) else module.mounts[slot] ?: base.slots[slot]?.moduleToBase

    /** Slots [module] covers in [slot] on [base], always including [slot]: the base's own cover list, else the module's. */
    fun reserves(base: PartSidecar, module: PartSidecar, slot: String): List<String> =
        base.covers["$slot|${module.sku}"]?.let { listOf(slot) + (it - slot) } ?: module.reserves(slot)

    /** Who covers each slot: slot -> sku, from [placed] (anchor slot -> module), counting every slot a module reserves. */
    fun occupancy(base: PartSidecar, placed: Map<String, PartSidecar>): Map<String, String> = buildMap {
        for ((slot, m) in placed) for (r in reserves(base, m, slot)) put(r, m.sku)
    }

    /** Slots [module] may go in on [base] now and then (locked ones left out). */
    fun usableSlots(base: PartSidecar, module: PartSidecar): List<String> =
        (if (perBase(base)) base.childMounts[module.sku]?.keys?.toList() ?: emptyList() else module.allowedSlots ?: emptyList())
            .filter { fitReason(base, module, it) == null && base.locked["$it|${module.sku}"] == null }

    /** Why [module] can never go in [slot] on [base], whatever else is on the board; null when it can (or is only locked). */
    fun fitReason(base: PartSidecar, module: PartSidecar, slot: String): String? {
        val s = base.slots[slot] ?: return "${base.sku} has no slot $slot"
        if (perBase(base)) {
            if (base.childMounts[module.sku]?.containsKey(slot) != true) return "${module.sku} has no position in slot $slot on ${base.sku}"
        } else {
            if (module.baseSku != null && module.baseSku != base.sku) return "${module.sku} is described for ${module.baseSku}, not ${base.sku}"
            val allowed = module.allowedSlots ?: return "${module.sku}'s allowed slots haven't been reviewed yet"
            if (slot !in allowed) return "${module.sku} isn't allowed in slot $slot"
            if (s.moduleToBase == null && slot !in module.mounts) return "Slot $slot has no supported mate in this pack yet"
            if (s.slotType != null && module.slotType != null && s.slotType != module.slotType)
                return "Slot $slot takes a ${s.slotType} and ${module.sku} is a ${module.slotType}"
        }
        reserves(base, module, slot).firstOrNull { it !in base.slots }?.let { return "${module.sku} in $slot would also need slot $it, which ${base.sku} doesn't have" }
        return null
    }

    /** Why [module] can't go in [slot] now, given what is already [placed] (anchor slot -> module); null when it can. */
    fun refuse(base: PartSidecar, module: PartSidecar, slot: String, placed: Map<String, PartSidecar>): String? {
        fitReason(base, module, slot)?.let { return it }
        base.locked["$slot|${module.sku}"]?.let { return it }
        val others = occupancy(base, placed.filterValues { it.sku != module.sku })
        for (r in reserves(base, module, slot)) others[r]?.let { owner ->
            if (r != slot) return "${module.sku} in $slot also covers $r, which $owner is using"
            val anchor = placed.entries.firstOrNull { it.value.sku == owner }?.key
            return if (anchor != null && anchor != slot) "Slot $slot is covered by $owner in $anchor" else "Slot $slot is already taken by $owner"
        }
        return null
    }

    /**
     * Puts [module] in [slot], moving it if it was elsewhere and taking off any module whose slots it would cover. Returns
     * the new placement and the SKUs taken off. Throws when the slot can never take this module.
     */
    fun place(base: PartSidecar, module: PartSidecar, slot: String, placed: Map<String, PartSidecar>): Pair<Map<String, PartSidecar>, List<String>> {
        fitReason(base, module, slot)?.let { throw IllegalArgumentException(it) }
        val mine = reserves(base, module, slot).toSet()
        val rest = placed.filterValues { it.sku != module.sku }
        val bumped = rest.filter { (s, m) -> reserves(base, m, s).any { it in mine } }
        return (rest - bumped.keys + (slot to module)) to bumped.values.map { it.sku }
    }

    /** First usable free slot for each module in order. Modules with no free slot are left out. Result: anchor slot -> module. */
    fun autoPlace(base: PartSidecar, modules: List<PartSidecar>): Map<String, PartSidecar> {
        val placed = LinkedHashMap<String, PartSidecar>()
        for (m in modules) usableSlots(base, m).firstOrNull { refuse(base, m, it, placed) == null }?.let { placed[it] = m }
        return placed
    }

    /** What a slot picker shows for one module: whether it can go in the slot now and, if not, why. */
    class Choice(val module: PartSidecar, val reason: String?) { val fits: Boolean get() = reason == null }

    /**
     * Every module in [modules] that may ever go in [slot] on [base], each with why it can't go there now. The module already
     * in [slot] doesn't count against the others (picking one replaces it); a module that would cover a slot another placed
     * module is using, or a slot that another module already covers, is refused with the reason. Fitting ones come first.
     */
    fun choices(base: PartSidecar, modules: Collection<PartSidecar>, slot: String, placed: Map<String, PartSidecar>): List<Choice> {
        val others = placed - slot
        return modules.filter { !it.isBase && fitReason(base, it, slot) == null }
            .map { Choice(it, refuse(base, it, slot, others)) }
            .sortedWith(compareBy({ !it.fits }, { it.module.sku }))
    }

    /**
     * Where each slot of [base] is, in the base's metres: the middle of where [modules] sit in it (each module's box centre
     * moved by its own transform for the slot), else the base's own transform for the slot. Slots with neither are left out.
     */
    fun slotAnchors(base: PartSidecar, modules: Collection<PartSidecar>): Map<String, DoubleArray> = buildMap {
        for ((name, s) in base.slots) {
            val mm = base.markersMm[name]
            if (mm != null) { put(name, DoubleArray(3) { mm[it] / 1000.0 }); continue }
            val pts = modules.mapNotNull { m ->
                val tm = (if (perBase(base)) base.childMounts[m.sku]?.get(name) else m.mounts[name]) ?: return@mapNotNull null
                val c = m.boundsMm?.let { (lo, hi) -> DoubleArray(3) { (lo[it] + hi[it]) / 2000.0 } } ?: doubleArrayOf(0.0, 0.0, 0.0)
                DoubleArray(3) { r -> tm[r * 4] * c[0] + tm[r * 4 + 1] * c[1] + tm[r * 4 + 2] * c[2] + tm[r * 4 + 3] }
            }
            val at = if (pts.isNotEmpty()) DoubleArray(3) { i -> median(pts.map { it[i] }) }
                else s.moduleToBase?.let { m -> doubleArrayOf(m[3], m[7], m[11]) } ?: continue
            put(name, at)
        }
    }

    /**
     * The eight corners of [module]'s box where it would sit in [slot] on [base], in the base's metres: what the builder
     * hatches to show the space a module takes. Null when the module has no box or no transform for the slot.
     */
    fun footprint(base: PartSidecar, module: PartSidecar, slot: String): List<DoubleArray>? {
        val tm = mountOf(base, module, slot) ?: return null
        val (lo, hi) = module.boundsMm ?: return null
        return (0 until 8).map { i ->
            val c = doubleArrayOf(if (i and 1 == 0) lo[0] else hi[0], if (i and 2 == 0) lo[1] else hi[1], if (i and 4 == 0) lo[2] else hi[2]).map { it / 1000.0 }
            DoubleArray(3) { r -> tm[r * 4] * c[0] + tm[r * 4 + 1] * c[1] + tm[r * 4 + 2] * c[2] + tm[r * 4 + 3] }
        }
    }

    /** Who to name when [slot] can't be used now: the module anchored elsewhere that covers it, as anchor slot to module. */
    fun coverer(base: PartSidecar, slot: String, placed: Map<String, PartSidecar>): Pair<String, PartSidecar>? =
        placed.entries.firstOrNull { (s, m) -> s != slot && slot in reserves(base, m, s) }?.toPair()

    private fun median(v: List<Double>): Double = v.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

    /** The base at its own origin with each placed module moved by its slot's transform. [placed] maps slot -> module. */
    fun scene(base: BuilderPart, placed: Map<String, BuilderPart>): PartScene = PartScene().apply {
        add(base.model, base.sidecar.metersPerUnit)
        for ((slot, part) in placed) {
            if (slot !in base.sidecar.slots) continue
            val m = mountOf(base.sidecar, part.sidecar, slot) ?: continue
            addTransformed(part.model, part.sidecar.metersPerUnit, m)
        }
    }

    /**
     * Plain notes for the placement, for the preview and reports. Fit only: the pack's electrical and firmware review states
     * are passed on as they are, and nothing here says a build will work.
     */
    fun notes(base: PartSidecar, placed: Map<String, PartSidecar>): List<String> = buildList {
        for ((slot, m) in placed) {
            val s = base.slots[slot] ?: continue
            val extra = reserves(base, m, slot).filter { it != slot }
            val bus = m.placementBySlot[slot]?.interfaces?.takeIf { it.isNotEmpty() }
            add(buildString {
                append("${m.sku} in slot $slot (${s.side ?: "?"} side)")
                if (extra.isNotEmpty()) append(", also covering ${extra.joinToString(" and ")}")
                bus?.let { append(" · ${it.joinToString(" or ")}") }
                s.status?.let { append(": $it") }
            })
        }
        if (base.previewOnly) add("${base.sku} is for looking at only in this pack: every slot is locked until the board revision is checked")
        base.notes?.let { add("${base.sku}: $it") }
        add(if (perBase(base) || placed.values.any { it.mounts.isNotEmpty() }) "Mount transforms come from the pack and are estimates, not a mated drawing"
            else "Mount transforms come from the base sidecar and are estimates, not a mated drawing")
        val unchecked = placed.values.filter { it.validation["electrical"] != null || it.validation["firmware"] != null }
        if (unchecked.isNotEmpty()) add("Fit only: wiring, power and firmware support for these modules aren't checked by this preview")
    }
}
