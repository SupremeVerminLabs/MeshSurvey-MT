package meshsurvey.core.projects

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Coverage replay (before and after): daily windows of a controlled coverage test (known sends and unique receipts per grid cell),
 * compared before and after a change. Only cells tested on both dates with enough sends are compared; a cell seen on one
 * date only is "missing", never a loss. The change is descriptive: it does not say the equipment or placement caused it.
 *
 * The exchange format is deliberately narrow (see [parse]); the importer checks shape and counts only and cannot verify how
 * the test was run.
 */
object CoverageReplay {
    const val HEADER = "date,series,x,y,sent,received"
    const val EXAMPLE_SERIES = "exercise"
    const val MAX_ROWS = 10_000
    const val MAX_DATES = 60
    const val MAX_EAST = 60
    const val MAX_NORTH = 40
    const val DEFAULT_THRESHOLD = 10

    /** The built-in training example (synthetic). Comparing its two dates gives 3 pairs, 2 missing, 1 thin, +5.0 pp. */
    val EXAMPLE: List<GridRow> = listOf(
        GridRow("2026-06-01", EXAMPLE_SERIES, 0, 0, 20, 10), GridRow("2026-06-01", EXAMPLE_SERIES, 0, 1, 20, 17),
        GridRow("2026-06-01", EXAMPLE_SERIES, 1, 0, 20, 6), GridRow("2026-06-01", EXAMPLE_SERIES, 1, 1, 20, 10),
        GridRow("2026-06-01", EXAMPLE_SERIES, 2, 0, 4, 2),
        GridRow("2026-06-02", EXAMPLE_SERIES, 0, 0, 20, 16), GridRow("2026-06-02", EXAMPLE_SERIES, 0, 1, 20, 14),
        GridRow("2026-06-02", EXAMPLE_SERIES, 1, 0, 20, 6), GridRow("2026-06-02", EXAMPLE_SERIES, 2, 1, 20, 10),
        GridRow("2026-06-02", EXAMPLE_SERIES, 2, 0, 20, 16),
    )

    sealed interface Parsed {
        data class Ok(val rows: List<GridRow>, val restoresExample: Boolean) : Parsed
        data class Bad(val line: Int, val reason: String) : Parsed
    }

    /**
     * Header `date,series,x,y,sent,received` in that order; YYYY-MM-DD dates; one case-sensitive series token without spaces;
     * integer east and north cell indexes; 1 to 1,000,000 known sends and 0 to sent unique receipts; no quoted fields; one row
     * per date and cell; 2 to 60 dates; at most 10,000 rows within a 60 × 40 cell extent. The series name "exercise" is kept
     * for the built-in example: a file using it is accepted only when it is the unmodified example, which it then restores.
     */
    fun parse(text: String): Parsed {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').let { if (it.lastOrNull()?.isEmpty() == true) it.dropLast(1) else it }
        if (lines.isEmpty()) return Parsed.Bad(1, "the file is empty")
        if (lines[0].trim().removePrefix("\uFEFF") != HEADER) return Parsed.Bad(1, "the first line must be exactly $HEADER")
        if (lines.size - 1 > MAX_ROWS) return Parsed.Bad(MAX_ROWS + 2, "more than $MAX_ROWS rows")
        val rows = ArrayList<GridRow>(lines.size - 1)
        for (i in 1 until lines.size) {
            val n = i + 1
            val raw = lines[i]
            if (raw.isBlank()) return Parsed.Bad(n, "empty line")
            if ('"' in raw) return Parsed.Bad(n, "quoted fields are not allowed")
            val f = raw.split(',')
            if (f.size != 6) return Parsed.Bad(n, "expected 6 fields, found ${f.size}")
            val (date, series) = f[0] to f[1]
            if (dayIndex(date) == null) return Parsed.Bad(n, "date must be a real YYYY-MM-DD date")
            if (series.isEmpty() || series.any { it.isWhitespace() }) return Parsed.Bad(n, "series must be one word without spaces")
            val x = f[2].toIntStrict() ?: return Parsed.Bad(n, "x must be a whole number")
            val y = f[3].toIntStrict() ?: return Parsed.Bad(n, "y must be a whole number")
            val sent = f[4].toIntStrict() ?: return Parsed.Bad(n, "sent must be a whole number")
            val got = f[5].toIntStrict() ?: return Parsed.Bad(n, "received must be a whole number")
            if (sent !in 1..1_000_000) return Parsed.Bad(n, "sent must be 1 to 1,000,000")
            if (got !in 0..sent) return Parsed.Bad(n, "received must be 0 to sent")
            rows += GridRow(date, series, x, y, sent, got)
        }
        validate(rows)?.let { return Parsed.Bad(0, it) }
        if (rows.isEmpty()) return Parsed.Bad(2, "no rows")
        val example = rows.first().series == EXAMPLE_SERIES
        if (example && rows.toSet() != EXAMPLE.toSet())
            return Parsed.Bad(0, "the series name \"$EXAMPLE_SERIES\" is kept for the built-in example; use your own series name")
        return Parsed.Ok(rows, example)
    }

