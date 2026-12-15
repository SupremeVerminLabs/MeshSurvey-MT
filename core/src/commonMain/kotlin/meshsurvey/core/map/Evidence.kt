package meshsurvey.core.map

import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeResult

/**
 * The evidence a map, list, inspector or export is allowed to count (toolkit M1, review "one query").
 * A layer toggle only hides a layer; this scope decides which records are evidence at all, and it is applied
 * before any row limit so a second radio's records can never push the chosen radio's records out of the cap.
 */
data class EvidenceScope(
    /** The local radio whose records count; null = every radio. */
    val receiverNode: Long? = null,
    /** "meshcore" / "meshtastic"; null = both. */
    val protocol: String? = null,
    /** Records with a worse (or unknown) GPS accuracy are left out; null = no accuracy limit. */
    val maxAccuracyM: Double? = null,
)

/** Records loaded for a scope: [truncated] says more matched than the cap allowed (the newest were kept). */
data class Scoped<T>(val items: List<T>, val truncated: Boolean)

object Evidence {
    /** The probe kinds of one protocol, for the SQL side of [matchesProbe]. */
    fun probeKinds(protocol: String?): List<ProbeKind> =
        ProbeKind.entries.filter { protocol == null || it.protocol.tag == protocol }

    /**
     * Which local radio a probe belongs to. The probe's own radio wins; the session's receiver fills in older rows.
     * A probe whose own radio disagrees with its session's receiver has no trustworthy owner and returns null.
     */
    fun probeRadio(p: ProbeResult, sessionReceiver: Long?): Long? {
        val known = p.radioNode
        if (known != null && sessionReceiver != null && known != sessionReceiver) return null
        return known ?: sessionReceiver
    }

    /**
     * Whether a probe is evidence under [scope]. Mirrors the SQL in SqlStore.mapProbes; both must agree.
     * Under a receiver filter, a probe whose radio can't be attributed is excluded, never guessed.
     */
    fun matchesProbe(p: ProbeResult, scope: EvidenceScope, sessionReceiver: Long?): Boolean {
        val known = p.radioNode
        if (known != null && sessionReceiver != null && known != sessionReceiver) return false
        val receiver = known ?: sessionReceiver
        if (scope.receiverNode != null && receiver != scope.receiverNode) return false
        if (scope.protocol != null && p.kind.protocol.tag != scope.protocol) return false
        if (p.lat == null || p.lon == null) return false
        val max = scope.maxAccuracyM ?: return true
        val a = p.accuracyM ?: return false
        return a.isFinite() && a >= 0 && a <= max
    }
}
