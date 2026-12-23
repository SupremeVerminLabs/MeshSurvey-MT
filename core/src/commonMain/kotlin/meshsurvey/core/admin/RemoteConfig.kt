package meshsurvey.core.admin

import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f

/**
 * Settings that can be changed on a remote Meshtastic node. Each one is a single number in one config section the node
 * already sent this session; a change patches only that number in the section's own bytes, so every setting this app
 * does not show stays exactly as the node had it (a section sent with only the changed field would reset the rest).
 * Every value is picked from a fixed list, so nothing out of range can be sent.
 */
enum class RemoteField(val section: Int, val part: InfoPart, val num: Int, val label: String) {
    ROLE(MeshProto.CONFIG_DEVICE, InfoPart.DEVICE, 1, "Role"),
    REBROADCAST(MeshProto.CONFIG_DEVICE, InfoPart.DEVICE, 6, "Rebroadcast"),
    NODE_INFO_S(MeshProto.CONFIG_DEVICE, InfoPart.DEVICE, 7, "Node info every"),
    POSITION_S(MeshProto.CONFIG_POSITION, InfoPart.POSITION, 1, "Position every"),
    SMART_POSITION(MeshProto.CONFIG_POSITION, InfoPart.POSITION, 2, "Smart position"),
    GPS_MODE(MeshProto.CONFIG_POSITION, InfoPart.POSITION, 13, "GPS"),
    HOP_LIMIT(MeshProto.CONFIG_LORA, InfoPart.RADIO, 8, "Hop limit"),
    TX_POWER(MeshProto.CONFIG_LORA, InfoPart.RADIO, 10, "TX power"),
    PRESET(MeshProto.CONFIG_LORA, InfoPart.RADIO, 2, "Preset");
}

/** One change: [field] from the value the node reported to [to]. */
data class RemoteEdit(val field: RemoteField, val from: Long, val to: Long)

object RemoteConfig {
    /** Sent in this order: LoRa last, because a radio change restarts the node. */
    val SECTION_ORDER = listOf(MeshProto.CONFIG_DEVICE, MeshProto.CONFIG_POSITION, MeshProto.CONFIG_LORA)

    private val ROLES = listOf(0L, 1L, 8L, 12L, 2L, 11L, 5L, 6L)          // client, mute, hidden, base, router, router late, tracker, sensor
    private val PRESETS = listOf(0L, 7L, 1L, 3L, 4L, 5L, 6L, 8L)          // long fast, long moderate, long slow, medium slow/fast, short slow/fast/turbo
    private val REBROADCAST_NAMES = listOf("all", "all, skip decoding", "local only", "known only", "none", "core port numbers only")

    fun choices(f: RemoteField): List<Long> = when (f) {
        RemoteField.ROLE -> ROLES
        RemoteField.REBROADCAST -> (0L..5L).toList()
        RemoteField.NODE_INFO_S -> listOf(0L, 3_600L, 10_800L, 21_600L, 43_200L, 86_400L)
        RemoteField.POSITION_S -> listOf(0L, 60L, 300L, 900L, 1_800L, 3_600L, 21_600L, 43_200L)
        RemoteField.SMART_POSITION -> listOf(0L, 1L)
        RemoteField.GPS_MODE -> listOf(0L, 1L, 2L)
        RemoteField.HOP_LIMIT -> (1L..7L).toList()
        RemoteField.TX_POWER -> listOf(0L, 1L, 5L, 10L, 14L, 17L, 20L, 22L, 27L, 30L)
        RemoteField.PRESET -> PRESETS
    }

    /** The value as people read it. */
    fun show(f: RemoteField, v: Long): String = when (f) {
        RemoteField.ROLE -> MeshEnums.role(v.toInt())
        RemoteField.REBROADCAST -> REBROADCAST_NAMES.getOrElse(v.toInt()) { "mode $v" }
        RemoteField.NODE_INFO_S -> if (v == 0L) "default (3 h)" else duration(v)
        RemoteField.POSITION_S -> if (v == 0L) "default (15 min)" else duration(v)
        RemoteField.SMART_POSITION -> if (v != 0L) "on" else "off"
        RemoteField.GPS_MODE -> listOf("disabled", "enabled", "not present").getOrElse(v.toInt()) { "mode $v" }
        RemoteField.HOP_LIMIT -> "$v"
        RemoteField.TX_POWER -> if (v == 0L) "default for the region" else "$v dBm"
        RemoteField.PRESET -> MeshEnums.preset(v.toInt())
    }

