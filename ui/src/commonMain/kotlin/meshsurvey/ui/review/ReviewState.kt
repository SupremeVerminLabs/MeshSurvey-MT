package meshsurvey.ui.review

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import meshsurvey.core.review.IncidentBookmark
import meshsurvey.core.review.IncidentBookmarks
import meshsurvey.core.review.ReviewLoader
import meshsurvey.core.review.ReviewTimeline
import meshsurvey.ui.UiModel
import meshsurvey.ui.UpdateSupport

/**
 * One playhead for the whole app (Astra 07, PR 1): Live or Reviewing history, the range under review, the selected minute and
 * what was loaded for it. The map, the receiver comparison and the network view read it; nothing here touches the radios, so
 * live logging goes on while you review. Leaving review is always an explicit "Back to live".
 */
class ReviewState(private val model: UiModel) {
    enum class Mode { LIVE, REVIEWING }

    var mode by mutableStateOf(Mode.LIVE); private set
    val reviewing: Boolean get() = mode == Mode.REVIEWING
    /** The timeline panel is open (dragged up) under the map, or docked beside it on a wide window. */
    var expanded by mutableStateOf(false)
    var fromMs by mutableStateOf(0L); private set
    var toMs by mutableStateOf(0L); private set
    /** Start of the selected minute while reviewing. */
    var playheadMs by mutableStateOf<Long?>(null); private set
    var data by mutableStateOf<ReviewLoader.Data?>(null)
    var loading by mutableStateOf(false)
    /** Which answer the evidence drawer shows: null, "check" or "evidence". */
    var drawer by mutableStateOf<String?>(null)
    /** Minutes as a table instead of the strip chart (same actions; for screen readers and large type). */
    var table by mutableStateOf(model.station.store.getMeta("review.table") == "1")
    var bookmarks by mutableStateOf(IncidentBookmarks.decode(model.station.store.getMeta(IncidentBookmarks.META_KEY)))
        private set
    /** Bump to reload the range (new data while reviewing a range that reaches now). */
    var reloadKey by mutableStateOf(0)
    /** Phone (Astra 33–35): which view of the selected minute is open, 0 Map, 1 Receivers, 2 Network. The minute stays the same. */
    var phoneView by mutableStateOf(0)
    /** Phone (Astra 36): the Save a bookmark page is open for the selected minute. */
    var phoneBookmarking by mutableStateOf(false)
    /** The map square selected when Bookmark was tapped under the map, kept with the bookmark (null from History). */
    var phoneBookmarkCell by mutableStateOf<Long?>(null)
    /** A bookmark that was opened, for its build note and replay line. */
    var openedBookmark by mutableStateOf<IncidentBookmark?>(null)

    val currentBuild: Int? get() = (model.platform.updateSupport as? UpdateSupport.Available)?.build
        ?: model.station.appVersion.substringAfterLast('.').toIntOrNull()

    fun selectedMinute(): ReviewTimeline.Minute? = playheadMs?.let { p -> data?.minuteAt(p) }

    /** Screen renders only: [data] was set by hand and is never replaced by a read of the store. */
    var fixed = false; private set

    /** Screen renders only: shows [d] as if it had been read, with the playhead on [atMs] and the drawer open on [drawerOpen]. */
    fun showFixed(d: ReviewLoader.Data, atMs: Long, drawerOpen: String?) {
        fixed = true; data = d; fromMs = d.fromMs; toMs = d.toMs
        mode = Mode.REVIEWING; expanded = true
        playheadMs = ReviewTimeline.binStart(atMs); drawer = drawerOpen
    }

    /**
     * Starts reviewing [from]..[to] with the playhead on [atMs] (or the newest minute). The map camera, the selected square and
     * the filters stay as they are.
     */
    fun enter(from: Long, to: Long, atMs: Long? = null) {
        val t = maxOf(to, from + ReviewTimeline.BIN_MS)
        fromMs = from; toMs = t
        playheadMs = ReviewTimeline.binStart((atMs ?: (t - 1)).coerceIn(from, t - 1))
        mode = Mode.REVIEWING
        expanded = true
        openedBookmark = null
        reloadKey++
    }

