package meshsurvey.core.radio

/**
 * Radio-reported noise floor (toolkit section 4): the reply parser and the sample rules, built and tested on fixtures only.
 *
 * Field Edition: the request is sent while a MeshCore radio is idle ([meshsurvey.core.engine.NoiseMonitor]). It is a local
 * question to the radio over USB or Bluetooth; nothing goes over the air. The byte layout below still has to be confirmed
 * against one real companion-firmware reply (flagged in HANDOFF.md); a reply that does not fit is shown as "not supported".
 * Meshtastic gets no invented floor (RSSI minus SNR is not a noise measurement).
 *
 * Expected reply (little-endian like every other MeshCore companion frame): code 24, sub-type 1, int16 noise floor (dBm),
 * int8 last RSSI (dBm), int8 last SNR in quarter dB, uint32 transmit airtime (s), uint32 receive airtime (s): 12 bytes.
 */
object NoiseFloor {
    const val CMD_GET_STATS = 56
    const val STATS_RADIO = 1
    const val RESP_STATS = 24

    /** The request: radio stats. */
    fun request(): ByteArray = byteArrayOf(CMD_GET_STATS.toByte(), STATS_RADIO.toByte())

    sealed class Reply {
        data class Radio(val noiseFloorDbm: Int, val lastRssiDbm: Int, val lastSnrDb: Double, val txAirtimeS: Long, val rxAirtimeS: Long) : Reply()
        /** The radio answered with an error, or with another stats type: treat as "not supported by this firmware". */
        data class Unsupported(val why: String) : Reply()
        /** Too short to be the expected reply. Never guessed at. */
        data class Truncated(val size: Int) : Reply()
    }

    fun parse(f: ByteArray): Reply {
        if (f.isEmpty()) return Reply.Truncated(0)
        val code = f[0].toInt() and 0xff
        if (code == MeshCore.RESP_ERR) return Reply.Unsupported("the radio returned an error (firmware without radio stats?)")
        if (code != RESP_STATS) return Reply.Unsupported("reply code $code is not a stats reply")
        if (f.size < 2) return Reply.Truncated(f.size)
        if ((f[1].toInt() and 0xff) != STATS_RADIO) return Reply.Unsupported("stats type ${f[1].toInt() and 0xff} is not radio stats")
        if (f.size < 12) return Reply.Truncated(f.size)
        fun u8(i: Int) = f[i].toInt() and 0xff
        val noise = ((u8(2) or (u8(3) shl 8)).toShort()).toInt()
        val u32 = { i: Int -> (u8(i).toLong() or (u8(i + 1).toLong() shl 8) or (u8(i + 2).toLong() shl 16) or (u8(i + 3).toLong() shl 24)) }
        return Reply.Radio(noise, f[4].toInt(), f[5].toInt() / 4.0, u32(6), u32(10))
    }

    /** One sample of the optional series, kept per receiver and session. Position may be missing. */
    data class Sample(val ms: Long, val receiver: String, val noiseDbm: Int?, val valid: Boolean, val why: String? = null)

    /** 0 is the firmware's "no reading yet / just reset" value; anything outside a plausible LoRa floor is not a reading. */
    fun sample(ms: Long, receiver: String, r: Reply): Sample = when (r) {
        is Reply.Radio -> when {
            r.noiseFloorDbm == 0 -> Sample(ms, receiver, null, false, "no reading yet (zero)")
            r.noiseFloorDbm !in -150..-40 -> Sample(ms, receiver, null, false, "out of range (${r.noiseFloorDbm} dBm)")
            else -> Sample(ms, receiver, r.noiseFloorDbm, true)
        }
        is Reply.Unsupported -> Sample(ms, receiver, null, false, r.why)
        is Reply.Truncated -> Sample(ms, receiver, null, false, "short reply (${r.size} bytes)")
    }

    /** A frozen baseline: the 10th percentile of at least [need] valid samples from one receiver. */
    data class Baseline(val receiver: String, val dbm: Double, val samples: Int)

    sealed class BaselineState {
        data class Building(val have: Int, val need: Int) : BaselineState() { fun text() = "Learning this radio's quiet level: $have of $need readings" }
        data class Ready(val b: Baseline) : BaselineState()
    }

    fun baseline(samples: List<Sample>, receiver: String, need: Int = 30): BaselineState {
        val v = samples.filter { it.receiver == receiver && it.valid }.mapNotNull { it.noiseDbm }.sorted()
        if (v.size < need) return BaselineState.Building(v.size, need)
        val idx = ((v.size - 1) * 0.10).toInt()
        return BaselineState.Ready(Baseline(receiver, v[idx].toDouble(), v.size))
    }

    /** dB above this radio's own baseline; never compared across radios (absolute levels differ by hardware). */
    fun aboveBaseline(s: Sample, b: Baseline): Double? = if (!s.valid || s.receiver != b.receiver) null else s.noiseDbm!! - b.dbm

    /** Airtime used between two replies, or null when a counter went backwards (radio rebooted or counters reset). */
    fun airtimeDelta(prev: Reply.Radio, now: Reply.Radio): Pair<Long, Long>? =
        if (now.txAirtimeS < prev.txAirtimeS || now.rxAirtimeS < prev.rxAirtimeS) null
        else (now.txAirtimeS - prev.txAirtimeS) to (now.rxAirtimeS - prev.rxAirtimeS)
}
