package meshsurvey.core.hardware

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A build's parts list for other tools: one record per catalog part (however many slots it takes), with the maker's direct
 * links, its slots and, where a catalog pack gives one, the un-separated child-to-base transform for each slot. It lists
 * placement only: nothing in it says the parts work together electrically or with any firmware.
 */
object BuildExport {
    /** Known combinations a part needs, by catalog id: the parts it can't go without, and the plain reason. */
    private val REQUIRES = mapOf("rak13302" to (setOf("rak3401") to "RAK13302 only works with a RAK3401 core (RAK's installation guide)"))

    /** Plain warnings about the build's parts, from the few rules known; an empty list doesn't mean the build works. */
    fun warnings(b: NodeBuild): List<String> {
        val ids = b.lines.map { it.itemId.lowercase() }.toSet()
        return REQUIRES.mapNotNull { (id, rule) -> if (id in ids && rule.first.none { it in ids }) "${rule.second}, and this build has none." else null }
    }

    fun json(b: NodeBuild, cat: HardwareCatalog, mounts: (String) -> Map<String, DoubleArray>): String = buildJsonObject {
        put("format", "meshsurvey-build-export"); put("version", 1); put("name", b.name); put("units", "m")
        put("matrix", "row-major 4x4 acting on column vectors, child part to base, assembled (not separated)")
        b.lines.firstOrNull { cat[it.itemId]?.category == HwCategory.BASEBOARD }?.let { put("base", it.itemId) }
        put("parts", buildJsonArray {
            for ((id, lines) in b.lines.groupBy { it.itemId }) {
                val item = cat[id]
                add(buildJsonObject {
                    put("id", id)
                    item?.let { put("manufacturer", it.manufacturer); put("model", it.model); if (it.summary.isNotBlank()) put("name", it.summary) }
                        ?: put("unknown", "not in this device's catalog")
                    put("qty", lines.sumOf { it.qty })
                    val m = mounts(id)
                    put("slots", buildJsonArray {
                        for (l in lines) l.slot?.let { slot ->
                            add(buildJsonObject {
                                put("slot", slot)
                                m[slot]?.let { t -> put("matrix", buildJsonArray { for (r in 0..3) add(buildJsonArray { for (c in 0..3) add(JsonPrimitive(t[r * 4 + c])) }) }) }
                            })
                        }
                    })
                    item?.sizeMm?.let { s -> put("sizeMm", buildJsonArray { s.forEach { add(JsonPrimitive(it)) } }) }
                    put("links", buildJsonArray {
                        item?.links?.filter { !it.affiliate }?.forEach { l -> add(buildJsonObject { put("label", l.label); put("url", l.url) }) }
                    })
                })
            }
        })
        put("warnings", buildJsonArray { warnings(b).forEach { add(JsonPrimitive(it)) } })
        put("notes", buildJsonArray {
            add(JsonPrimitive("Placement estimates only: fit, wiring, power and firmware aren't checked."))
            add(JsonPrimitive("Links go straight to each maker's page; prices, stock and revisions aren't included."))
        })
    }.toString()
}
