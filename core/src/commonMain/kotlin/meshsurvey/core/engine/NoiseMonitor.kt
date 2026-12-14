package meshsurvey.core.engine

import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.NoiseFloor
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioListener
import meshsurvey.core.radio.RadioState
import meshsurvey.core.util.Clock

/**
 * Field Edition: reads a MeshCore radio's own noise floor every [intervalMs] while it is connected. The question goes to the
 * radio over USB or Bluetooth; nothing is sent over the air. Readings stay in memory (the last [keep]); the baseline is this
 * radio's own quiet level, so readings are compared with itself and never across radios.
 */
class NoiseMonitor(private val radio: RadioClient, private val clock: Clock, private val receiver: () -> String,
                   var intervalMs: Long = 10_000L, private val keep: Int = 720) : RadioListener {
    data class State(val supported: Boolean? = null, val samples: List<NoiseFloor.Sample> = emptyList(),
                     val last: NoiseFloor.Reply.Radio? = null, val baseline: NoiseFloor.BaselineState? = null, val note: String? = null)

    var enabled = true
    private val _flow = kotlinx.coroutines.flow.MutableStateFlow(State())
    val flow: kotlinx.coroutines.flow.StateFlow<State> = _flow
    val state: State get() = _flow.value
    private fun publish(s: State) { _flow.value = s }
    private var lastAsk = Long.MIN_VALUE / 2
    private var asked = false

    fun tick() {
        if (!enabled || radio.state != RadioState.READY || radio.protocol != MeshProtocol.MESHCORE || state.supported == false) return
        val now = clock.monotonicMs()
        if (now - lastAsk < intervalMs) return
        lastAsk = now
        asked = radio.mcReadRadioStats()
    }

    override fun onMeshCoreResponse(frame: ByteArray) {
        val code = frame.firstOrNull()?.toInt()?.and(0xff) ?: return
        if (code != NoiseFloor.RESP_STATS && !(asked && code == meshsurvey.core.radio.MeshCore.RESP_ERR)) return
        asked = false
        val reply = NoiseFloor.parse(frame)
        val s = NoiseFloor.sample(clock.wallMs(), receiver(), reply)
        val samples = (state.samples + s).takeLast(keep)
        publish(when (reply) {
            is NoiseFloor.Reply.Radio -> State(true, samples, reply, NoiseFloor.baseline(samples, receiver()), s.why)
            is NoiseFloor.Reply.Unsupported -> state.copy(supported = if (state.supported == true) true else false, note = reply.why)
            is NoiseFloor.Reply.Truncated -> state.copy(samples = samples, note = s.why)
        })
    }

    override fun onRadioState(state: RadioState, detail: String) {
        if (state == RadioState.DISCONNECTED) { asked = false; publish(State()) }
    }
}
