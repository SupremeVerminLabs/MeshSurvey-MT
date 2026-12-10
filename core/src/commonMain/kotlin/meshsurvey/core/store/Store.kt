package meshsurvey.core.store

import meshsurvey.core.model.ImportRecord
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TestDevice
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.model.TxStatus

data class NodeName(val num: Long, val longName: String?, val shortName: String?, val role: String?) {
    val label: String get() = listOfNotNull(shortName, longName).joinToString(" · ").ifEmpty { meshsurvey.core.proto.MeshEnums.nodeId(num) }
}

/** Query filter shared by map, monitor and exports. Null = no constraint. */
data class ObsFilter(
    val fromMs: Long? = null,
    val toMs: Long? = null,
    val preset: String? = null,
    val minSnr: Double? = null,
    val minRssi: Int? = null,
    val maxAccuracyM: Double? = null,
    val fromNodes: Set<Long>? = null,
    val types: Set<PacketType>? = null,
    val sources: Set<Source>? = null,
    val sessionId: String? = null,
    /** Only receptions by this radio (node number); null = all receivers. */
    val receiverNode: Long? = null,
    /** "meshtastic" or "meshcore"; null = both. */
    val protocol: String? = null,
    /** Only receptions heard directly from these nodes (group keys from [meshsurvey.core.map.Heard.group]); null = all. */
    val heardGroups: Set<String>? = null,
    /** Only receptions with exactly these heard_id values (e.g. "mt:!a4c62e61" = heard directly from that node). */
    val heardIds: Set<String>? = null,
    val withPositionOnly: Boolean = false,
    val bbox: DoubleArray? = null, // latMin, latMax, lonMin, lonMax
    val limit: Int? = null,
    /** Newest first (with [limit]: the most recent rows rather than the oldest). */
    val newestFirst: Boolean = false,
)
