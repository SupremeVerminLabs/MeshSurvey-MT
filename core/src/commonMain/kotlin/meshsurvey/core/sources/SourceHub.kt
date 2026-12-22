package meshsurvey.core.sources

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.external.Provenance
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.radio.LinkState
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Clock
import meshsurvey.core.util.Sha256

/**
 * Runs any number of passive sources at once, of any protocol, next to the Meshtastic and MeshCore radios. Everything happens
 * on the main thread (transports post their callbacks there). Rows are written to the same external_obs table the file
 * importers use, in one transaction per [tick], so a source that floods cannot stall the radios' own logging, and one that
 * throws is stopped and reported, never allowed to take the app down.
 *
 * Off by default: nothing runs until the user starts a source. Simulated and mock positions are never stamped onto a row.
 */
class SourceHub(private val store: SqlStore, private val clock: Clock) {
    data class Status(
        val id: String,
        val adapterId: String,
        val label: String,
        val transport: SourceTransport,
        val state: LinkState,
        val detail: String,
        val received: Int,
        val lastMs: Long?,
        val declared: Set<SourceCapability>,
        val discovered: Set<SourceCapability>,
        val note: String?,
        val lastFix: SourceFix?,
    )

    /** Result of replaying a saved file through an adapter. */
    data class ReplayResult(val rows: Int, val added: Int, val fixes: Int, val spectrum: Int, val note: String?) {
        val message: String get() = buildString {
            if (rows == 0 && fixes == 0 && spectrum == 0) append("Nothing readable found") else {
                val parts = listOfNotNull(
                    if (rows > 0) "$rows records ($added new)" else null,
                    if (fixes > 0) "$fixes positions" else null,
                    if (spectrum > 0) "$spectrum spectrum readings" else null)
                append("Read ").append(parts.joinToString(", "))
            }
            note?.let { append(". ").append(it) }
        }
    }

    private inner class Running(val id: String, val adapter: SourceAdapter, val transport: ReceiveTransport, val label: String) {
        var state = LinkState.CONNECTING
        var detail = ""
        var received = 0
        var lastMs: Long? = null
        var note: String? = null
        var lastFix: SourceFix? = null
        var stopped = false
        val decoder: SourceDecoder = adapter.decoder(
            DecoderContext(id, transport.transport.name.lowercase(), label, "live:$id", clock::wallMs),
            object : SourceSink {
                override fun observation(o: ExternalObservation) { received++; lastMs = o.receiveMs; queue(if (adapter.receiverAtStation) stamp(o) else o) }
                override fun fix(f: SourceFix) { lastFix = f; onSourceFix?.invoke(id, f) }
                override fun spectrum(s: SpectrumSample) { addSpectrum(s) }
                override fun note(text: String) { note = text }
            })
        fun status() = Status(id, adapter.id, label, transport.transport, state, detail, received, lastMs, adapter.declared,
            decoder.discovered.toSet(), note, lastFix)
    }

    private val running = LinkedHashMap<String, Running>()
    private val pending = ArrayList<ExternalObservation>()
    private var nextId = 1
    private val _statuses = MutableStateFlow<List<Status>>(emptyList())
    val statuses: StateFlow<List<Status>> = _statuses
    private val _spectrum = MutableStateFlow<List<SpectrumSample>>(emptyList())
    /** Recent spectrum or noise readings from all sources (newest last, at most [MAX_SPECTRUM]). In memory only. */
    val spectrum: StateFlow<List<SpectrumSample>> = _spectrum

    /** Rows dropped because the database kept failing and the queue was full. */
    var dropped = 0; private set
    var lastError: String? = null; private set

    /** Called with each receiver position a source reports (an external GPS); the station decides whether to use it. */
    var onSourceFix: ((sourceId: String, SourceFix) -> Unit)? = null

    private var lastFix: Fix? = null

    /** The station's current position, used to say where the receiver was when it heard something. */
    fun onFix(f: Fix) { lastFix = f.takeIf { it.source != FixSource.SIMULATED && it.source != FixSource.MOCK } }
    fun clearFix() { lastFix = null }

