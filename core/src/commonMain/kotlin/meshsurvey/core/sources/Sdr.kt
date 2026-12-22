package meshsurvey.core.sources

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.external.IsoTime
import meshsurvey.core.external.Provenance
import meshsurvey.core.radio.Capabilities

/**
 * rtl_433 (SDR receivers decoding 433/868/915 MHz sensors, weather stations, tyre sensors, meters). Reads its JSON output:
 * `rtl_433 -F json -M level -M time:unix` piped to a TCP port, `-F syslog:<this computer>:1433` (UDP), or a saved JSON-lines
 * file. A decoded device is a LOCAL_RADIO reception by the user's own SDR; RSSI and SNR are rtl_433's relative levels (dB
 * from full scale), kept only with -M level. Weather and sensor values go in the detail. rtl_433 is a receiver: nothing here
 * transmits.
 */
object Rtl433Adapter : SourceAdapter {
    const val TECHNOLOGY = "sdr"
    override val id = "rtl433"
    override val label = "SDR sensors (rtl_433)"
    override val technology = Capabilities.Technology.SDR
    override val transports = setOf(SourceTransport.TCP, SourceTransport.UDP, SourceTransport.FILE)
    override val declared = setOf(SourceCapability.PACKETS, SourceCapability.IDENTITY, SourceCapability.RSSI, SourceCapability.SNR,
        SourceCapability.ENVIRONMENT, SourceCapability.POSITIONS)
    override val setupNote = "Run rtl_433 with -F json -M level -M time:unix and pipe it to a TCP port (for example with nc -l 1433), " +
        "or use -F syslog:<this computer>:1433 for UDP. Saved files are rtl_433 JSON lines."
    override val defaultPort = 1433

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val envKeys = listOf("temperature_C" to "°C", "temperature_F" to "°F", "humidity" to "% RH", "pressure_hPa" to "hPa",
        "pressure_kPa" to "kPa", "wind_avg_km_h" to "km/h wind", "wind_avg_m_s" to "m/s wind", "wind_dir_deg" to "° wind",
        "rain_mm" to "mm rain", "uv" to "UV", "light_lux" to "lux", "moisture" to "% moisture", "battery_ok" to "battery ok")

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull

    override fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder = object : SourceDecoder {
        private val seen = LinkedHashSet<SourceCapability>()
        override val discovered: Set<SourceCapability> get() = seen
        private var zonelessTimes = 0
        private val lines = Utf8LineSplitter { line -> handle(line) }
        override fun feed(data: ByteArray, len: Int) = lines.feed(data, len)
        override fun finish() {
            lines.flush()
            if (zonelessTimes > 0) sink.note("$zonelessTimes records had a local time with no time zone and were timed by when they were read; " +
                "run rtl_433 with -M time:unix to keep exact times")
        }

        private fun handle(line: String) {
            val brace = line.indexOf('{'); if (brace < 0) return       // syslog lines carry the JSON after a header
            val o = runCatching { json.parseToJsonElement(line.substring(brace)) as? JsonObject }.getOrNull() ?: return
            val model = o.s("model") ?: return
            val idPart = listOfNotNull(o.s("id"), o.s("channel")?.let { "ch$it" }).joinToString("/")
            val identity = if (idPart.isEmpty()) model else "$model:$idPart"
            val now = ctx.nowMs()
            val timeText = o.s("time")
            val unix = (o["time"] as? JsonPrimitive)?.let { p -> p.longOrNull?.times(1000) ?: p.doubleOrNull?.times(1000)?.toLong() }
            val zoned = if (timeText != null && Regex("""[Zz]|[+-]\d{2}:?\d{2}$""").containsMatchIn(timeText)) IsoTime.parseMs(timeText) else null
            val t = unix ?: zoned
            if (t == null && timeText != null) zonelessTimes++
            val rssi = o.d("rssi"); val snr = o.d("snr")
            val lat = o.d("latitude") ?: o.d("lat"); val lon = o.d("longitude") ?: o.d("lon")
            val hasPos = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
            val env = envKeys.mapNotNull { (k, unit) -> o.d(k)?.let { "${trim(it)} $unit" } }
            seen += SourceCapability.PACKETS; seen += SourceCapability.IDENTITY
            if (rssi != null) seen += SourceCapability.RSSI
            if (snr != null) seen += SourceCapability.SNR
            if (env.isNotEmpty()) seen += SourceCapability.ENVIRONMENT
            if (hasPos) seen += SourceCapability.POSITIONS
            val when_ = t ?: now
            sink.observation(ExternalObservation(
                id = "sdr:$identity:$when_:${ctx.sourceId}", technology = TECHNOLOGY, transport = ctx.transport, provenance = Provenance.LOCAL_RADIO,
                measurement = if (env.isNotEmpty()) "sdr_sensor" else "sdr_device", eventId = "sdr:$identity:$when_",
                identityNamespace = "rtl433_device", identity = identity, observer = ctx.observer,
                sourceMs = when_, receiveMs = if (ctx.transport == "file") null else now,
                timeUncertaintyMs = if (t != null) 0 else null,
                lat = if (hasPos) lat else null, lon = if (hasPos) lon else null, positionSource = if (hasPos) "reported by the device" else null,
                observerLat = null, observerLon = null, rssi = rssi, snr = snr, hops = null,
                detail = (env + listOfNotNull(o.d("freq")?.let { "${trim(it)} MHz" }, o.s("mic")?.let { "integrity $it" },
                    if (rssi != null) "levels in dB from full scale" else null)).joinToString(" · ").ifEmpty { null },
                importSha = ctx.importSha,
            ))
        }
    }