    /** Reviewing from the strip: the map's own time window if it has one, otherwise the last three hours. */
    fun enterFromStrip(nowMs: Long) {
        val w = model.mapFilter.window
        if (w != null) enter(w.first, w.last + 1) else enter(nowMs - 3 * 3_600_000L, nowMs + 1)
    }

    fun backToLive() {
        mode = Mode.LIVE
        phoneBookmarking = false
        playheadMs = null
        drawer = null
        openedBookmark = null
    }

    fun setPlayhead(ms: Long) {
        if (!reviewing) return
        playheadMs = ReviewTimeline.binStart(ms.coerceIn(fromMs, toMs - 1))
    }

    /** Moves the playhead by [minutes] (arrow keys, the step buttons). */
    fun step(minutes: Int) { playheadMs?.let { setPlayhead(it + minutes * ReviewTimeline.BIN_MS) } }

    fun updateTable(on: Boolean) { table = on; model.station.store.setMeta("review.table", if (on) "1" else "0") }

    /** Saves the selected minute with the map square and filters you are looking at, and a note. Points at sessions only. */
    fun bookmark(note: String, cell: Long?, nowMs: Long): IncidentBookmark? {
        val m = selectedMinute() ?: return null
        val d = data ?: return null
        val f = model.mapFilter
        val filters = buildMap {
            f.protocol?.let { put("protocol", it) }
            f.preset?.let { put("preset", it) }
            f.receiverNode?.let { put("receiver", it.toString()) }
            f.minSnr?.let { put("min SNR", it.toString()) }
            f.maxAccuracyM?.let { put("GPS within m", it.toString()) }
            put("range", f.range.name)
        }
        val sessions = d.sessions.filter { it.startedMs < m.endMs && (it.endedMs ?: Long.MAX_VALUE) >= m.startMs }.map { it.id }
        val b = IncidentBookmarks.make(nowMs, nowMs, m.startMs, cell, filters, note, currentBuild, sessions, m.observers.map { it.observer.key })
        bookmarks = IncidentBookmarks.add(bookmarks, b)
        model.station.store.setMeta(IncidentBookmarks.META_KEY, IncidentBookmarks.encode(bookmarks))
        return b
    }

    /** Field use: bookmarks the last minute while live (the big Bookmark button), with the filters you have on. */
    fun bookmarkNow(note: String, nowMs: Long): IncidentBookmark {
        val since = nowMs - ReviewTimeline.BIN_MS
        val f = model.mapFilter
        val filters = buildMap {
            f.protocol?.let { put("protocol", it) }
            f.preset?.let { put("preset", it) }
            f.receiverNode?.let { put("receiver", it.toString()) }
        }
        val sessions = model.engine.store.sessions().filter { it.startedMs < nowMs && (it.endedMs ?: Long.MAX_VALUE) >= since }.map { it.id }
        val observers = model.station.receivers.value.mapNotNull { e ->
            e.radio.info.myNodeNum?.let { ReviewTimeline.observerKey(null, it, e.radio.info.protocol.tag) } }
        val b = IncidentBookmarks.make(nowMs, nowMs, since, null, filters, note, currentBuild, sessions, observers)
        bookmarks = IncidentBookmarks.add(bookmarks, b)
        model.station.store.setMeta(IncidentBookmarks.META_KEY, IncidentBookmarks.encode(bookmarks))
        return b
    }

    fun deleteBookmark(id: Long) {
        bookmarks = bookmarks.filter { it.id != id }
        model.station.store.setMeta(IncidentBookmarks.META_KEY, IncidentBookmarks.encode(bookmarks))
        if (openedBookmark?.id == id) openedBookmark = null
    }

    /** Opens a bookmark: reviews an hour around it with the playhead on its minute, and puts its filters back. */
    fun open(b: IncidentBookmark) {
        val f = model.mapFilter
        model.mapFilter = f.copy(
            protocol = b.filters["protocol"] ?: f.protocol,
            preset = b.filters["preset"] ?: f.preset,
            receiverNode = b.filters["receiver"]?.toLongOrNull() ?: f.receiverNode)
        enter(b.fromMs - 30 * 60_000L, b.toMs + 30 * 60_000L, b.fromMs)
        openedBookmark = b
    }
}
