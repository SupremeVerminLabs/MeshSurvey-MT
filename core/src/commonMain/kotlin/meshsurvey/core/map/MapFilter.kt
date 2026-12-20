package meshsurvey.core.map

enum class Metric { SNR, RSSI }
enum class TimeRange(val label: String, val ms: Long?) { HOUR("1 h", 3_600_000), DAY("24 h", 86_400_000), WEEK("7 d", 7 * 86_400_000L), ALL("All", null) }

data class MapFilter(
    val metric: Metric = Metric.SNR,
    val showGrid: Boolean = true,
    val showPoints: Boolean = false,
    val showTrack: Boolean = true,
    val showTests: Boolean = true,
    /** Receiver side: squares where test pings heard by this device were sent from (v3 pings carry the sender's square). */
    val showPingSenders: Boolean = true,
    /** Layer: active probes (MeshCore TX pings / discoveries / traces, Meshtastic channel pings / traceroutes) by outcome. */
    val showProbes: Boolean = true,
    val showAccuracy: Boolean = false,
    val cellM: Int = 250,
    val range: TimeRange = TimeRange.ALL,
    val preset: String? = null,
    val minSnr: Double? = null,
    val maxAccuracyM: Double? = null,
    val onlyMyDevices: Boolean = false,
    /** Only receptions by this radio; null = all of this device's radios (and imported data). */
    val receiverNode: Long? = null,
    /** "meshtastic" / "meshcore"; null = both (cells then mix protocols: coverage only, not a like-for-like comparison). */
    val protocol: String? = null,
    /** Layer: positions nodes advertise (MeshCore contacts/adverts, Meshtastic node database). */
    val showKnown: Boolean = true,
    /** Layer (off by default): positions from imported files of other networks (APRS, ChirpStack gateways), with source and age. */
    val showImported: Boolean = false,
    /** Layer: where each node was heard directly, one colour per node. */
    val showHeard: Boolean = false,
    /** Only these heard-from nodes (Heard.group keys) in tiles, points and layers; null = all. */
    val heardGroups: Set<String>? = null,
    /** Imported coverage prediction shown/compared (stored id); null = none. */
    val predictionId: Long? = null,
    /** Colour tiles by measured-vs-predicted instead of by measured signal (needs a transmitter chosen for the prediction). */
    val compare: Boolean = true,
    /** Draw the predicted coverage bands. */
    val showBands: Boolean = true,
    /** Allowance (dB) on each side of the predicted range before a cell counts as stronger/weaker. */
    val toleranceDb: Double = 6.0,
    /** Layer: combined community squares from the selected community server (Settings → Community). On by default for the community server; see CommunityLayer. */
    val showCommunity: Boolean = false,
    /** Absolute time window (History tab: one day); overrides [range] when set. */
    val window: LongRange? = null,
    /** What measured squares are coloured by (toolkit build; the stable build always uses SIGNAL). */
    val style: MapStyle = MapStyle.SIGNAL,
) {
    /**
     * Clears the filter fields only (review GUI-08): time range, preset, signal, GPS accuracy, own devices, receiver, protocol and
     * node selection. Layers, display choices, the prediction and an active replay window stay as the user set them.
     */
    fun withFiltersCleared(): MapFilter = copy(range = TimeRange.ALL, preset = null, minSnr = null, maxAccuracyM = null,
        onlyMyDevices = false, receiverNode = null, protocol = null, heardGroups = null)
}