    private fun duration(s: Long) = when {
        s % 3_600L == 0L -> "${s / 3_600} h"
        s % 60L == 0L -> "${s / 60} min"
        else -> "$s s"
    }

    /** What could go wrong with this change, in plain words; null when nothing special. */
    fun warning(e: RemoteEdit): String? = when (e.field) {
        RemoteField.PRESET -> "The node will only hear radios on ${show(e.field, e.to)}. If your radio and the mesh around it are not on " +
            "that preset too, you lose the node until someone changes it back in person."
        RemoteField.ROLE -> when (e.to) {
            2L, 11L -> "Router roles rebroadcast everything they hear and use more airtime. Only for nodes in a high, clear spot."
            1L -> "A muted client never rebroadcasts other nodes' packets."
            8L -> "A hidden client sends only what it must, so it drops off maps and node lists."
            else -> null
        }
        RemoteField.REBROADCAST -> if (e.to == 4L) "With rebroadcast none, the node repeats nothing for the mesh." else null
        RemoteField.HOP_LIMIT -> if (e.to > 3) "More hops means every packet from this node uses more airtime across the mesh." else null
        RemoteField.TX_POWER -> if (e.to > 20) "The node's firmware caps power at your region's legal limit and its board's maximum." else null
        RemoteField.GPS_MODE -> if (e.to == 0L) "With GPS disabled the node sends no position unless it has a fixed one." else null
        else -> null
    }

    /** Changes that can leave the node unreachable get an extra line in the confirmation. */
    fun risky(e: RemoteEdit) = e.field == RemoteField.PRESET

    /** The value of [f] in a section's bytes (proto3: absent = 0). */
    fun current(f: RemoteField, raw: ByteArray): Long = Wire.parse(raw).f(f.num)?.raw ?: 0L

    /** Why this set of changes cannot be sent, or null. [raw] holds the bytes of each section the node sent. */
    fun check(edits: List<RemoteEdit>, raw: Map<Int, ByteArray>): String? {
        if (edits.isEmpty()) return "Nothing to change"
        if (edits.map { it.field }.toSet().size != edits.size) return "Each setting can be changed once per send"
        for (e in edits) {
            val r = raw[e.field.section] ?: return "Read the node's ${e.field.part.label.lowercase()} first"
            if (e.to !in choices(e.field)) return "${e.field.label}: ${e.to} is not one of the values offered"
            if (current(e.field, r) != e.from) return "${e.field.label} changed on the node since you read it. Read again first"
            if (e.from == e.to) return "${e.field.label} is already ${show(e.field, e.to)}"
            if (e.field == RemoteField.PRESET && Wire.parse(r).f(1)?.bool != true)
                return "The node uses custom radio settings, not a preset. Change those in the Meshtastic app"
            if (e.field == RemoteField.PRESET) {
                // the same fit check as a local preset change (ConfigEditor, PresetManager): a preset wider than the node's band
                // makes its firmware fall back to another preset nobody expects, and the node is lost (review S6)
                val region = Wire.parse(r).f(7)?.int?.let { meshsurvey.core.radio.Regions.table[it] }
                    ?: return "The node's region is unset or unknown to this app, so its preset is not changed remotely"
                val p = meshsurvey.core.radio.Presets.params(e.to.toInt()) ?: return "${show(e.field, e.to)} parameters are not verified; not offered"
                if ((region.endMhz - region.startMhz) < p.bandwidthKHz / 1000.0)
                    return "${show(e.field, e.to)} (${p.bandwidthKHz.toInt()} kHz) does not fit region ${region.name}; the node would fall back to another preset"
            }
        }
        return null
    }

    /** One set_config payload per section, in [SECTION_ORDER], each carrying the node's session key. */
    fun payloads(edits: List<RemoteEdit>, raw: Map<Int, ByteArray>, passkey: ByteArray): List<Pair<Int, ByteArray>> =
        SECTION_ORDER.mapNotNull { sec ->
            val mine = edits.filter { it.field.section == sec }
            if (mine.isEmpty()) null
            else sec to MeshProto.adminSetConfigRemote(sec, Wire.patchVarints(raw.getValue(sec), mine.associate { it.field.num to it.to }), passkey)
        }

    /** After a re-read: which of the expected changes the node now reports, and which it does not. */
    fun verify(expected: List<RemoteEdit>, section: Int, raw: ByteArray): Pair<List<RemoteEdit>, List<RemoteEdit>> =
        expected.filter { it.field.section == section }.partition { current(it.field, raw) == it.to }
}