    /** Whole-file rules shared by [parse] and project import. Null when fine. Empty is fine. */
    fun validate(rows: List<GridRow>): String? {
        if (rows.isEmpty()) return null
        if (rows.size > MAX_ROWS) return "more than $MAX_ROWS rows"
        if (rows.map { it.series }.toSet().size != 1) return "one series per file"
        if (rows.any { dayIndex(it.date) == null }) return "a date is not a real YYYY-MM-DD date"
        if (rows.any { it.sent !in 1..1_000_000 || it.received !in 0..it.sent }) return "a count is out of range"
        if (rows.size != rows.map { Triple(it.date, it.x, it.y) }.toSet().size) return "two rows for the same date and cell"
        val dates = rows.map { it.date }.toSet().size
        if (dates < 2) return "needs at least 2 dates"
        if (dates > MAX_DATES) return "more than $MAX_DATES dates"
        // as Long: cells at opposite ends of the Int range would wrap round to a small span
        if (rows.maxOf { it.x.toLong() } - rows.minOf { it.x } >= MAX_EAST || rows.maxOf { it.y.toLong() } - rows.minOf { it.y } >= MAX_NORTH)
            return "the cells span more than $MAX_EAST × $MAX_NORTH"
        return null
    }

    fun dates(rows: List<GridRow>): List<String> = rows.map { it.date }.distinct().sortedBy { dayIndex(it) }

    fun window(rows: List<GridRow>, date: String): PairedGrid.Window = PairedGrid.Window(
        rows.first().series, dayIndex(date)!!,
        rows.filter { it.date == date }.map { PairedGrid.Counts(PairedGrid.Cell(it.x, it.y), it.sent, it.received) })

    /** [before] must be earlier than [after]. */
    fun compare(rows: List<GridRow>, before: String, after: String, threshold: Int = DEFAULT_THRESHOLD): PairedGrid.Summary =
        PairedGrid.compare(window(rows, before), window(rows, after), threshold)

    enum class CellState { PAIRED, THIN, MISSING_BEFORE, MISSING_AFTER }

    /** Per-cell result for drawing and for the accessible table. [changePP] only for [CellState.PAIRED]. */
    data class CellChange(val x: Int, val y: Int, val before: PairedGrid.Counts?, val after: PairedGrid.Counts?, val state: CellState, val changePP: Double?)

    fun cells(rows: List<GridRow>, before: String, after: String, threshold: Int = DEFAULT_THRESHOLD): List<CellChange> {
        val a = window(rows, before).counts.associateBy { it.cell }
        val b = window(rows, after).counts.associateBy { it.cell }
        return (a.keys + b.keys).sortedWith(compareBy({ -it.north }, { it.east })).map { c ->
            val x = a[c]; val y = b[c]
            val state = when {
                x == null -> CellState.MISSING_BEFORE
                y == null -> CellState.MISSING_AFTER
                minOf(x.sent, y.sent) < threshold -> CellState.THIN
                else -> CellState.PAIRED
            }
            CellChange(c.east, c.north, x, y, state, if (state == CellState.PAIRED) y!!.percentage - x!!.percentage else null)
        }
    }

    /** What may be shared: counts and the mean change only. No names, dates, cell ids, notes, images or series. */
    fun aggregateJson(s: PairedGrid.Summary, threshold: Int): String = buildJsonObject {
        put("format", "meshsurvey-coverage-change"); put("v", 1); put("threshold_sends", threshold)
        put("paired_cells", s.paired); put("missing_cells", s.missing); put("thin_cells", s.thin)
        put("improved", s.improved); put("declined", s.declined); put("unchanged", s.unchanged)
        s.meanChangePP?.let { put("mean_change_pp", kotlin.math.round(it * 10) / 10.0) }
        put("note", "Descriptive change between two controlled test dates; it does not show what caused it.")
    }.toString()

    fun csv(rows: List<GridRow>): String = buildString {
        appendLine(HEADER)
        rows.sortedWith(compareBy({ dayIndex(it.date) }, { it.y }, { it.x })).forEach { appendLine("${it.date},${it.series},${it.x},${it.y},${it.sent},${it.received}") }
    }

    /** Days since 1970-01-01 for a strict YYYY-MM-DD date, or null. */
    fun dayIndex(date: String): Long? {
        if (date.length != 10 || date[4] != '-' || date[7] != '-') return null
        val y = date.substring(0, 4).toIntStrict() ?: return null
        val m = date.substring(5, 7).toIntStrict() ?: return null
        val d = date.substring(8, 10).toIntStrict() ?: return null
        if (y < 1900 || m !in 1..12) return null
        val leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
        val dim = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)[m - 1]
        if (d !in 1..dim) return null
        // days from civil (Howard Hinnant)
        val yy = if (m <= 2) y - 1 else y
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val mp = (m + 9) % 12
        val doy = (153 * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe - 719468L
    }

    private fun String.toIntStrict(): Int? = if (isEmpty() || (this[0] == '+') || any { !it.isDigit() && it != '-' } || lastIndexOf('-') > 0) null else toIntOrNull()
}
