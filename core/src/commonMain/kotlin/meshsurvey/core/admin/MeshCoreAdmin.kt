package meshsurvey.core.admin

import meshsurvey.core.radio.MeshCoreAdminProto
import meshsurvey.core.radio.MeshCoreAdminProto.Reading
import meshsurvey.core.radio.MeshCoreAdminProto.Status
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioListener
import meshsurvey.core.util.Clock
import meshsurvey.core.util.hexToBytes

/** A MeshCore node this radio knows (from its contact list) that can be administered: a repeater, room server or sensor. */
data class McNode(val keyHex: String, val name: String?, val type: Int) {
    val prefixHex: String get() = keyHex.take(12)
    val kind: String get() = when (type) { 2 -> "Repeater"; 3 -> "Room server"; 4 -> "Sensor"; else -> "Node" }
    val label: String get() = (name ?: "Unnamed") + " · " + kind + " · " + keyHex.take(8)
}

enum class McLogin { NONE, SENDING, ADMIN, GUEST, FAILED }

/** One line of the CLI console: a command you sent, or the node's answer. */
data class McLine(val ms: Long, val mine: Boolean, val text: String)

data class McAdminState(
    val nodes: List<McNode> = emptyList(),
    val target: McNode? = null,
    val login: McLogin = McLogin.NONE,
    val status: Status? = null,
    val statusMs: Long? = null,
    val telemetry: List<Reading>? = null,
    val telemetryMs: Long? = null,
    val console: List<McLine> = emptyList(),
    /** What is waiting for an answer, if anything. */
    val waiting: String? = null,
    val message: String? = null,
)

/**
 * MeshCore remote administration (Field Edition): pick a repeater, room server or sensor from this radio's contacts, log in
 * with its password, read its status and telemetry, and send it CLI commands. Reading commands go straight away; commands
 * that change the node need [cli] to be called with the node's key a second time (the screen's confirmation names the node).
 * Passwords are never stored. Every request goes through the radio's transmit gate (RX-only and Stop still apply).
 */
class MeshCoreAdmin(private val radio: RadioClient, private val clock: Clock, private val experimentalAllowed: () -> Boolean = { false }) : RadioListener {
    companion object {
        const val TIMEOUT_MS = 45_000L
        /** CLI commands that only read. */
        val READ_COMMANDS = listOf("ver", "clock", "get name", "get radio", "get tx", "get repeat", "get advert.interval",
            "get flood.advert.interval", "get flood.max", "get af", "get lat", "get lon", "get rxdelay", "get txdelay", "neighbors")
        /** Commands that change the node: each needs the confirmation. "set radio", password changes, erase and OTA are not offered. */
        val CHANGE_COMMANDS = listOf("advert", "clock sync", "reboot", "set name", "set tx", "set repeat", "set advert.interval",
            "set flood.advert.interval", "set flood.max", "set af", "set rxdelay", "set txdelay", "set lat", "set lon")
        private val REFUSED = listOf("password", "set radio", "erase", "start ota", "set guest.password", "set freq")

        /** "read", "change" or null (not offered) for a typed command. */
        fun kind(command: String): String? {
            val c = command.trim().lowercase()
            if (c.isEmpty() || REFUSED.any { c.startsWith(it) }) return null
            if (READ_COMMANDS.any { c == it }) return "read"
            if (CHANGE_COMMANDS.any { c == it || c.startsWith("$it ") }) return "change"
            return null
        }
    }

    var state = McAdminState(); private set
    private val listeners = ArrayList<(McAdminState) -> Unit>()
    fun addListener(l: (McAdminState) -> Unit) { listeners += l }
    private fun publish(s: McAdminState) { state = s; listeners.forEach { it(s) } }
    private val known = LinkedHashMap<String, McNode>()
    private var waitingSince = 0L

    fun select(keyHex: String?) {
        val n = keyHex?.let { known[it] }
        if (n?.keyHex == state.target?.keyHex) return
        publish(state.copy(target = n, login = McLogin.NONE, status = null, statusMs = null, telemetry = null, telemetryMs = null,
            console = emptyList(), waiting = null, message = null))
    }

    private fun ready(): String? = when {
        radio.protocol != MeshProtocol.MESHCORE -> "This needs a MeshCore radio."
        !experimentalAllowed() -> "Turn on experimental transmit features in Lab first: these requests go over the air."
        state.target == null -> "Choose a node first."
        state.waiting != null -> "Still waiting for the answer to ${state.waiting}."
        else -> null
    }

