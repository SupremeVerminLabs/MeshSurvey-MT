package meshsurvey.core.hardware

/** A part as loaded for the builder: its model and its sidecar. */
class BuilderPart(val model: GlbModel, val sidecar: PartSidecar) {
    val sku get() = sidecar.sku
}

/**
 * Modules on a base, using the base sidecar's per-slot transforms (schema 2). A module goes only in a slot its own sidecar
 * allows and the base has a transform for; one module per slot. Placement is a visual estimate (the sidecars mark every
 * transform as unverified), never a collision or fit check.
 */
object Assembly {
    class Problem(val sku: String, val slot: String, val reason: String)

    /** Slots [module] may go in on [base]: allowed by the module, present on the base, with a transform. */
    fun usableSlots(base: PartSidecar, module: PartSidecar): List<String> {
        val allowed = module.allowedSlots ?: return emptyList()
        if (module.baseSku != null && module.baseSku != base.sku) return emptyList()
        return allowed.filter { base.slots[it]?.moduleToBase != null }
    }

    /** Why [module] can't go in [slot] on [base] given what is already [taken] (slot -> sku); null when it can. */
    fun refuse(base: PartSidecar, module: PartSidecar, slot: String, taken: Map<String, String>): String? {
        val s = base.slots[slot] ?: return "${base.sku} has no slot $slot"
        if (module.baseSku != null && module.baseSku != base.sku) return "${module.sku} is described for ${module.baseSku}, not ${base.sku}"
        val allowed = module.allowedSlots ?: return "${module.sku}'s allowed slots haven't been reviewed yet"
        if (slot !in allowed) return "${module.sku} isn't allowed in slot $slot"
        if (s.moduleToBase == null) return "Slot $slot has no supported mate in this pack yet"
        taken[slot]?.let { if (it != module.sku) return "Slot $slot is already taken by $it" }
        return null
    }

    /** First usable slot for each module in order, skipping slots already used. Modules with no free slot are left out. */
    fun autoPlace(base: PartSidecar, modules: List<PartSidecar>): Map<String, String> {
        val taken = LinkedHashMap<String, String>() // slot -> sku
        for (m in modules) usableSlots(base, m).firstOrNull { it !in taken }?.let { taken[it] = m.sku }
        return taken
    }

    /** The base at its own origin with each placed module moved by its slot's transform. [placed] maps slot -> module. */
    fun scene(base: BuilderPart, placed: Map<String, BuilderPart>): PartScene = PartScene().apply {
        add(base.model, base.sidecar.metersPerUnit)
        for ((slot, part) in placed) {
            val m = base.sidecar.slots[slot]?.moduleToBase ?: continue
            addTransformed(part.model, part.sidecar.metersPerUnit, m)
        }
    }

    /** Plain notes for the placement, for the preview and reports. */
    fun notes(base: PartSidecar, placed: Map<String, String>): List<String> = buildList {
        for ((slot, sku) in placed) {
            val s = base.slots[slot] ?: continue
            add("$sku in slot $slot (${s.side ?: "?"} side)${s.status?.let { ": $it" } ?: ""}")
        }
        add("Mount transforms come from the base sidecar and are estimates, not a mated drawing")
    }
}
