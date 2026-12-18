package meshsurvey.ui.quick

/**
 * Settings > Quick checks: a short run of frames drawn from fixed sample data, each voted Looks right or Something's off, so a
 * tester can check a build on a real screen in a minute or two. Nothing here reads or writes a radio. Votes stay on this device
 * until the tester copies them out.
 */
object QuickChecks {
    enum class Verdict(val label: String) { RIGHT("Looks right"), OFF("Something's off") }

    /** One frame to look at: [look] says in one line what a right result looks like. */
    data class Check(val id: String, val title: String, val look: String)

    val all = listOf(
        Check("galaxy.filled", "Galaxy, filled",
            "The galaxy turns and dashed grey links are guesses. Tick Show only observed paths: the dashed links go. Untick: they come back."),
        Check("galaxy.clip", "5 second clip",
            "Press the film button at the top, pick 5 s and start. A bar fills, then a line under the picture says the clip was made."),
        Check("intro", "First-launch galaxy",
            "Press Play. A galaxy turns for about 2 seconds with MeshSurvey under it, then goes. Skip or a tap ends it at once."),
        Check("study.waterfall", "Signal waterfall",
            "Rows of packets by SNR roll in, newest in front. Pause stops it and Play starts it again."),
        Check("study.outage", "What breaks",
            "Hill 3 goes off part way through and comes back. Cut-off nodes turn red, rerouted ones take another path, and the counts agree."),
        Check("study.split", "Two-radio split",
            "Packets drop into A only, Both and B only. The left-out ones sit apart. Counts above match what you see."),
        Check("study.ridge", "How high to clear the ridge",
            "The antenna at Ridge site rises step by step until the path clears. The label says how many metres short it is until then."),
        Check("study.trail", "Replay trail",
            "A strip of the hour with a gap where GPS was missing. Tap anywhere on it: the time under it jumps there."),
        Check("study.winter", "Winter sun",
            "The sun crosses the short day above its hours, and the harvest and battery follow it. Sunrise and sunset sit at the arc's ends."),
        Check("study.skyline", "Site compass",
            "Sites S1 to S3 sit at their bearings while the view sweeps round, as no compass is used here. Each site is named."),
    )

    /** What the app knows about where the check ran. Filled in by the app, never typed by the tester. */
    data class Device(val build: String, val platform: String, val widthDp: Int, val heightDp: Int, val reducedMotion: Boolean)

    /** One vote. [fps] is the frame rate the screen reached while the check was up, when it was measured. */
    data class Result(val id: String, val verdict: Verdict, val note: String, val build: String, val ms: Long, val fps: Int?)

    /** Most votes kept, newest last: older ones drop off so the saved list stays small. */
    const val KEEP = 200

    /** The newest vote for [id] on [build], if any. */
    fun latest(list: List<Result>, id: String, build: String) = list.lastOrNull { it.id == id && it.build == build }

    /** Adds [r], replacing an earlier vote on the same check and build. */
    fun record(list: List<Result>, r: Result) = (list.filterNot { it.id == r.id && it.build == r.build } + r).takeLast(KEEP)

    fun done(list: List<Result>, build: String) = all.count { latest(list, it.id, build) != null }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")
    private fun unesc(s: String): String {
        val b = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                b.append(when (s[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i + 1] }); i += 2
            } else { b.append(c); i++ }
        }
        return b.toString()
    }

    /** One vote a line, fields split by tabs (a note's own tabs and line breaks are escaped). */
    fun encode(list: List<Result>) = list.joinToString("\n") {
        listOf(esc(it.id), it.verdict.name, esc(it.note), esc(it.build), it.ms.toString(), it.fps?.toString() ?: "").joinToString("\t")
    }

    /** Reads what [encode] wrote; a damaged line is skipped, never guessed at. */
    fun decode(s: String?): List<Result> = s.orEmpty().split('\n').mapNotNull { line ->
        val c = line.split('\t')
        if (c.size != 6) return@mapNotNull null
        val v = Verdict.entries.firstOrNull { it.name == c[1] } ?: return@mapNotNull null
        val ms = c[4].toLongOrNull() ?: return@mapNotNull null
        Result(unesc(c[0]), v, unesc(c[2]), unesc(c[3]), ms, c[5].toIntOrNull())
    }

    /** The text Copy results puts on the clipboard: the device, then every check on this build, voted or not. */
    fun report(d: Device, list: List<Result>): String = buildString {
        appendLine("MeshSurvey quick checks")
        appendLine("Build ${d.build} on ${d.platform}, screen ${d.widthDp} x ${d.heightDp} dp, reduced motion ${if (d.reducedMotion) "on" else "off"}")
        appendLine("${done(list, d.build)} of ${all.size} checked")
        all.forEach { c ->
            val r = latest(list, c.id, d.build)
            val line = when {
                r == null -> "not checked"
                r.verdict == Verdict.RIGHT -> "looks right"
                r.note.isBlank() -> "something's off"
                else -> "something's off: ${r.note.trim()}"
            }
            appendLine("- ${c.title}: $line${r?.fps?.let { " ($it fps)" } ?: ""}")
        }
        append("Sample data only. No radio was read or written.")
    }
}
