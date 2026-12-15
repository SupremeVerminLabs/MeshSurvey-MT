package meshsurvey.core.fleet

import meshsurvey.core.admin.RemoteConfig
import meshsurvey.core.admin.RemoteEdit
import meshsurvey.core.admin.RemoteField

/**
 * Settings backups for remote nodes (Field Edition). A backup is only the settings this app can change remotely
 * ([RemoteField]), read from a node you administer; no keys, channels or positions are kept. Backups live in this app's
 * own database, never in a file you share unless you export one yourself.
 *
 * Restore never sends anything by itself: it makes the list of changes ([restorePlan]) that the normal remote-settings
 * review shows, naming the node, before anything goes out.
 */
object ConfigBackups {
    const val META = "fleet_backups"
    const val MAX = 40

    data class Backup(val node: Long, val takenMs: Long, val label: String, val values: Map<RemoteField, Long>, val firmware: String? = null)

    /** A backup from the config sections the node sent this session; fields of a section it did not send are left out. */
    fun take(node: Long, sections: Map<Int, ByteArray>, nowMs: Long, label: String, firmware: String? = null): Backup? {
        val values = RemoteField.entries.mapNotNull { f -> sections[f.section]?.let { f to RemoteConfig.current(f, it) } }.toMap()
        return if (values.isEmpty()) null else Backup(node, nowMs, clean(label), values, firmware?.let(::clean))
    }

    private fun clean(s: String) = s.replace(Regex("[|;=\\n\\r\\t]"), " ").trim().take(40)

    /** One line per backup: node;ms;label;firmware;FIELD=value,... (labels never contain the separators). */
    fun encode(list: List<Backup>): String = list.takeLast(MAX).joinToString("\n") { b ->
        listOf(b.node.toString(), b.takenMs.toString(), b.label, b.firmware ?: "",
            b.values.entries.sortedBy { it.key.ordinal }.joinToString(",") { "${it.key.name}=${it.value}" }).joinToString(";")
    }

    fun decode(s: String?): List<Backup> = s.orEmpty().lineSequence().mapNotNull { line ->
        val p = line.split(';')
        if (p.size != 5) return@mapNotNull null
        val node = p[0].toLongOrNull() ?: return@mapNotNull null
        val ms = p[1].toLongOrNull() ?: return@mapNotNull null
        val values = p[4].split(',').mapNotNull { kv ->
            val (k, v) = kv.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            val f = RemoteField.entries.firstOrNull { it.name == k } ?: return@mapNotNull null
            v.toLongOrNull()?.let { f to it }
        }.toMap()
        if (values.isEmpty()) null else Backup(node, ms, p[2], values, p[3].ifEmpty { null })
    }.toList()

    fun add(list: List<Backup>, b: Backup): List<Backup> = (list + b).takeLast(MAX)
    fun remove(list: List<Backup>, b: Backup): List<Backup> = list.filterNot { it == b }

    data class DiffRow(val field: RemoteField, val left: Long?, val right: Long?) {
        val differs: Boolean get() = left != null && right != null && left != right
        fun leftText() = left?.let { RemoteConfig.show(field, it) } ?: "not read"
        fun rightText() = right?.let { RemoteConfig.show(field, it) } ?: "not read"
    }

    /** Side by side, every setting either side has. */
    fun diff(left: Map<RemoteField, Long>, right: Map<RemoteField, Long>): List<DiffRow> =
        RemoteField.entries.filter { it in left || it in right }.map { DiffRow(it, left[it], right[it]) }

    /** Current values the node reported in [sections]. */
    fun current(sections: Map<Int, ByteArray>): Map<RemoteField, Long> =
        RemoteField.entries.mapNotNull { f -> sections[f.section]?.let { f to RemoteConfig.current(f, it) } }.toMap()

    data class Plan(val edits: List<RemoteEdit>, val skipped: List<Pair<RemoteField, String>>)

    /**
     * The changes that would put the node back to [backup], from what it reports now. Settings the node did not send, or
     * whose saved value is not one the app offers, are skipped with a reason. The result still goes through
     * [RemoteConfig.check] and the confirmation before anything is sent.
     */
    fun restorePlan(backup: Backup, sections: Map<Int, ByteArray>): Plan {
        val edits = ArrayList<RemoteEdit>(); val skipped = ArrayList<Pair<RemoteField, String>>()
        for ((f, want) in backup.values.entries.sortedBy { it.key.ordinal }) {
            val raw = sections[f.section]
            when {
                raw == null -> skipped += f to "read the node's ${f.part.label.lowercase()} first"
                want !in RemoteConfig.choices(f) -> skipped += f to "${RemoteConfig.show(f, want)} can't be set from here"
                RemoteConfig.current(f, raw) != want -> edits += RemoteEdit(f, RemoteConfig.current(f, raw), want)
            }
        }
        return Plan(edits, skipped)
    }
}
