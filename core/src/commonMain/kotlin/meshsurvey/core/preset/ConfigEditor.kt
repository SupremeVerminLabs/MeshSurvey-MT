package meshsurvey.core.preset

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.FrequencyCalc
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.Presets
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioInfo
import meshsurvey.core.radio.RadioState
import meshsurvey.core.radio.Regions
import meshsurvey.core.util.Clock
import meshsurvey.core.util.hexToBytes
import meshsurvey.core.util.toHex

/** The three config sections the editor works with, as exact bytes from the radio. */
data class RadioConfigSnapshot(
    val nodeNum: Long, val savedMs: Long, val firmware: String?,
    val lora: ByteArray, val device: ByteArray?, val position: ByteArray?,
) {
    fun section(s: Int): ByteArray? = when (s) { MeshProto.CONFIG_LORA -> lora; MeshProto.CONFIG_DEVICE -> device; else -> position }
}

/** Desired values; null = leave unchanged. Only these fields are ever modified; every other byte of a section is kept. */
data class ConfigEdit(
    val preset: Int? = null, val region: Int? = null, val txPowerDbm: Int? = null, val hopLimit: Int? = null,
    val role: Int? = null, val positionBroadcastSecs: Int? = null, val smartPosition: Boolean? = null,
)

/** What a write would do, shown in full before anything is sent. [sections]: new bytes per changed section. */
data class ConfigPlan(
    val sections: Map<Int, ByteArray>,
    /** Per section: field number → expected value after the write (0 = absent), used to confirm the result. */
    val expected: Map<Int, Map<Int, Long>>,
    val changes: List<String>, val warnings: List<String>, val blockers: List<String>,
    val isRestore: Boolean = false,
    /** The radio's bytes each changed section was planned from; [ConfigEditor.apply] refuses if they changed since. */
    val base: Map<Int, ByteArray> = emptyMap(),
    /** The radio the plan was made for; [ConfigEditor.apply] refuses another radio with identical settings (review N3). */
    val nodeNum: Long? = null,
) {
    val canApply get() = blockers.isEmpty() && sections.isNotEmpty()
}

enum class ConfigWriteStatus(val label: String) {
    WRITING("Writing to the radio…"), CONFIRMED("Confirmed: the radio reports the new settings"),
    MISMATCH("The radio reports different settings than written"), UNCONFIRMED("Not confirmed: the radio did not report back in time"),
}

/**
 * A write in progress or done. Edits are confirmed field by field ([expected]); restores by exact section bytes ([exact]),
 * because a restore can touch text and float fields that a numeric comparison would not check properly.
 */
data class ConfigWrite(val nodeNum: Long, val startedMs: Long, val status: ConfigWriteStatus, val note: String?, val isRestore: Boolean,
                       val expected: Map<Int, Map<Int, Long>>, val exact: Map<Int, ByteArray> = emptyMap())

/**
 * Local radio settings editor (LoRa preset/region/power/hops, device role, position broadcast) with one saved copy per
 * radio. Rules, same as [PresetManager]:
 *  - Nothing is sent without [apply] of a [ConfigPlan] the user reviewed.
 *  - Only the listed fields are changed (varint patch); every other byte of each section is kept.
 *  - Before the first write to a radio that has no saved copy, its current settings are saved, so "Restore last save"
 *    always has something to go back to. "Restore last save" writes the saved bytes back exactly.
 *  - All changed sections go in one edit transaction (begin, set…, commit): one save and one reboot.
 *  - The result is confirmed by re-reading the radio; unconfirmed or different results are shown, never assumed.
 */
