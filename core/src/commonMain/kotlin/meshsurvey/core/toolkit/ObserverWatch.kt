package meshsurvey.core.toolkit

/**
 * Field Edition always-on observer: keeps an eye on a fixed receiver (typically a Windows PC with a radio plugged in) while it
 * runs unattended. Fed a sample every so often (is a radio connected, how many packets logged so far), it works out uptime,
 * packets per hour for the last day, how long it has been quiet, and whether something needs a look. Memory only.
 */
class ObserverWatch(private val startMs: Long) {
    enum class Health(val label: String) { STARTING("Starting"), OK("Listening"), QUIET("Quiet"), NO_RADIO("No radio") }

    data class Summary(
        val health: Health,
        val runningMs: Long,
        /** Share of the running time with a radio connected, 0..100. */
        val radioUpPct: Int,
        val packetsTotal: Int,
        val packetsLastHour: Int,
        /** Packets in each of the last 24 hours, oldest first (the last is the hour so far). */
        val perHour: List<Int>,
        val lastPacketMs: Long?,
        val quietMs: Long?,
        val drops: Int,
    )

    private var lastSampleMs = startMs
    private var lastReady = false
    private var upMs = 0L
    private var baseLogged: Int? = null
    private var lastLogged = 0
    private var total = 0
    private var lastPacketMs: Long? = null
    private var drops = 0
    /** hour index (ms / 3 600 000) to packets. */
    private val hours = LinkedHashMap<Long, Int>()
    /** minute index (ms / 60 000) to packets, the last hour only (for [Summary.packetsLastHour]). */
    private val minutes = LinkedHashMap<Long, Int>()

    /** [logged] is the receiver's running count of logged packets (it may restart from 0 when the radio reconnects). */
    fun sample(nowMs: Long, radioReady: Boolean, logged: Int) {
        val dt = (nowMs - lastSampleMs).coerceIn(0, 10 * 60_000L)
        if (lastReady) upMs += dt
        if (lastReady && !radioReady) drops++
        lastReady = radioReady
        lastSampleMs = nowMs
        if (baseLogged == null) { baseLogged = logged; lastLogged = logged; return }
        val new = if (logged >= lastLogged) logged - lastLogged else logged   // the counter restarted
        lastLogged = logged
        if (new > 0) {
            total += new; lastPacketMs = nowMs
            val h = nowMs / HOUR
            hours[h] = (hours[h] ?: 0) + new
            hours.keys.filter { it < h - 30 }.forEach { hours.remove(it) }
            val m = nowMs / MINUTE
            minutes[m] = (minutes[m] ?: 0) + new
            minutes.keys.filter { it <= m - 60 }.forEach { minutes.remove(it) }
        }
    }

    fun summary(nowMs: Long, quietAfterMs: Long = 30 * 60_000L): Summary {
        val running = (nowMs - startMs).coerceAtLeast(0)
        val h = nowMs / HOUR
        val per = (h - 23..h).map { hours[it] ?: 0 }
        val m = nowMs / MINUTE
        val lastHour = minutes.entries.sumOf { (k, v) -> if (k > m - 60) v else 0 }
        val quiet = lastPacketMs?.let { nowMs - it } ?: running
        val health = when {
            !lastReady && running > 60_000 -> Health.NO_RADIO
            !lastReady -> Health.STARTING
            quiet >= quietAfterMs -> Health.QUIET
            else -> Health.OK
        }
        return Summary(health, running, if (running == 0L) 0 else ((upMs * 100) / running).toInt().coerceIn(0, 100), total, lastHour,
            per, lastPacketMs, if (lastPacketMs == null && total == 0) null else quiet, drops)
    }

    companion object {
        const val HOUR = 3_600_000L
        const val MINUTE = 60_000L

        /** "3 d 4 h", "2 h 05 m", "12 m". */
        fun duration(ms: Long): String {
            val m = ms / 60_000; val h = m / 60; val d = h / 24
            return when { d > 0 -> "$d d ${h % 24} h"; h > 0 -> "$h h ${(m % 60).toString().padStart(2, '0')} m"; else -> "$m m" }
        }

        /** A made-up day for the screenshots: busy evenings, a quiet night, one radio drop. */
        fun demo(nowMs: Long): ObserverWatch {
            val start = nowMs - 26 * HOUR - 17 * 60_000L
            val w = ObserverWatch(start)
            var logged = 0
            var t = start
            var i = 0
            while (t < nowMs) {
                val hourOfDay = ((t / HOUR) + 16) % 24
                val rate = when (hourOfDay) { in 1..5 -> 1; in 17..22 -> 14; else -> 6 }
                val down = t in (nowMs - 9 * HOUR)..(nowMs - 9 * HOUR + 25 * 60_000L)
                if (!down) logged += (rate + (i % 3)) / 2
                w.sample(t, !down, if (down) 0 else logged)
                if (down) logged = 0
                t += 5 * 60_000L; i++
            }
            w.sample(nowMs - 4 * 60_000L, true, logged + 3)
            return w
        }
    }
}
