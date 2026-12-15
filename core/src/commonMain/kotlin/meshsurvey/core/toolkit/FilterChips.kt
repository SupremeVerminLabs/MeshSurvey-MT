package meshsurvey.core.toolkit

import meshsurvey.core.map.MapFilter
import meshsurvey.core.map.TimeRange
import meshsurvey.core.proto.MeshEnums

/**
 * Field Edition map: every active filter as a chip that names it in words and removes only itself, plus Reset for all of them.
 * Only filter fields count (the ones [MapFilter.withFiltersCleared] clears); layers and display choices are not filters.
 */
object FilterChips {
    enum class Key { RANGE, PRESET, SIGNAL, ACCURACY, MINE, RECEIVER, PROTOCOL, NODES }

    data class Chip(val key: Key, val label: String)

    fun chips(f: MapFilter, radioName: (Long) -> String = MeshEnums::nodeId): List<Chip> = buildList {
        f.receiverNode?.let { add(Chip(Key.RECEIVER, "Radio ${radioName(it)}")) }
        f.protocol?.let { add(Chip(Key.PROTOCOL, if (it == "meshcore") "MeshCore only" else "Meshtastic only")) }
        if (f.range != TimeRange.ALL) add(Chip(Key.RANGE, "Last ${f.range.label}"))
        f.preset?.let { add(Chip(Key.PRESET, "Preset $it")) }
        f.minSnr?.let { add(Chip(Key.SIGNAL, "SNR ≥ ${fmt(it)} dB")) }
        f.maxAccuracyM?.let { add(Chip(Key.ACCURACY, "GPS within ${fmt(it)} m")) }
        if (f.onlyMyDevices) add(Chip(Key.MINE, "My devices only"))
        f.heardGroups?.let { g -> add(Chip(Key.NODES, if (g.size == 1) "1 node" else "${g.size} nodes")) }
    }

    fun remove(f: MapFilter, key: Key): MapFilter = when (key) {
        Key.RANGE -> f.copy(range = TimeRange.ALL)
        Key.PRESET -> f.copy(preset = null)
        Key.SIGNAL -> f.copy(minSnr = null)
        Key.ACCURACY -> f.copy(maxAccuracyM = null)
        Key.MINE -> f.copy(onlyMyDevices = false)
        Key.RECEIVER -> f.copy(receiverNode = null)
        Key.PROTOCOL -> f.copy(protocol = null)
        Key.NODES -> f.copy(heardGroups = null)
    }

    private fun fmt(v: Double) = if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
}