class ConfigEditor(
    private val radio: RadioClient,
    private val clock: Clock,
    private val getMeta: (String) -> String?,
    private val setMeta: (String, String) -> Unit,
    /** Reasons not to touch the radio right now (RX-only, a test preset open, a test running); null = fine. */
    private val blocker: () -> String?,
) {
    companion object {
        const val CONFIRM_TIMEOUT_MS = 180_000L
        const val REFRESH_AFTER_MS = 10_000L
        const val FORMAT = "meshsurvey.radio-config-save"

        // LoRaConfig (config.proto)
        const val LORA_USE_PRESET = 1; const val LORA_PRESET = 2; const val LORA_REGION = 7; const val LORA_HOPS = 8
        const val LORA_TX_POWER = 10
        // DeviceConfig.role = 1; PositionConfig.position_broadcast_secs = 1, position_broadcast_smart_enabled = 2
        const val DEVICE_ROLE = 1
        /** DeviceConfig.is_managed = 9: the firmware ignores admin commands from apps (checked against the published config.proto). */
        const val DEVICE_IS_MANAGED = 9
        const val MANAGED_REASON = "This radio is in managed mode (set by a mesh administrator): it ignores settings changes from apps, " +
            "so nothing would take effect. Use the administrator's tools, or turn managed mode off first."
        fun isManaged(i: RadioInfo) = field(i.deviceRaw, DEVICE_IS_MANAGED) != 0L
        const val POS_BROADCAST_SECS = 1; const val POS_SMART = 2

        /** Roles offered (values checked against the published DeviceConfig.Role enum). Others are shown but kept as they are. */
        val ROLES = linkedMapOf(0 to "CLIENT", 1 to "CLIENT_MUTE", 8 to "CLIENT_HIDDEN", 5 to "TRACKER", 6 to "SENSOR", 2 to "ROUTER")
        val ROLE_NAMES = mapOf(0 to "CLIENT", 1 to "CLIENT_MUTE", 2 to "ROUTER", 3 to "ROUTER_CLIENT", 4 to "REPEATER", 5 to "TRACKER",
            6 to "SENSOR", 7 to "TAK", 8 to "CLIENT_HIDDEN", 9 to "LOST_AND_FOUND", 10 to "TAK_TRACKER")
        fun roleName(v: Int) = ROLE_NAMES[v] ?: "role $v"

        /** Position broadcast intervals offered (0 = firmware default, 15 min). */
        val POSITION_INTERVALS = listOf(0, 300, 900, 1800, 3600, 7200, 21600, 43200)
        fun intervalLabel(s: Int) = when { s == 0 -> "default (15 min)"; s < 3600 -> "${s / 60} min"; else -> "${s / 3600} h" }

        private fun key(node: Long) = "radio_config_save:$node"

        fun encode(s: RadioConfigSnapshot): String = buildJsonObject {
            put("format", FORMAT); put("version", 1); put("node_num", s.nodeNum); put("saved_ms", s.savedMs)
            s.firmware?.let { put("firmware", it) }
            put("lora_hex", s.lora.toHex()); s.device?.let { put("device_hex", it.toHex()) }; s.position?.let { put("position_hex", it.toHex()) }
        }.toString()

        fun decode(text: String): RadioConfigSnapshot? = try {
            val o = Json.parseToJsonElement(text).jsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun l(k: String) = (o[k] as? JsonPrimitive)?.longOrNull
            if (s("format") != FORMAT) null else RadioConfigSnapshot(l("node_num")!!, l("saved_ms")!!, s("firmware"),
                s("lora_hex")!!.hexToBytes()!!, s("device_hex")?.hexToBytes(), s("position_hex")?.hexToBytes())
        } catch (_: Exception) { null }

        fun field(raw: ByteArray?, n: Int): Long = raw?.let { Wire.parse(it).f(n)?.raw } ?: 0L

        private val SECTION_NAMES = mapOf(MeshProto.CONFIG_LORA to "LoRa", MeshProto.CONFIG_DEVICE to "device", MeshProto.CONFIG_POSITION to "position")
        fun sectionName(s: Int) = SECTION_NAMES[s] ?: "section $s"
    }

    private val _write = MutableStateFlow<ConfigWrite?>(null)
    /** The last write to this radio and its confirmation status. */
    val write: StateFlow<ConfigWrite?> = _write
    private val _saved = MutableStateFlow<RadioConfigSnapshot?>(null)
    /** The saved copy for the connected radio (null = none yet). */
    val saved: StateFlow<RadioConfigSnapshot?> = _saved
    private var refreshAtMono: Long? = null

    /** Current settings of the connected radio, or null until all three sections have been received. */
    fun current(): RadioConfigSnapshot? {
        val i = radio.info
        val node = i.myNodeNum ?: return null
        val lora = i.loraRaw ?: return null
        return RadioConfigSnapshot(node, clock.wallMs(), i.firmware, lora, i.deviceRaw, i.positionRaw)
    }

    fun savedFor(node: Long?): RadioConfigSnapshot? = node?.let { n -> getMeta(key(n))?.let(::decode)?.takeIf { it.nodeNum == n } }

    /** Saves the radio's current settings as its "last save" (replacing the previous one). Returns an error or null. */
    fun save(): String? {
        val c = current() ?: return "The radio's settings have not been received yet"
        if (c.device == null || c.position == null) return "The radio did not send its device and position settings; only LoRa can be read"
        setMeta(key(c.nodeNum), encode(c))
        _saved.value = c
        return null
    }

    /** Builds a plan from [e]. Validation mirrors the preset tests: refuse anything ambiguous or outside what is verified. */
    fun plan(e: ConfigEdit): ConfigPlan {
        val i = radio.info
        val blockers = ArrayList<String>(); val warnings = ArrayList<String>(); val changes = ArrayList<String>()
        commonBlockers(i, blockers)
        val lora = i.loraRaw
        val sections = LinkedHashMap<Int, ByteArray>(); val expected = LinkedHashMap<Int, Map<Int, Long>>()

        // ---- LoRa
        val loraPatch = LinkedHashMap<Int, Long>()
        val newRegion = e.region?.takeIf { it != (i.regionCode ?: 0) }
        val newPreset = e.preset?.takeIf { !(i.usePreset == true && it == i.modemPreset) }
        if (newPreset != null || newRegion != null || e.txPowerDbm != null || e.hopLimit != null) {
            if (lora == null) blockers += "The radio's LoRa settings have not been received"
        }
        val regionCode = newRegion ?: i.regionCode ?: 0
        val region = Regions.table[regionCode]
        if (newRegion != null) {
            if (region == null) blockers += "Region code $newRegion is not in this app's verified table"
            else {
                loraPatch[LORA_REGION] = newRegion.toLong()
                changes += "Region: ${i.region ?: "UNSET"} → ${region.name}"
                warnings += "Use only the region for the country you are in: the region sets which frequencies and power the radio may use."
            }
        }
        if (newPreset != null) {
            val p = Presets.params(newPreset)
            when {
                p == null -> blockers += "${MeshEnums.preset(newPreset)} parameters are not verified; not offered"
                i.usePreset != true -> blockers += "The radio uses a custom LoRa configuration (bandwidth/spreading factor set by hand). " +
                    "Choosing a preset would replace it; change it in the official app if intended"
                (i.overrideFrequencyMhz ?: 0.0) > 0 -> blockers += "The radio uses a frequency override (${i.overrideFrequencyMhz} MHz); a preset change " +
                    "around a fixed frequency may leave the band"
                else -> {
                    loraPatch[LORA_USE_PRESET] = 1; loraPatch[LORA_PRESET] = newPreset.toLong()
                    changes += "Preset: ${i.preset ?: "?"} → ${MeshEnums.preset(newPreset)}"
                    warnings += "The radio leaves its current mesh: nodes on ${i.preset ?: "the old preset"} will no longer hear it, or be heard by it."
                }
            }
        }
        val finalPreset = newPreset ?: i.modemPreset
        if ((newPreset != null || newRegion != null) && region != null && finalPreset != null) {
            val p = Presets.params(finalPreset)
            if (p != null && (region.endMhz - region.startMhz) < p.bandwidthKHz / 1000.0)
                blockers += "${MeshEnums.preset(finalPreset)} (${p.bandwidthKHz.toInt()} kHz) does not fit region ${region.name}"
            val after = FrequencyCalc.from(i.copy(regionCode = regionCode, region = region.name, usePreset = true, modemPreset = finalPreset))
            if (after.source == meshsurvey.core.radio.FreqSource.UNKNOWN) blockers += "The resulting frequency cannot be determined (${after.note})"
            val slot = i.channelNum ?: 0
            if (slot > 0 && after.numSlots != null && slot > after.numSlots)
                blockers += "Frequency slot $slot does not exist there (${after.numSlots} slots); the firmware would wrap it"
            if (p != null && p.bandwidthKHz >= 500.0) warnings += "${MeshEnums.preset(finalPreset)} uses ${p.bandwidthKHz.toInt()} kHz, which is not permitted everywhere."
        }
        e.txPowerDbm?.let { pw ->
            val cur = i.txPowerDbm ?: 0
            if (pw != cur) {
                val limit = region?.powerLimitDbm
                when {
                    pw < 0 -> blockers += "Transmit power cannot be negative here"
                    limit != null && pw > limit -> blockers += "$pw dBm is above the ${region.name} limit of $limit dBm"
                    else -> {
                        loraPatch[LORA_TX_POWER] = pw.toLong()
                        changes += "Transmit power: ${if (cur == 0) "default" else "$cur dBm"} → ${if (pw == 0) "default (region maximum)" else "$pw dBm"}"
                        if (pw > 20) warnings += "Many radios cannot output more than about 20–22 dBm; the firmware limits it to what the hardware supports."
                    }
                }
            }
        }
        e.hopLimit?.let { h ->
            if (h != (i.hopLimit ?: 3)) {
                if (h !in 1..7) blockers += "Hop limit must be 1–7"
                else { loraPatch[LORA_HOPS] = h.toLong(); changes += "Hop limit: ${i.hopLimit ?: 3} → $h"
                    if (h > 3) warnings += "More than 3 hops adds airtime for everyone on the mesh; most meshes ask for 3 or fewer." }
            }
        }
        if (loraPatch.isNotEmpty() && lora != null) addSection(MeshProto.CONFIG_LORA, lora, loraPatch, sections, expected, blockers)

        // ---- device role
        e.role?.let { r ->
            val cur = field(i.deviceRaw, DEVICE_ROLE).toInt()
            if (r != cur) {
                when {
                    i.deviceRaw == null -> blockers += "The radio did not send its device settings"
                    r !in ROLES -> blockers += "${roleName(r)} is not offered here"
                    else -> {
                        addSection(MeshProto.CONFIG_DEVICE, i.deviceRaw, mapOf(DEVICE_ROLE to r.toLong()), sections, expected, blockers)
                        changes += "Role: ${roleName(cur)} → ${roleName(r)}"
                        if (r == 2) warnings += "ROUTER is for well-placed fixed nodes only: it relays everything and is not meant for mobile or indoor radios."
                        if (r == 5 || r == 6) warnings += "${roleName(r)} sleeps between broadcasts on many boards; it may stop answering this app while asleep."
                    }
                }
            }
        }

        // ---- position broadcast
        val posPatch = LinkedHashMap<Int, Long>()
        e.positionBroadcastSecs?.let { s ->
            val cur = field(i.positionRaw, POS_BROADCAST_SECS).toInt()
            if (s != cur) {
                if (s !in POSITION_INTERVALS) blockers += "Interval ${s} s is not offered here"
                else { posPatch[POS_BROADCAST_SECS] = s.toLong(); changes += "Position broadcast: ${intervalLabel(cur)} → ${intervalLabel(s)}" }
            }
        }
        e.smartPosition?.let { on ->
            val cur = field(i.positionRaw, POS_SMART) != 0L
            if (on != cur) { posPatch[POS_SMART] = if (on) 1 else 0; changes += "Smart position broadcast: ${if (cur) "on" else "off"} → ${if (on) "on" else "off"}" }
        }
        if (posPatch.isNotEmpty()) {
            if (i.positionRaw == null) blockers += "The radio did not send its position settings"
            else addSection(MeshProto.CONFIG_POSITION, i.positionRaw, posPatch, sections, expected, blockers)
        }

        if (sections.isEmpty() && blockers.isEmpty()) blockers += "Nothing to change"
        if (sections.isNotEmpty()) {
            warnings += "The radio restarts to apply the change; the app reconnects and confirms the new settings."
            if (savedFor(i.myNodeNum) == null) warnings += "There is no saved copy for this radio yet: its current settings are saved first, " +
                "so you can go back with Restore last save."
        }
        return ConfigPlan(sections, expected, changes, warnings, blockers, base = baseOf(i, sections.keys), nodeNum = i.myNodeNum)
    }

    private fun baseOf(i: RadioInfo, secs: Set<Int>): Map<Int, ByteArray> =
        secs.mapNotNull { s -> rawOf(i, s)?.let { s to it } }.toMap()

    private fun rawOf(i: RadioInfo, sec: Int): ByteArray? = when (sec) {
        MeshProto.CONFIG_LORA -> i.loraRaw; MeshProto.CONFIG_DEVICE -> i.deviceRaw; else -> i.positionRaw
    }

    /** Plan that writes the saved copy back exactly (only sections that differ from the radio now). */
    fun planRestore(): ConfigPlan {
        val i = radio.info
        val blockers = ArrayList<String>(); val warnings = ArrayList<String>(); val changes = ArrayList<String>()
        commonBlockers(i, blockers)
        val s = savedFor(i.myNodeNum)
        val sections = LinkedHashMap<Int, ByteArray>(); val expected = LinkedHashMap<Int, Map<Int, Long>>()
        if (s == null) blockers += "No saved settings for this radio"
        else {
            val now = mapOf(MeshProto.CONFIG_LORA to i.loraRaw, MeshProto.CONFIG_DEVICE to i.deviceRaw, MeshProto.CONFIG_POSITION to i.positionRaw)
            for ((sec, cur) in now) {
                val want = s.section(sec) ?: continue
                if (cur == null) { blockers += "The radio did not send its ${sectionName(sec)} settings"; continue }
                if (Wire.sameFields(cur, want)) continue
                sections[sec] = want
                changes += "${sectionName(sec).replaceFirstChar { it.uppercase() }} settings back to the saved copy " +
                    "(fields: ${Wire.diffFields(cur, want).joinToString { if (sec == MeshProto.CONFIG_LORA) PresetManager.fieldName(it) else "$it" }})"
            }
            if (sections.isEmpty() && blockers.isEmpty()) blockers += "The radio already matches the saved settings"
            if (s.firmware != null && i.firmware != null && s.firmware != i.firmware)
                warnings += "Saved on firmware ${s.firmware}; the radio now runs ${i.firmware}. Settings are written back as saved."
            warnings += "Everything in these sections goes back to how it was when saved, including changes made since in other apps."
            warnings += "The radio restarts to apply the change; the app reconnects and confirms."
        }
        return ConfigPlan(sections, expected, changes, warnings, blockers, isRestore = true, base = baseOf(i, sections.keys), nodeNum = i.myNodeNum)
    }

    private fun commonBlockers(i: RadioInfo, blockers: MutableList<String>) {
        if (radio.state != RadioState.READY) blockers += "Radio is not connected"
        if (i.protocol != MeshProtocol.MESHTASTIC) blockers += "Only Meshtastic radios can be edited here"
        if (i.myNodeNum == null) blockers += "Local node number unknown"
        val fw = PresetManager.firmwareVersion(i.firmware)
        when {
            fw == null -> blockers += "Firmware version unknown; editing is only offered for firmware 2.3–2.7"
            !PresetManager.firmwareSupported(fw) -> blockers += "Firmware ${i.firmware}: editing is only verified for 2.3–2.7"
        }
        if (isManaged(i)) blockers += MANAGED_REASON
        blocker()?.let { blockers += it }
        _write.value?.takeIf { it.status == ConfigWriteStatus.WRITING && it.nodeNum == i.myNodeNum }?.let { blockers += "A write is still being confirmed" }
    }

    private fun addSection(sec: Int, raw: ByteArray, patch: Map<Int, Long>, sections: MutableMap<Int, ByteArray>,
                           expected: MutableMap<Int, Map<Int, Long>>, blockers: MutableList<String>) {
        try { sections[sec] = Wire.patchVarints(raw, patch); expected[sec] = patch }
        catch (e: Exception) { blockers += "The radio's ${sectionName(sec)} settings could not be edited safely (${e.message})" }
    }

    /** Sends [plan]: saves first if this radio has no saved copy, then begin → set_config per section → commit. */
    fun apply(plan: ConfigPlan): String? {
        if (!plan.canApply) return plan.blockers.firstOrNull() ?: "Nothing to change"
        val me = radio.info.myNodeNum ?: return "Local node number unknown"
        if (me != plan.nodeNum) return "A different radio is connected than the one this was reviewed for; review again"
        // the radio's settings must not have changed since the plan was made
        if (plan.base.keys != plan.sections.keys || plan.base.any { (sec, b) -> rawOf(radio.info, sec)?.let { Wire.sameFields(it, b) } != true })
            return "The radio's settings changed since this was reviewed; review again"
        ArrayList<String>().also { commonBlockers(radio.info, it) }.firstOrNull()?.let { return it }
        if (!plan.isRestore && savedFor(me) == null) save()?.let { return "Could not save the current settings first ($it); nothing was changed" }
        val ok = radio.sendAdminToLocalNode(MeshProto.adminBeginEdit()) &&
            plan.sections.all { (sec, raw) -> radio.sendAdminToLocalNode(MeshProto.adminSetConfig(sec, raw)) } &&
            radio.sendAdminToLocalNode(MeshProto.adminCommitEdit())
        if (!ok) return "The radio did not accept the settings message; check it before trying again"
        _write.value = ConfigWrite(me, clock.wallMs(), ConfigWriteStatus.WRITING, null, plan.isRestore, plan.expected,
            if (plan.isRestore) plan.sections else emptyMap())
        refreshAtMono = clock.monotonicMs() + REFRESH_AFTER_MS
        return null
    }

    /** Call when the radio has (re)sent its configuration. Confirms or flags the last write. */
    fun onConfig(info: RadioInfo) {
        _saved.value = savedFor(info.myNodeNum)
        val w = _write.value ?: return
        if (w.nodeNum != info.myNodeNum || w.status == ConfigWriteStatus.CONFIRMED) return
        val raws = mapOf(MeshProto.CONFIG_LORA to info.loraRaw, MeshProto.CONFIG_DEVICE to info.deviceRaw, MeshProto.CONFIG_POSITION to info.positionRaw)
        val wrong = ArrayList<String>()
        for ((sec, fields) in w.expected) {
            val raw = raws[sec] ?: return   // not all sections received yet
            for ((n, v) in fields) if (field(raw, n) != v) wrong += "${sectionName(sec)} field ${if (sec == MeshProto.CONFIG_LORA) PresetManager.fieldName(n) else "$n"}"
        }
        for ((sec, want) in w.exact) {
            val raw = raws[sec] ?: return
            if (!Wire.sameFields(raw, want)) wrong += "${sectionName(sec)} fields " +
                Wire.diffFields(raw, want).joinToString { if (sec == MeshProto.CONFIG_LORA) PresetManager.fieldName(it) else "$it" }
        }
        // a radio that has not restarted yet still reports the old values: keep waiting until the timeout
        if (wrong.isNotEmpty() && clock.wallMs() - w.startedMs < CONFIRM_TIMEOUT_MS && w.status == ConfigWriteStatus.WRITING) return
        _write.value = w.copy(status = if (wrong.isEmpty()) ConfigWriteStatus.CONFIRMED else ConfigWriteStatus.MISMATCH,
            note = if (wrong.isEmpty()) null else "Different from what was written: ${wrong.joinToString()}")
        refreshAtMono = null
    }

    fun tick() {
        val r = refreshAtMono
        if (r != null && clock.monotonicMs() >= r && radio.state == RadioState.READY) {
            refreshAtMono = null
            radio.refreshConfig()   // once, in case the firmware applied it without a restart (a re-read restarts the logging session)
        }
        val w = _write.value ?: return
        if (w.status == ConfigWriteStatus.WRITING && clock.wallMs() - w.startedMs >= CONFIRM_TIMEOUT_MS) {
            _write.value = w.copy(status = ConfigWriteStatus.UNCONFIRMED, note = "No matching settings reported within ${CONFIRM_TIMEOUT_MS / 1000} s — check the radio")
            refreshAtMono = null
        }
    }
}
