package meshsurvey.core.sky

/**
 * Solar Window (Astra 08 view 12) and the seasonal solar simulator: when the Sun is above a site's recorded skyline on a
 * day, as intervals of local time, and how that changes through the year. Only directions the skyline actually covers count:
 * an unscanned sector stays unknown, never "clear". Calculated geometry only: clouds, panel angle, charge and uptime are not in
 * it, and sunlight minutes are never turned into an energy forecast here. Times are instants (epoch ms), so a time-zone or
 * daylight-saving change moves only the labels, not the events.
 */
object SolarWindow {
    /** A stretch of one state, from [startMs] (inclusive) to [endMs] (exclusive). */
    data class Interval(val startMs: Long, val endMs: Long, val state: SunArc.Sky) {
        val minutes: Int get() = ((endMs - startMs) / 60_000L).toInt()
    }

    /**
     * Consecutive samples in the same above-horizon state, merged. Each sample stands for the time until the next one, so the
     * last sample (next midnight) only closes the day.
     */
    fun intervals(samples: List<SunArc.Sample>, skyline: Skyline?): List<Interval> {
        val out = ArrayList<Interval>()
        for (i in 0 until samples.size - 1) {
            val st = SunArc.state(samples[i], skyline)
            if (st == SunArc.Sky.BELOW_HORIZON) continue
            val s = samples[i].ms; val e = samples[i + 1].ms
            val last = out.lastOrNull()
            if (last != null && last.state == st && last.endMs == s) out[out.size - 1] = last.copy(endMs = e) else out += Interval(s, e, st)
        }
        return out
    }

    fun minutes(intervals: List<Interval>, state: SunArc.Sky): Int = intervals.filter { it.state == state }.sumOf { it.minutes }

    /** The longest clear stretch, if any. */
    fun longestClear(intervals: List<Interval>): Interval? = intervals.filter { it.state == SunArc.Sky.CLEAR }.maxByOrNull { it.minutes }

    /** One day of the year view. */
    data class Day(val dayStartMs: Long, val clearMin: Int, val blockedMin: Int, val unsurveyedMin: Int, val aboveMin: Int)

    /**
     * Clear, blocked and unscanned minutes for each day in [days] (local midnight to next local midnight). Cheap enough for a
     * weekly year view on a phone: about 300 Sun positions a day.
     */
    fun year(days: List<Pair<Long, Long>>, lat: Double, lon: Double, skyline: Skyline?): List<Day> = days.map { (s, e) ->
        val x = SunArc.exposure(SunArc.day(s, e, lat, lon), skyline)
        Day(s, x.clearMin, x.blockedMin, x.unsurveyedMin, x.aboveHorizonMin)
    }

    /** "MM-dd" of the winter and summer solstice for a hemisphere: winter is June in the south. */
    fun winterDate(lat: Double) = if (lat >= 0) "12-21" else "06-21"
    fun summerDate(lat: Double) = if (lat >= 0) "06-21" else "12-21"

    /** Duration as shown on the readout: "3 h 20 m", "45 m". */
    fun hm(min: Int): String = if (min >= 60) "${min / 60} h ${min % 60} m" else "$min m"

    /** Spread between the best and worst day of a year view, for the simulator's sentence. */
    fun range(year: List<Day>): Pair<Day, Day>? {
        if (year.isEmpty()) return null
        return year.maxBy { it.clearMin } to year.minBy { it.clearMin }
    }
}
