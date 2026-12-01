package meshsurvey.core.map

/** The Map's effective time interval. A replay (History) window is absolute and overrides the relative Time control (review GUI-06). */
object MapTime {
    /** (from, toExclusive) in epoch ms; null = unbounded. */
    fun interval(window: LongRange?, rangeMs: Long?, now: Long): Pair<Long?, Long?> =
        if (window != null) window.first to (window.last + 1) else (rangeMs?.let { now - it }) to null

    /** True when a window is set and the relative control would otherwise have limited the data (so the control is not in effect). */
    fun windowOverrides(window: LongRange?, rangeMs: Long?): Boolean = window != null && rangeMs != null
}