    private fun key() = state.target!!.keyHex.hexToBytes()!!

    private fun send(frame: ByteArray, what: String): String? {
        if (!radio.mcAdminSend(frame, what)) return "The radio did not take it (not connected, receive-only is on, or Stop is on)."
        waitingSince = clock.monotonicMs()
        publish(state.copy(waiting = what, message = null))
        return null
    }

    /** Log in with [password] (not kept). Returns why not, or null when the request went out. */
    fun login(password: String): String? {
        ready()?.let { return it }
        if (password.encodeToByteArray().size > 15) return "MeshCore passwords are at most 15 bytes."
        publish(state.copy(login = McLogin.SENDING))
        return send(MeshCoreAdminProto.login(key(), password), "the login").also { if (it != null) publish(state.copy(login = McLogin.NONE)) }
    }

    fun requestStatus(): String? { ready()?.let { return it }; return send(MeshCoreAdminProto.statusRequest(key()), "the status request") }
    fun requestTelemetry(): String? { ready()?.let { return it }; return send(MeshCoreAdminProto.telemetryRequest(key()), "the telemetry request") }

    /**
     * Sends a CLI command. A changing command needs [confirmedKeyHex] equal to the chosen node's key (the screen asks first,
     * naming the node). Needs an admin login.
     */
    fun cli(command: String, confirmedKeyHex: String? = null): String? {
        ready()?.let { return it }
        val c = command.trim()
        val k = kind(c) ?: return "That command is not offered here."
        if (state.login != McLogin.ADMIN) return "Log in as admin first."
        if (k == "change" && confirmedKeyHex != state.target!!.keyHex) return "Confirm the change for ${state.target!!.name ?: "this node"} first."
        val err = send(MeshCoreAdminProto.cli(key(), clock.wallMs() / 1000, c), "\"$c\"")
        if (err == null) publish(state.copy(console = (state.console + McLine(clock.wallMs(), true, c)).takeLast(200)))
        return err
    }

    /** Call about once a second: gives up on an answer after [TIMEOUT_MS]. */
    fun tick() {
        val w = state.waiting ?: return
        if (clock.monotonicMs() - waitingSince < TIMEOUT_MS) return
        publish(state.copy(waiting = null, login = if (state.login == McLogin.SENDING) McLogin.NONE else state.login,
            message = "No answer to $w. The node may be out of range, or busy; try again."))
    }

    // ------------------------------------------------------------------ radio events

    override fun onMeshCoreNode(publicKeyHex: String, type: Int, name: String?, lat: Double?, lon: Double?, fromContacts: Boolean) {
        if (!fromContacts || type !in 2..4 || publicKeyHex.length != 64) return
        known[publicKeyHex] = McNode(publicKeyHex, name, type)
        publish(state.copy(nodes = known.values.sortedWith(compareBy({ it.type }, { (it.name ?: "~").lowercase() }))))
    }

    override fun onMeshCoreResponse(frame: ByteArray) {
        val t = state.target ?: return
        val now = clock.wallMs()
        MeshCoreAdminProto.parseLogin(frame)?.let { l ->
            if (l.prefixHex != t.prefixHex) return
            publish(state.copy(waiting = null, login = if (!l.ok) McLogin.FAILED else if (l.admin) McLogin.ADMIN else McLogin.GUEST,
                message = if (!l.ok) "Login refused: wrong password, or this node does not accept logins." else if (!l.admin) "Logged in as a guest: status and telemetry only." else null))
            return
        }
        MeshCoreAdminProto.parseStatus(frame)?.let { s ->
            if (s.prefixHex != t.prefixHex) return
            publish(state.copy(waiting = null, status = s, statusMs = now)); return
        }
        MeshCoreAdminProto.parseTelemetry(frame)?.let { (p, r) ->
            if (p != t.prefixHex) return
            publish(state.copy(waiting = null, telemetry = r, telemetryMs = now)); return
        }
        MeshCoreAdminProto.parseMessage(frame)?.let { m ->
            if (m.prefixHex != t.prefixHex || m.txtType != MeshCoreAdminProto.TXT_CLI) return
            publish(state.copy(waiting = null, console = (state.console + McLine(now, false, m.text)).takeLast(200)))
        }
    }

    override fun onRadioState(state: meshsurvey.core.radio.RadioState, detail: String) {
        if (state != meshsurvey.core.radio.RadioState.READY && this.state.login != McLogin.NONE) {
            publish(this.state.copy(login = McLogin.NONE, waiting = null))
        }
    }
}
