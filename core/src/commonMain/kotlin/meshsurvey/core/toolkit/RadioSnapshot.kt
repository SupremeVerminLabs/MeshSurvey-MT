package meshsurvey.core.toolkit

import meshsurvey.core.radio.RadioInfo

/**
 * "What changed on this radio since I last looked?" (toolkit section 4, read-only snapshot diff). It compares the settings
 * a radio already reported on connect with a reference saved on this device. It asks the radio nothing and changes nothing.
 * Keys, raw config bytes and positions are never part of a snapshot.
 */
object RadioSnapshot {
    data class Field(val key: String, val label: String, val value: String)
    data class Change(val label: String, val before: String?, val after: String?) {
        fun text() = when {
            before == null -> "$label: now $after"
            after == null -> "$label: was $before, not reported now"
            else -> "$label: $before → $after"
        }
    }

    /** Settings that change what a survey measures or whether results compare, in reading order. */
    fun fields(i: RadioInfo): List<Field> = listOfNotNull(
        Field("protocol", "Firmware family", i.protocol.label),
        i.firmware?.let { Field("firmware", "Firmware", it) },
        i.region?.let { Field("region", "Region", it) },
        i.preset?.let { Field("preset", "Preset", it) },
        i.channelNum?.let { Field("slot", "Frequency slot", it.toString()) },
        i.overrideFrequencyMhz?.takeIf { it > 0 }?.let { Field("freq", "Frequency override", "${trim(it)} MHz") },
        i.frequencyOffsetMhz?.takeIf { it != 0.0 }?.let { Field("offset", "Frequency offset", "${trim(it)} MHz") },
        i.bandwidth?.takeIf { i.usePreset == false }?.let { Field("bw", "Bandwidth", "$it kHz") },
        i.spreadFactor?.takeIf { i.usePreset == false }?.let { Field("sf", "Spreading factor", "SF$it") },
        i.codingRate?.takeIf { i.usePreset == false }?.let { Field("cr", "Coding rate", "4/$it") },
        i.txPowerDbm?.let { Field("power", "Transmit power setting", if (it == 0) "firmware default" else "$it dBm") },
        i.txEnabled?.let { Field("tx", "Transmit allowed", if (it) "yes" else "no") },
        i.hopLimit?.let { Field("hops", "Hop limit", it.toString()) },
        i.primaryChannelName?.let { Field("channel", "Primary channel name", it.ifEmpty { "(default)" }) },
        i.nodeName?.let { Field("name", "Advertised name", it) },
    )

    /** One line per field; newlines and '=' in values are flattened so the format cannot be confused. */
    fun encode(fields: List<Field>): String = fields.joinToString("\n") { "${it.key}=${it.label}=${it.value.replace('\n', ' ').replace('=', '-')}" }

    fun decode(s: String?): List<Field> = s.orEmpty().lines().mapNotNull { l ->
        val p = l.split('=', limit = 3); if (p.size == 3 && p[0].isNotBlank()) Field(p[0], p[1], p[2]) else null
    }

    fun diff(before: List<Field>, after: List<Field>): List<Change> {
        val b = before.associateBy { it.key }; val a = after.associateBy { it.key }
        val keys = (after.map { it.key } + before.map { it.key }).distinct()
        return keys.mapNotNull { k ->
            val x = b[k]?.value; val y = a[k]?.value
            if (x == y) null else Change(a[k]?.label ?: b[k]!!.label, x, y)
        }
    }

    /** Where this radio's reference is kept on this device; null when the radio has not said who it is yet. */
    fun metaKey(i: RadioInfo): String? = (i.myNodeNum?.toString() ?: i.nodeName)?.let { "toolkit.snapshot.${i.protocol.tag}.$it" }

    private fun trim(v: Double) = if (v == kotlin.math.floor(v)) v.toLong().toString() else ((kotlin.math.round(v * 1000) / 1000)).toString()
}
