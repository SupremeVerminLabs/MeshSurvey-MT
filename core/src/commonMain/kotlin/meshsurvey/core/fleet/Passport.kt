package meshsurvey.core.fleet

import kotlin.random.Random

/**
 * Repeater Passport: planned versus installed hardware for each install, a printable tag, and service runs.
 *
 * The record's own fields (height, antenna, power, parts, firmware) are the **plan**. An install is recorded only when the
 * operator confirms it ([confirmInstall]), which appends a [Revision]; editing the plan, adding a photo or a note, or a node
 * being heard never rewrites an earlier install. [copyToPlan] brings an old install back as the plan without touching the
 * installed history. Older records without installs stay as they are: the next confirmation records the first one, and
 * nothing is made up for the time before.
 */
object Passport {
    enum class Field(val label: String) { HEIGHT("Antenna height"), ANTENNA("Antenna and cable"), POWER("Power"), PARTS("Boards and modules"), FIRMWARE("Firmware") }

    fun hasHardware(d: Deployment) = d.heightM != null || d.antenna.isNotBlank() || d.power.isNotBlank() || d.parts.isNotBlank() || d.firmware.isNotBlank()

    fun latest(d: Deployment): Revision? = d.installed.maxByOrNull { it.n }

    /** Fields where the plan differs from the latest install (every filled field when nothing is installed yet). */
    fun differences(d: Deployment): List<Field> {
        val r = latest(d)
        fun same(a: String, b: String?) = a.trim() == (b ?: "").trim()
        return buildList {
            if (r == null) {
                if (d.heightM != null) add(Field.HEIGHT); if (d.antenna.isNotBlank()) add(Field.ANTENNA); if (d.power.isNotBlank()) add(Field.POWER)
                if (d.parts.isNotBlank()) add(Field.PARTS); if (d.firmware.isNotBlank()) add(Field.FIRMWARE)
            } else {
                if (d.heightM != r.heightM) add(Field.HEIGHT); if (!same(d.antenna, r.antenna)) add(Field.ANTENNA); if (!same(d.power, r.power)) add(Field.POWER)
                if (!same(d.parts, r.parts)) add(Field.PARTS); if (!same(d.firmware, r.firmware)) add(Field.FIRMWARE)
            }
        }
    }

    /** Appends the plan as the next installed revision. Only call after the operator confirmed it. */
    fun confirmInstall(d: Deployment, nowMs: Long, note: String = ""): Deployment {
        val n = (latest(d)?.n ?: 0) + 1
        return d.copy(installed = d.installed + Revision(n, nowMs, d.heightM, d.antenna.trim(), d.power.trim(), d.parts.trim(), d.firmware.trim(), note.trim().take(200)))
    }

    /** A new record: when it has a plan, the plan is recorded as installed revision R1 (the add form says so). */
    fun create(d: Deployment, nowMs: Long): Deployment = if (hasHardware(d) && d.installed.isEmpty()) confirmInstall(d, d.installedMs.takeIf { it > 0 } ?: nowMs, "First install") else d

    /** The plan becomes revision [r] again. The installed history and the install pointer do not move. */
    fun copyToPlan(d: Deployment, r: Revision): Deployment = d.copy(heightM = r.heightM, antenna = r.antenna, power = r.power, parts = r.parts, firmware = r.firmware)

    fun summary(r: Revision): String = listOfNotNull(r.parts.ifBlank { null }, r.antenna.ifBlank { null }, r.heightM?.let { "${trim(it)} m" },
        r.power.ifBlank { null }, r.firmware.ifBlank { null }?.let { "firmware $it" }).joinToString(" · ").ifBlank { "no details recorded" }

    // ---- tags ----

    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"   // Crockford base 32: no I, L, O, U

    /** A random lookup id like MS-7K3P-Q9WD. It says nothing about the site and unlocks nothing. */
    fun newTag(random: Random = Random.Default): String {
        val c = (1..8).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        return "MS-${c.substring(0, 4)}-${c.substring(4)}"
    }

    /** Normalises typed or scanned text: case, spaces and dashes don't matter, and O/I/L read as 0/1/1. */
    fun normalTag(text: String): String = text.uppercase().filter { it.isLetterOrDigit() }.removePrefix("MS")
        .map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }.joinToString("")

    /** Records whose tag matches [text]; more than one means a duplicate tag to fix. */
    fun findTag(list: List<Deployment>, text: String): List<Deployment> {
        val want = normalTag(text)
        if (want.length < 4) return emptyList()
        return list.filter { d -> d.tag?.let { normalTag(it) == want } == true }
    }

    fun duplicateTags(list: List<Deployment>): Set<String> =
        list.mapNotNull { it.tag?.let(::normalTag) }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    // ---- service runs ----

    /** Spares as written, identical descriptions (ignoring case and spaces) grouped with the sites that list them. No quantities are inferred. */
    fun spares(sites: List<Deployment>): List<Pair<String, List<String>>> =
        sites.flatMap { d -> d.spares.map { it.trim() to d.name } }.filter { it.first.isNotEmpty() }
            .groupBy { it.first.lowercase().replace(Regex("\\s+"), " ") }
            .map { (_, v) -> v.first().first to v.map { it.second }.distinct() }
            .sortedBy { it.first.lowercase() }

    /** A combined, private list for one trip to [sites]: where, what's up there now, open tasks, then spares to bring. */
    fun serviceRun(sites: List<Deployment>, nowMs: Long, fmt: (Long) -> String): String = buildString {
        appendLine("MeshSurvey service run · ${fmt(nowMs)}")
        appendLine("PRIVATE: contains site descriptions and access notes. Don't post it.")
        sites.forEachIndexed { i, d ->
            appendLine()
            appendLine("${i + 1}. ${d.name}" + (d.tag?.let { " [$it]" } ?: ""))
            if (d.site.isNotBlank()) appendLine("   Where: ${d.site}")
            val la = d.lat; val lo = d.lon
            if (la != null && lo != null) appendLine("   Position: ${round5(la)}, ${round5(lo)}")
            if (d.notes.isNotBlank()) appendLine("   Access: ${d.notes}")
            appendLine("   Up there now: " + (latest(d)?.let { "R${it.n} (${fmt(it.ms)}): ${summary(it)}" } ?: "no confirmed install on record"))
            val diff = differences(d)
            if (latest(d) != null && diff.isNotEmpty()) appendLine("   Planned change: " + diff.joinToString(", ") { it.label.lowercase() })
            appendLine("   Last visit: ${fmt(d.lastSeenInPersonMs)}")
            val open = d.tasks.filter { !it.done }
            if (open.isEmpty()) appendLine("   Tasks: none open") else open.forEach { appendLine("   [ ] ${it.text}") }
        }
        val sp = spares(sites)
        appendLine()
        appendLine("Spares to bring (as written; check quantities yourself):")
        if (sp.isEmpty()) appendLine("   none listed")
        sp.forEach { (what, where) -> appendLine("   [ ] $what (${where.joinToString(", ")})") }
    }

    /** The public tag: the lookup id only. No position, channel, keys or serials. */
    fun tagText(d: Deployment): String = "MeshSurvey node tag\n${d.tag ?: "(no tag yet)"}\nOwner keeps the records. This tag unlocks nothing."

    private fun round5(v: Double) = (kotlin.math.round(v * 1e5) / 1e5).toString()
    private fun trim(v: Double) = if (v == kotlin.math.floor(v)) v.toLong().toString() else v.toString()
}
