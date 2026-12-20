package meshsurvey.core.external

/**
 * Where an imported observation came from. These are kept apart from MeshSurvey's own radio receptions (the observation
 * table) and from each other: a network server's gateway record is not a local radio hit, and an internet report is neither.
 */
enum class Provenance(val label: String) {
    /** Heard by the user's own radio and logged by their own software (e.g. an RNode interface, a TNC log). */
    LOCAL_RADIO("Your own radio"),
    /** Reported by a network server for one of its gateways (e.g. ChirpStack). */
    NETWORK_SERVER("Network server gateway"),
    /** Came over the internet (e.g. APRS-IS), not over the air to the user's station. */
    INTERNET_REPORT("Internet report"),
    /** Heard by software on a non-radio interface (TCP, local network, a replay). Never an RF claim. */
    NON_RADIO("Not over the air"),
}

/**
 * One imported observation: one observer's record of one event. Missing values stay null; nothing is guessed. [eventId]
 * groups the records of one event (one LoRaWAN uplink heard by three gateways is three rows with one event id). The
 * transmitter's position ([lat]/[lon]) and the observer's position ([observerLat]/[observerLon]) are separate fields.
 */
data class ExternalObservation(
    val id: String,
    val technology: String,
    val transport: String,
    val provenance: Provenance,
    val measurement: String,
    val eventId: String,
    val identityNamespace: String,
    val identity: String,
    val observer: String?,
    val sourceMs: Long?,
    val receiveMs: Long?,
    val timeUncertaintyMs: Long?,
    val lat: Double?,
    val lon: Double?,
    val positionSource: String?,
    val observerLat: Double?,
    val observerLon: Double?,
    val rssi: Double?,
    val snr: Double?,
    val hops: Int?,
    val detail: String?,
    val importSha: String,
) {
    /** Whether this row may count as a radio reception at all (an RF layer). Internet and non-radio rows never do. */
    val isRf: Boolean get() = provenance == Provenance.LOCAL_RADIO || provenance == Provenance.NETWORK_SERVER
}

/** RFC 3339 / ISO 8601 timestamps as used by ChirpStack and most JSON exports; no time-zone database needed. */
object IsoTime {
    private val re = Regex("""^(\d{4})-(\d{2})-(\d{2})[Tt ](\d{2}):(\d{2}):(\d{2})(?:[.,](\d+))?\s*(Z|z|[+-]\d{2}:?\d{2})?$""")

    /** Milliseconds since 1970 UTC, or null when the text is not such a timestamp. A missing zone is read as UTC. */
    fun parseMs(text: String?): Long? {
        val m = re.matchEntire(text?.trim() ?: return null) ?: return null
        val g = m.groupValues
        val (y, mo, d) = Triple(g[1].toInt(), g[2].toInt(), g[3].toInt())
        val (h, mi, s) = Triple(g[4].toInt(), g[5].toInt(), g[6].toInt())
        if (mo !in 1..12 || d !in 1..31 || h > 23 || mi > 59 || s > 60) return null
        val ms = g[7].takeIf { it.isNotEmpty() }?.padEnd(3, '0')?.take(3)?.toInt() ?: 0
        val zone = g[8]
        val offsetMin = when {
            zone.isEmpty() || zone.equals("z", true) -> 0
            else -> { val z = zone.substring(1).replace(":", ""); (z.take(2).toInt() * 60 + z.drop(2).toInt()) * if (zone[0] == '-') -1 else 1 }
        }
        return (daysFromCivil(y, mo, d) * 86_400L + h * 3600L + mi * 60L + s - offsetMin * 60L) * 1000L + ms
    }

    /** Days since 1970-01-01 for a proleptic Gregorian date (Howard Hinnant's algorithm). */
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }
}