    /** Starts [adapter] reading from [transport]. Returns the new source's id. */
    fun start(adapter: SourceAdapter, transport: ReceiveTransport, label: String = "${adapter.label} · ${transport.description}"): String {
        require(transport.transport in adapter.transports) { "${adapter.label} does not read from ${transport.transport.label}" }
        require(transport.transport != SourceTransport.FILE) { "Use replay() for saved files" }
        val id = "src${nextId++}"
        val r = Running(id, adapter, transport, label)
        running[id] = r
        publish()
        transport.start(object : ReceiveTransport.Listener {
            override fun onState(state: LinkState, detail: String) {
                if (r.stopped) return
                r.state = state; r.detail = detail
                if (state == LinkState.DISCONNECTED || state == LinkState.FAILED) guard(r) { r.decoder.finish() }
                publish()
            }
            override fun onBytes(data: ByteArray, len: Int) {
                if (r.stopped) return
                guard(r) { r.decoder.feed(data, len) }
            }
        })
        return id
    }

    fun stop(id: String) {
        val r = running.remove(id) ?: return
        r.stopped = true
        runCatching { r.transport.close() }
        publish()
    }

    fun stopAll() = running.keys.toList().forEach { stop(it) }

    /** Reads a saved file through [adapter]'s decoder in one go and stores the rows. Positions are never stamped on file rows. */
    fun replay(adapter: SourceAdapter, bytes: ByteArray, fileName: String): ReplayResult {
        require(SourceTransport.FILE in adapter.transports) { "${adapter.label} cannot read saved files" }
        val sha = Sha256.hex(bytes)
        val rows = ArrayList<ExternalObservation>(); var fixes = 0; var spec = 0; var note: String? = null
        val d = adapter.decoder(DecoderContext("file-${sha.take(8)}", "file", fileName, sha, clock::wallMs), object : SourceSink {
            override fun observation(o: ExternalObservation) { rows += o }
            override fun fix(f: SourceFix) { fixes++ }
            override fun spectrum(s: SpectrumSample) { spec++; addSpectrum(s) }
            override fun note(text: String) { note = text }
        })
        d.feed(bytes, bytes.size); d.finish()
        val added = if (rows.isEmpty()) emptySet() else store.insertExternal(rows)
        return ReplayResult(rows.size, added.size, fixes, spec, note)
    }

    /** Call about once per second on the main thread: writes queued rows and refreshes [statuses]. */
    fun tick() {
        if (pending.isNotEmpty()) {
            val batch = pending.toList()
            try { store.insertExternal(batch); pending.clear(); lastError = null }
            catch (e: Exception) { lastError = e.message ?: e::class.simpleName }
        }
        publish()
    }

    private fun queue(o: ExternalObservation) {
        if (pending.size >= MAX_PENDING) { pending.removeAt(0); dropped++ }
        pending += o
    }

    /** Where the receiver was: only for rows heard on the user's own radio, and only from a fix no older than [FIX_MAX_AGE_MS]. */
    private fun stamp(o: ExternalObservation): ExternalObservation {
        val f = lastFix ?: return o
        if (o.provenance != Provenance.LOCAL_RADIO || o.observerLat != null) return o
        val t = o.receiveMs ?: return o
        if (kotlin.math.abs(t - f.wallMs) > FIX_MAX_AGE_MS) return o
        return o.copy(observerLat = f.lat, observerLon = f.lon)
    }

    private fun addSpectrum(s: SpectrumSample) {
        val l = _spectrum.value
        _spectrum.value = (if (l.size >= MAX_SPECTRUM) l.drop(l.size - MAX_SPECTRUM + 1) else l) + s
    }

    private fun guard(r: Running, block: () -> Unit) {
        try { block() } catch (e: Exception) {
            r.state = LinkState.FAILED; r.detail = "Stopped: could not read the data (${e.message ?: e::class.simpleName})"
            r.stopped = true; runCatching { r.transport.close() }
            publish()
        }
    }

    private fun publish() { _statuses.value = running.values.map { it.status() } }

    companion object {
        const val MAX_PENDING = 20_000
        const val MAX_SPECTRUM = 4_000
        const val FIX_MAX_AGE_MS = 30_000L
    }
}
