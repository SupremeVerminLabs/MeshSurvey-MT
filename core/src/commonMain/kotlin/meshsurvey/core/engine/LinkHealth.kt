package meshsurvey.core.engine

/** How often a watched Meshtastic link is checked with a heartbeat (local phone API, never RF). */
const val LINK_POLL_MS = 20_000L
/** No answer to the heartbeat within this long: ask for the radio's own info instead (heavier, but answered by all firmware). */
const val LINK_FALLBACK_MS = 10_000L
/** Nothing from a watched Meshtastic radio for this long (two polls missed) counts as a silent stall. */
const val STALL_MS = 45_000L
/** MeshCore radios answer a battery request once a minute, so their limit is longer. */
const val MESHCORE_STALL_MS = 150_000L

/**
 * Link trouble of one radio since the app started. A drop is a disconnect (the radio stopped being ready); a stall is a
 * stretch with no frames at all while still connected, detected only while two or more radios are being compared.
 */
data class LinkHealth(val drops: Int = 0, val stalls: Int = 0, val stalledMs: Long = 0, val stalledNow: Boolean = false) {
    operator fun minus(base: LinkHealth) = LinkHealth(drops - base.drops, stalls - base.stalls, stalledMs - base.stalledMs, stalledNow)
}
