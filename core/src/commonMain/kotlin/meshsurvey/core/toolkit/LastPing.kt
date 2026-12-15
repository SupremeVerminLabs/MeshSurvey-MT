package meshsurvey.core.toolkit

import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeMatch
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult

/**
 * Toolkit 4, "other quick additions": the three strongest answers to your newest finished ping, with how old it is and
 * your own short names (aliases) for nodes. Pure, so it is tested without a radio.
 *
 * Aliases are local only. A short ID that several known nodes share (MeshCore sends 1–3 bytes of a key) is never given
 * an alias and never shown under one node's name, because it could be any of them.
 */
object LastPing {
    const val META_ALIASES = "toolkit.aliases"
    /** After this the card says the answers are old. */
    const val STALE_MS = 2 * 60_000L
    /** After this the card is not shown at all. */
    const val GONE_MS = 30 * 60_000L
    const val MAX_ALIAS = 24

    data class Row(
        /** The heard ID as logged ("mc:a30f", "mt:!1234abcd"). */
        val heardId: String,
        /** What to call it: your alias, the node's name, or the ID. */
        val label: String,
        /** The ID as received, with its length when it is only part of a key. */
        val idText: String,
        val state: NodeIdentity.State,
        /** The key an alias is saved under, or null when an alias would be unsafe (several nodes share this ID). */
        val aliasKey: String?,
        val sharedBy: Int,
        val snr: Double?, val rssi: Int?, val remoteSnr: Double?, val hops: Int?,
    )

    data class Card(val kind: ProbeKind, val sentMs: Long, val ageMs: Long, val outcome: ProbeOutcome, val rows: List<Row>,
                    /** A newer ping is still waiting for answers. */
                    val newerWaiting: Boolean) {
        val stale get() = ageMs > STALE_MS
        val ageText get() = ageMs.coerceAtLeast(0).let { a ->
            when { a < 60_000 -> "${a / 1000} s ago"; a < 3_600_000 -> "${a / 60_000} min ago"; else -> "over an hour ago" } }
        val headline get() = when {
            outcome == ProbeOutcome.FAILED -> "${kind.label} failed · $ageText"
            rows.isEmpty() && outcome == ProbeOutcome.HEARD -> "${kind.label} · repeated by a neighbour · $ageText"
            rows.isEmpty() -> "${kind.label} · no answer · $ageText"
            else -> "${kind.label} · top ${rows.size} · $ageText"
        }
    }

    /** Kinds whose answers can be ranked: pings and discovery (a trace or traceroute is a route, shown on the Pings screen). */
    private fun ranked(k: ProbeKind) = k != ProbeKind.MC_TRACE && k != ProbeKind.MT_TRACEROUTE

    fun card(recent: List<ProbeResult>, nowMs: Long, known: List<KnownNode>, aliases: Map<String, String>): Card? {
        val mine = recent.filter { ranked(it.kind) }
        val done = mine.filter { it.outcome != ProbeOutcome.PENDING }.maxByOrNull { it.sentMs } ?: return null
        val age = nowMs - done.sentMs
        if (age > GONE_MS) return null
        val rows = ProbeMatch.strongest(listOf(done), 3).map { h -> row(h.id, known, aliases).copy(snr = h.snr, rssi = h.rssi, remoteSnr = h.remoteSnr, hops = h.hops) }
        return Card(done.kind, done.sentMs, age, done.outcome, rows, mine.any { it.outcome == ProbeOutcome.PENDING && it.sentMs > done.sentMs })
    }

    fun row(heardId: String, known: List<KnownNode>, aliases: Map<String, String>): Row {
        val r = NodeIdentity.resolve(heardId, known)
            ?: return Row(heardId, aliases[heardId] ?: heardId, heardId, NodeIdentity.State.UNKNOWN, heardId, 0, null, null, null, null)
        val shown = r.observed.display
        return when (r.state) {
            NodeIdentity.State.CONFIRMED, NodeIdentity.State.CANDIDATE -> {
                val n = r.candidates.first()
                Row(heardId, aliases[n.nodeId] ?: n.name?.takeIf { it.isNotBlank() } ?: shown, shown, r.state, n.nodeId, 1, null, null, null, null)
            }
            NodeIdentity.State.AMBIGUOUS ->
                Row(heardId, "${r.candidates.size} nodes share this ID", shown, r.state, null, r.candidates.size, null, null, null, null)
            // Not in your node list: an alias goes on the ID as received. For a short ID that is a guess, and the row says so.
            NodeIdentity.State.UNKNOWN -> Row(heardId, aliases[heardId] ?: shown, shown, r.state, heardId, 0, null, null, null, null)
        }
    }

    fun clean(alias: String): String = alias.replace(Regex("[\\t\\r\\n]"), " ").trim().take(MAX_ALIAS).trimEnd()

    fun encode(aliases: Map<String, String>): String =
        aliases.entries.filter { it.key.isNotBlank() && clean(it.value).isNotEmpty() }.sortedBy { it.key }
            .joinToString("\n") { "${it.key.replace(Regex("[\\t\\r\\n]"), "")}\t${clean(it.value)}" }

    fun decode(s: String?): Map<String, String> = s.orEmpty().lines().mapNotNull { l ->
        val i = l.indexOf('\t'); if (i <= 0) null else l.substring(0, i) to clean(l.substring(i + 1))
    }.filter { it.second.isNotEmpty() }.toMap()
}
