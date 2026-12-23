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
    /** Who covers each slot: slot -> sku, from [placed] (anchor slot -> module), counting every slot a module reserves. */
    fun occupancy(placed: Map<String, PartSidecar>): Map<String, String> = buildMap {
        for ((slot, m) in placed) for (r in m.reserves(slot)) put(r, m.sku)
    }

    /** Slots [module] may go in on [base]: allowed by the module, present on the base with a transform, and the right kind. */
    fun usableSlots(base: PartSidecar, module: PartSidecar): List<String> =
        (module.allowedSlots ?: emptyList()).filter { fitReason(base, module, it) == null }

    /** Why [module] can never go in [slot] on [base], whatever else is on the board; null when it can. */
    fun fitReason(base: PartSidecar, module: PartSidecar, slot: String): String? {
        val s = base.slots[slot] ?: return "${base.sku} has no slot $slot"
        if (module.baseSku != null && module.baseSku != base.sku) return "${module.sku} is described for ${module.baseSku}, not ${base.sku}"
        val allowed = module.allowedSlots ?: return "${module.sku}'s allowed slots haven't been reviewed yet"
        if (slot !in allowed) return "${module.sku} isn't allowed in slot $slot"
        if (s.moduleToBase == null && slot !in module.mounts) return "Slot $slot has no supported mate in this pack yet"
        if (s.slotType != null && module.slotType != null && s.slotType != module.slotType)
            return "Slot $slot takes a ${s.slotType} and ${module.sku} is a ${module.slotType}"
        module.reserves(slot).firstOrNull { it !in base.slots }?.let { return "${module.sku} in $slot would also need slot $it, which ${base.sku} doesn't have" }
        return null
    }

    /** Why [module] can't go in [slot] now, given what is already [placed] (anchor slot -> module); null when it can. */
    fun refuse(base: PartSidecar, module: PartSidecar, slot: String, placed: Map<String, PartSidecar>): String? {
        fitReason(base, module, slot)?.let { return it }
        val others = occupancy(placed.filterValues { it.sku != module.sku })
        for (r in module.reserves(slot)) others[r]?.let { owner ->
            return if (r == slot) "Slot $slot is already taken by $owner" else "${module.sku} in $slot also covers $r, which $owner is using"
        }
        return null
    }

    /**
     * Puts [module] in [slot], moving it if it was elsewhere and taking off any module whose slots it would cover. Returns
     * the new placement and the SKUs taken off. Throws when the slot can never take this module.
     */
    fun place(base: PartSidecar, module: PartSidecar, slot: String, placed: Map<String, PartSidecar>): Pair<Map<String, PartSidecar>, List<String>> {
        fitReason(base, module, slot)?.let { throw IllegalArgumentException(it) }
        val mine = module.reserves(slot).toSet()
        val rest = placed.filterValues { it.sku != module.sku }
        val bumped = rest.filter { (s, m) -> m.reserves(s).any { it in mine } }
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
            val pts = modules.mapNotNull { m ->
                val tm = m.mounts[name] ?: return@mapNotNull null
                val c = m.boundsMm?.let { (lo, hi) -> DoubleArray(3) { (lo[it] + hi[it]) / 2000.0 } } ?: doubleArrayOf(0.0, 0.0, 0.0)
                DoubleArray(3) { r -> tm[r * 4] * c[0] + tm[r * 4 + 1] * c[1] + tm[r * 4 + 2] * c[2] + tm[r * 4 + 3] }
            }
            val at = if (pts.isNotEmpty()) DoubleArray(3) { i -> median(pts.map { it[i] }) }
                else s.moduleToBase?.let { m -> doubleArrayOf(m[3], m[7], m[11]) } ?: continue
            put(name, at)
        }
    }

    private fun median(v: List<Double>): Double = v.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

    /** The base at its own origin with each placed module moved by its slot's transform. [placed] maps slot -> module. */
    fun scene(base: BuilderPart, placed: Map<String, BuilderPart>): PartScene = PartScene().apply {
        add(base.model, base.sidecar.metersPerUnit)
        for ((slot, part) in placed) {
            if (slot !in base.sidecar.slots) continue
            val m = part.sidecar.mounts[slot] ?: base.sidecar.slots[slot]?.moduleToBase ?: continue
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
            val extra = m.reserves(slot).filter { it != slot }
            val bus = m.placementBySlot[slot]?.interfaces?.takeIf { it.isNotEmpty() }
            add(buildString {
                append("${m.sku} in slot $slot (${s.side ?: "?"} side)")
                if (extra.isNotEmpty()) append(", also covering ${extra.joinToString(" and ")}")
                bus?.let { append(" · ${it.joinToString(" or ")}") }
                s.status?.let { append(": $it") }
            })
        }
        add(if (placed.values.any { it.mounts.isNotEmpty() }) "Mount transforms come from the pack and are estimates, not a mated drawing"
            else "Mount transforms come from the base sidecar and are estimates, not a mated drawing")
        val unchecked = placed.values.filter { it.validation["electrical"] != null || it.validation["firmware"] != null }
        if (unchecked.isNotEmpty()) add("Fit only: wiring, power and firmware support for these modules aren't checked by this preview")
    }
}
