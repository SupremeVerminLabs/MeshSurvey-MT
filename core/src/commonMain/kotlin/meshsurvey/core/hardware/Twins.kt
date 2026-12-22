package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import meshsurvey.core.fleet.ConfigBackups
import meshsurvey.core.fleet.Deployment
import meshsurvey.core.fleet.FeedLine
import meshsurvey.core.fleet.Passport
import meshsurvey.core.proto.NodeRecord

/**
 * Digital twins: a real radio tied to a virtual build. A twin is an install record (from Deployments, with its installs,
 * photos, visits and firmware) or a node the radio knows, linked to a node builder build by the user. The links live in the
 * app's database beside the install records under their own key, so older records simply have none. Reading a twin only
 * reads: nothing here sends anything to a radio or changes the install history.
 */
object Twins {
    const val META_KEY = "builder_twins"
    private val json = Json { ignoreUnknownKeys = true }

    /** Which build each install record ([byDeployment], by record id) or known node ([byNode], by node number) is linked to. */
    data class Links(val byDeployment: Map<Long, String> = emptyMap(), val byNode: Map<Long, String> = emptyMap()) {
        fun linkDeployment(id: Long, build: String?) = copy(byDeployment = if (build == null) byDeployment - id else byDeployment + (id to build))
        fun linkNode(num: Long, build: String?) = copy(byNode = if (build == null) byNode - num else byNode + (num to build))
        /** Drops links to builds that no longer exist. */
        fun prune(buildIds: Set<String>) = Links(byDeployment.filterValues { it in buildIds }, byNode.filterValues { it in buildIds })
    }

    fun encode(l: Links): String = buildJsonObject {
        put("version", 1)
        put("deployments", buildJsonObject { l.byDeployment.forEach { (k, v) -> put(k.toString(), v) } })
        put("nodes", buildJsonObject { l.byNode.forEach { (k, v) -> put(k.toString(), v) } })
    }.toString()

    fun decode(text: String?): Links {
        val o = runCatching { json.parseToJsonElement(text ?: return Links()) as JsonObject }.getOrNull() ?: return Links()
        fun map(k: String) = (o[k] as? JsonObject)?.mapNotNull { (key, v) -> key.toLongOrNull()?.let { n -> (v as? JsonPrimitive)?.contentOrNull?.let { n to it } } }?.toMap() ?: emptyMap()
        return Links(map("deployments"), map("nodes"))
    }

    /** One twin as shown: where its facts come from, in plain words, with null where nothing is recorded. */
    class Twin(
        val key: String,
        val title: String,
        val deployment: Deployment?,
        val nodeNum: Long?,
        val node: NodeRecord?,
        val build: NodeBuild?,
    )

    /**
     * Every install record (live ones first), then linked nodes that have no install record. [builds] and [nodes] are looked
     * up by id and number; a link to a build that's gone shows as no build.
     */
    fun list(deployments: List<Deployment>, links: Links, builds: List<NodeBuild>, nodes: Map<Long, NodeRecord>): List<Twin> {
        val byId = builds.associateBy { it.id }
        val out = mutableListOf<Twin>()
        for (d in deployments.sortedWith(compareBy<Deployment> { it.retired }.thenBy { it.name.lowercase() })) {
            val build = links.byDeployment[d.id]?.let(byId::get) ?: d.nodeNum?.let { links.byNode[it] }?.let(byId::get)
            out += Twin("d${d.id}", d.name.ifBlank { "Install ${d.id}" }, d, d.nodeNum, d.nodeNum?.let(nodes::get), build)
        }
        val covered = deployments.mapNotNull { it.nodeNum }.toSet()
        for ((num, buildId) in links.byNode) if (num !in covered) {
            val n = nodes[num]
            out += Twin("n$num", n?.longName ?: n?.shortName ?: "Node !${num.toString(16)}", null, num, n, byId[buildId])
        }
        return out
    }

    /**
     * The facts for one twin, in the order the screen shows them: hardware, firmware, place, photos and visits, power and
     * environment as last heard, antenna, coverage as last heard, and configuration history. [nowS] is wall time in seconds.
     */
    fun facts(t: Twin, cat: HardwareCatalog, feed: FeedLine?, backups: List<ConfigBackups.Backup>, nowS: Long): List<Pair<String, String?>> = buildList {
        val d = t.deployment
        val latest = d?.let { Passport.latest(it) }
        add("Build" to t.build?.let { b -> b.name + " (" + b.lines.mapNotNull { cat[it.itemId]?.model }.take(4).joinToString(", ") + if (b.lines.size > 4) ", …)" else ")" })
        add("Parts as recorded" to (latest?.parts ?: d?.parts)?.ifBlank { null })
        add("Firmware" to ((latest?.firmware ?: d?.firmware)?.ifBlank { null } ?: backups.lastOrNull()?.firmware))
        add("Installed at" to d?.let { listOfNotNull(it.site.ifBlank { null }, if (it.lat != null && it.lon != null) "${round5(it.lat)}, ${round5(it.lon)}" else null).joinToString(" · ").ifBlank { null } })
        add("Antenna height" to (latest?.heightM ?: d?.heightM ?: t.build?.antennaHeightM)?.let { "${trim(it)} m" })
        add("Antenna" to (latest?.antenna ?: d?.antenna)?.ifBlank { null })
        add("Feed line" to feed?.takeIf { it.coax != null }?.let { f -> listOfNotNull(f.coax?.label, f.metres?.let { "${trim(it)} m" }, f.connectors?.let { "$it connectors" }).joinToString(", ") })
        add("Power" to (latest?.power ?: d?.power)?.ifBlank { null })
        add("Installs recorded" to d?.installed?.size?.takeIf { it > 0 }?.let { "$it (latest R${latest?.n})" })
        add("Photos" to d?.photos?.size?.takeIf { it > 0 }?.toString())
        add("Visits" to d?.visits?.size?.takeIf { it > 0 }?.let { n -> "$n, last ${daysAgo(nowS, d.visits.maxOf { it.ms } / 1000)}" })
        val node = t.node
        add("Last heard" to node?.lastHeard?.let { daysAgo(nowS, it) })
        add("Battery" to node?.metrics?.let { m -> listOfNotNull(m.batteryLevel?.let { if (it > 100) "on external power" else "$it %" }, m.voltage?.let { "${trim(it.toDouble())} V" }).joinToString(", ").ifBlank { null } })
        add("Channel busy" to node?.metrics?.channelUtilization?.let { "${trim(it.toDouble())} %" })
        add("Signal here" to node?.snr?.let { "SNR ${trim(it.toDouble())} dB" + (node.hopsAway?.let { h -> if (h == 0) ", heard directly" else ", $h hops away" } ?: "") })
        add("Settings backups" to backups.size.takeIf { it > 0 }?.let { "$it, newest ${daysAgo(nowS, backups.maxOf { it.takenMs } / 1000)}" })
    }

    private fun round5(d: Double) = kotlin.math.round(d * 100000) / 100000.0
    private fun trim(d: Double) = if (d == kotlin.math.floor(d)) d.toLong().toString() else (kotlin.math.round(d * 10) / 10.0).toString()
    private fun daysAgo(nowS: Long, s: Long): String {
        val age = (nowS - s).coerceAtLeast(0)
        return when {
            age < 3600 -> "${age / 60} min ago"
            age < 86400 -> "${age / 3600} h ago"
            else -> "${age / 86400} days ago"
        }
    }
}
