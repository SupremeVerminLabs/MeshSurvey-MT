package meshsurvey.core.fleet

import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.NodeRecord

/**
 * Fleet health (Field Edition): every node your radio knows, with a plain verdict for each one from what was last heard
 * (age, battery, channel use, its own airtime, signal and hops). Nothing is sent: this reads the radio's node list only.
 */
object Fleet {
    enum class Health(val label: String) { PROBLEM("Needs a look"), WATCH("Keep an eye on"), OK("Fine"), UNKNOWN("Not enough heard") }

    enum class Flag(val label: String, val bad: Boolean) {
        SILENT("Not heard for over 6 hours", true),
        QUIET("Not heard for over 2 hours", false),
        LOW_BATTERY("Battery under 15 %", true),
        BATTERY("Battery under 35 %", false),
        BUSY("Channel over 40 % busy", true),
        BUSY_SOME("Channel over 25 % busy", false),
        CHATTY("Sends over 10 % of the time", false),
        WEAK("Weak signal here (under -10 dB)", false),
        FAR("3 or more hops away", false),
        INTERNET("Heard through the internet, not over the air", false),
    }

    data class Row(
        val num: Long,
        val name: String,
        val role: String?,
        val infrastructure: Boolean,
        /** Seconds since last heard (null = never). */
        val ageS: Long?,
        val snr: Float?,
        val hops: Int?,
        val battery: Int?,
        val voltage: Float?,
        val channelPct: Float?,
        val airTxPct: Float?,
        val flags: List<Flag>,
        val health: Health,
    ) {
        val ageText: String get() = ageS?.let { age(it) } ?: "never"
    }

    /** Roles that carry other people's traffic: routers and repeaters (Meshtastic) and MeshCore repeaters / room servers. */
    private val INFRA_ROLES = setOf(2, 3, 4, 11)

    fun isInfrastructure(n: NodeRecord): Boolean = n.role in INFRA_ROLES

    fun row(n: NodeRecord, nowS: Long): Row {
        val ageS = n.lastHeard?.takeIf { it > 0 }?.let { (nowS - it).coerceAtLeast(0) }
        val m = n.metrics
        val flags = buildList {
            when {
                ageS != null && ageS > 6 * 3600 -> add(Flag.SILENT)
                ageS != null && ageS > 2 * 3600 -> add(Flag.QUIET)
            }
            m?.batteryLevel?.takeIf { it in 0..100 }?.let { if (it < 15) add(Flag.LOW_BATTERY) else if (it < 35) add(Flag.BATTERY) }
            m?.channelUtilization?.let { if (it > 40f) add(Flag.BUSY) else if (it > 25f) add(Flag.BUSY_SOME) }
            m?.airUtilTx?.let { if (it > 10f) add(Flag.CHATTY) }
            if (!n.viaMqtt) n.snr?.let { if (it < -10f) add(Flag.WEAK) }
            n.hopsAway?.let { if (it >= 3) add(Flag.FAR) }
            if (n.viaMqtt) add(Flag.INTERNET)
        }
        val health = when {
            flags.any { it.bad } -> Health.PROBLEM
            ageS == null && m == null -> Health.UNKNOWN
            flags.any { it != Flag.INTERNET && it != Flag.FAR } -> Health.WATCH
            else -> Health.OK
        }
        return Row(n.num, n.longName ?: n.shortName ?: MeshEnums.nodeId(n.num), n.role?.let { MeshEnums.role(it) }, isInfrastructure(n),
            ageS, n.snr, n.hopsAway, m?.batteryLevel, m?.voltage, m?.channelUtilization, m?.airUtilTx, flags, health)
    }

    /** Rows sorted with problems first, then watch, then fine, each by most recently heard; [myNum] (your own radio) is left out. */
    fun rows(nodes: Collection<NodeRecord>, nowS: Long, onlyInfrastructure: Boolean, myNum: Long? = null): List<Row> =
        nodes.asSequence().filter { it.num != myNum && (!onlyInfrastructure || isInfrastructure(it)) }
            .map { row(it, nowS) }
            .sortedWith(compareBy<Row> { it.health.ordinal }.thenBy { it.ageS ?: Long.MAX_VALUE })
            .toList()

    data class Summary(val total: Int, val problems: Int, val watch: Int, val ok: Int, val unknown: Int, val heardLastHour: Int)

    fun summary(rows: List<Row>) = Summary(rows.size, rows.count { it.health == Health.PROBLEM }, rows.count { it.health == Health.WATCH },
        rows.count { it.health == Health.OK }, rows.count { it.health == Health.UNKNOWN }, rows.count { (it.ageS ?: Long.MAX_VALUE) <= 3600 })

    fun age(s: Long): String = when {
        s < 90 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 48 * 3600 -> "${s / 3600} h ago"
        else -> "${s / 86400} days ago"
    }

    /** Made-up nodes for the demo and the screenshots (never real ones). */
    fun demoNodes(nowS: Long): List<NodeRecord> {
        fun n(num: Long, long: String, short: String, role: Int, ageS: Long?, snr: Float?, hops: Int?, batt: Int?, v: Float?, ch: Float?, air: Float?, mqtt: Boolean = false) =
            NodeRecord(num, "!" + num.toString(16), long, short, 43, role, null, null, ageS?.let { nowS - it }, snr, hops, mqtt,
                if (batt != null || ch != null) meshsurvey.core.proto.DeviceMetricsInfo(batt, v, ch, air) else null)
        return listOf(
            n(0x0d000001, "Hilltop Router", "HILL", 2, 420, 6.5f, 0, 101, 5.1f, 18.2f, 3.1f),
            n(0x0d000002, "Ridge North", "RDGN", 11, 9 * 3600, -12.0f, 1, 9, 3.41f, 12.0f, 1.0f),
            n(0x0d000003, "Water Tower", "WTWR", 2, 1500, 2.0f, 0, 62, 3.9f, 44.5f, 6.2f),
            n(0x0d000004, "Trailhead Repeater", "TRHD", 4, 3 * 3600, -6.0f, 2, 31, 3.62f, 21.0f, 2.2f),
            n(0x0d000005, "Valley Relay", "VLLY", 11, 200, 9.0f, 0, 88, 4.05f, 14.0f, 12.4f),
            n(0x0d000006, "Base Camp", "BASE", 12, 60, 11.0f, 0, 101, 5.0f, 16.0f, 0.8f),
            n(0x0d000007, "Pocket Tracker", "PKT1", 5, 900, -3.0f, 1, 74, 3.95f, null, null),
            n(0x0d000008, "City Gateway", "CITY", 2, 600, null, 4, null, null, null, null, mqtt = true),
        )
    }
}