    private fun trim(d: Double): String = if (d == kotlin.math.floor(d) && kotlin.math.abs(d) < 1e9) d.toLong().toString() else ((kotlin.math.round(d * 100) / 100).toString())
}

/**
 * rtl_power sweeps (and hackrf_sweep, which writes the same columns): `date, time, Hz low, Hz high, Hz step, samples, dB, dB…`.
 * Each bin becomes a relative spectrum reading for the noise and interference views. Never a reception and never written to
 * the observation tables. Times are taken as written (rtl_power writes local time with no zone).
 */
object RtlPowerAdapter : SourceAdapter {
    override val id = "rtl-power"
    override val label = "SDR spectrum sweep (rtl_power CSV)"
    override val technology = Capabilities.Technology.SDR
    override val transports = setOf(SourceTransport.TCP, SourceTransport.FILE)
    override val declared = setOf(SourceCapability.SPECTRUM)
    override val setupNote = "A CSV file from rtl_power or hackrf_sweep, or their output piped to a TCP port. Levels are relative dB, " +
        "not calibrated dBm, so compare readings with each other, not with a radio's RSSI."
    override val defaultPort = 1434

    override fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder = object : SourceDecoder {
        private val seen = LinkedHashSet<SourceCapability>()
        override val discovered: Set<SourceCapability> get() = seen
        private val lines = LineSplitter { handle(it) }
        override fun feed(data: ByteArray, len: Int) = lines.feed(data, len)
        override fun finish() = lines.flush()
        private fun handle(line: String) {
            val f = line.split(',').map { it.trim() }
            if (f.size < 7) return
            val lo = f[2].toDoubleOrNull()?.toLong() ?: return
            val hi = f[3].toDoubleOrNull()?.toLong() ?: return
            val step = f[4].toDoubleOrNull()?.takeIf { it > 0 } ?: return
            val t = if (ctx.transport == "file") IsoTime.parseMs("${f[0]}T${f[1]}") ?: ctx.nowMs() else ctx.nowMs()
            val values = f.drop(6).mapNotNull { it.toDoubleOrNull() }
            if (values.isEmpty() || hi <= lo) return
            seen += SourceCapability.SPECTRUM
            values.forEachIndexed { i, db ->
                val a = (lo + i * step).toLong(); val b = minOf(hi, (lo + (i + 1) * step).toLong())
                if (a < hi) sink.spectrum(SpectrumSample(a, b, db, calibrated = false, wallMs = t, source = ctx.observer))
            }
        }
    }
}
