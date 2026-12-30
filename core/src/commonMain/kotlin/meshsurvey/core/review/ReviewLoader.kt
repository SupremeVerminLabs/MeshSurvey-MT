package meshsurvey.core.review

import meshsurvey.core.model.PresetChangeStatus
import meshsurvey.core.model.SurveySession
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.store.SqlStore

/**
 * Loads the review timeline for one time range from the store: the receivers that were recording, what each logged per minute,
 * their logging windows, the track, test preset changes and clock events. Reads only. Call it off the UI thread; a long day is
 * aggregated in the database ([SqlStore.minuteActivity]).
 */
object ReviewLoader {
    data class Data(
        val fromMs: Long, val toMs: Long,
        val observers: List<ReviewTimeline.Observer>,
        val minutes: List<ReviewTimeline.Minute>,
        /** Sessions that overlap the range (for bookmarks: they point here, they don't copy). */
        val sessions: List<SurveySession>,
        /** Each observer's logging windows as half-open [start, end) ranges (by [ReviewTimeline.Observer.key]); empty when not read. */
        val windows: Map<String, List<Pair<Long, Long>>> = emptyMap(),
    ) {
        fun minuteAt(ms: Long): ReviewTimeline.Minute? = minutes.firstOrNull { ms >= it.startMs && ms < it.endMs }
    }

    fun load(store: SqlStore, fromMs: Long, toMs: Long, nowMs: Long, openWindows: List<meshsurvey.core.model.LoggingWindow> = emptyList()): Data {
        val sessions = store.sessions().filter { s -> s.startedMs < toMs && (s.endedMs ?: nowMs) >= fromMs }
        val names = store.nodeNames()
        val activity = store.minuteActivity(fromMs, toMs)
        val seen = LinkedHashMap<String, ReviewTimeline.Observer>()
        fun add(origin: String?, node: Long?, protocol: String?) {
            val key = ReviewTimeline.observerKey(origin, node, protocol)
            if (key in seen) return
            val name = node?.let { n -> names[n]?.let { it.shortName ?: it.longName } ?: MeshEnums.nodeId(n) }
                ?: (protocol?.replaceFirstChar { it.uppercase() } ?: "Radio")
            seen[key] = ReviewTimeline.Observer(key, if (origin.isNullOrEmpty()) name else "$name (imported)", node, origin, protocol)
        }
        sessions.sortedBy { it.startedMs }.forEach { add(it.originDevice, it.receiverNode, it.protocol) }
        activity.forEach { a ->
            if (a.observer !in seen) {
                val (origin, node, protocol) = a.observer.split('|').let { Triple(it[0].ifEmpty { null }, it[1].toLongOrNull(), it[2]) }
                add(origin, node, protocol)
            }
        }
        val observers = seen.values.toList()
        val allWindows = store.windowsBetween(fromMs, toMs) + openWindows
        val windows = observers.associate { o -> o.key to ReviewTimeline.windowsFor(o, allWindows) }
        val changes = store.presetChanges().filter { it.createdMs in fromMs until toMs }.map { c ->
            ReviewTimeline.Change(c.createdMs, "test preset ${c.targetPreset} on ${MeshEnums.nodeId(c.nodeNum)}" +
                if (c.status == PresetChangeStatus.RESTORED) " (restored later)" else "")
        } + store.presetChanges().filter { it.status == PresetChangeStatus.RESTORED && it.statusMs in fromMs until toMs }.map { c ->
            ReviewTimeline.Change(c.statusMs, "preset restored to ${c.originalPreset ?: "the saved settings"} on ${MeshEnums.nodeId(c.nodeNum)}")
        }
        val clock = store.clockEvents().filter { it.wallMs in fromMs until toMs }
        val minutes = ReviewTimeline.build(fromMs, toMs, observers, activity, windows, store.track(fromMs, toMs).filter { it.originDevice == null }, changes, clock)
        return Data(fromMs, toMs, observers, minutes, sessions, windows)
    }
}
