// Test-only signatures for offline compilation. EXCLUDE when compiling against :core.
package meshsurvey.core.topology

object Topology {
    enum class Kind { OBSERVED, REPORTED, INFERRED }

    data class Node(val id: String, val name: String?, val lat: Double?, val lon: Double?, val isYours: Boolean, val kind: String? = null) {
        val label: String get() = name ?: id.substringAfter(':')
    }

    data class Link(
        val from: String, val to: String, val kind: Kind,
        val count: Int, val firstMs: Long, val lastMs: Long,
        val bestSnr: Double?,
        val sources: Set<String>,
    )

    data class Graph(val nodes:List<Node>,val links:List<Link>,val unresolvedRelays:Int,val ambiguousRelays:Int)
}
