package meshsurvey.ui

import meshsurvey.core.model.KnownNode

// Input rules of the on-device prediction dialog, kept out of the composable so they can be tested.

/**
 * A number typed in the dialog: a comma counts as the decimal point ("1,5"); empty, text, NaN and infinity are no number
 * (so the field turns red and the dialog says "Fill in every number" instead of running).
 */
internal fun parseNumber(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

/** The comparison's transmitter key for a known node: Meshtastic by node, MeshCore by the first key byte. */
internal fun targetKey(n: KnownNode): String? = when (n.protocol) {
    "meshtastic" -> "mt:" + n.nodeId.lowercase()
    "meshcore" -> if (n.nodeId.length >= 2) "mc:" + n.nodeId.take(2).lowercase() else null
    else -> null
}
