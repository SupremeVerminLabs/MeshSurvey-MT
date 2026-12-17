package meshsurvey.core.radio

import meshsurvey.core.util.hexToBytes
import meshsurvey.core.util.toHex
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Client for the `meshsurvey-ble` helper process (desktopApp/native/windows-ble), which gives the
 * desktop app Bluetooth LE on Windows. The helper speaks one text line per message over
 * stdin/stdout (protocol documented at the top of meshsurvey-ble.cpp).
 *
 * The helper only moves Meshtastic phone-API bytes. Every rule about what may be transmitted
 * stays in [RadioClient] and the A/B test controller, exactly as for USB, TCP and Android BLE.
 */
class BleHelperProcess(
    command: List<String>,
    private val onLine: (String) -> Unit,
    private val onExit: (Int?) -> Unit,
) {
    private val proc: Process = ProcessBuilder(command).start()
    private val out = proc.outputStream.bufferedWriter()

    init {
        live += this
        thread(isDaemon = true, name = "ble-helper-stdout") {
            try { proc.inputStream.bufferedReader().forEachLine { onLine(it.trimEnd()) } } catch (_: IOException) {}
            onExit(runCatching { proc.waitFor(); proc.exitValue() }.getOrNull())
        }
        thread(isDaemon = true, name = "ble-helper-stderr") {
            try { proc.errorStream.bufferedReader().forEachLine { onLine("log stderr: $it") } } catch (_: IOException) {}
        }
    }

    val alive: Boolean get() = proc.isAlive

    @Synchronized
    fun send(line: String): Boolean = try { out.write(line); out.write("\n"); out.flush(); true } catch (_: IOException) { false }

    /** Asks the helper to quit, then makes sure it is gone. Blocks up to ~2 s; call off the UI thread. */
    fun close() {
        send("quit")
        runCatching { out.close() }
        if (!proc.waitFor(2, TimeUnit.SECONDS)) proc.destroyForcibly()
        live -= this
    }

    companion object {
        /** Helpers still running. On exit each is asked to let go of its radio, so Windows does not keep holding it. */
        private val live: MutableSet<BleHelperProcess> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        init {
            // Also covers an exit that skips the window's close (the update installer, a crash, Ctrl+C): the helper drops
            // the Bluetooth link before the app is gone. Its own stdin closing would do the same, but only if it is not stuck.
            runCatching { Runtime.getRuntime().addShutdownHook(Thread({ closeAll() }, "ble-helper-shutdown")) }
        }

        /** Releases every radio held by a helper, all at once; returns within about 3 s. */
        fun closeAll() {
            val all = live.toList()
            if (all.isEmpty()) return
            val threads = all.map { h -> thread(name = "ble-helper-exit") { runCatching { h.send("disconnect"); h.close() } } }
            val until = System.currentTimeMillis() + 3_000
            threads.forEach { it.join((until - System.currentTimeMillis()).coerceAtLeast(1)) }
        }
    }
}

/** [protocol] null = not seen advertising (a paired device); the protocol is then found when connecting. */
data class BleDevice(val address: String, val name: String, val rssi: Int?, val paired: Boolean, val protocol: MeshProtocol? = MeshProtocol.MESHTASTIC)

sealed class BleScanResult {
    data class Found(val devices: List<BleDevice>) : BleScanResult()
    data class Unavailable(val reason: String) : BleScanResult()
}

object BleHelperScan {
    /** Parses `dev|devmc <address> <rssi|-> <paired 0|1> <name…>` (devmc = advertises the MeshCore / Nordic UART service). */
    fun parseDevice(line: String): BleDevice? {
        val p = line.split(" ", limit = 5)
        if (p.size < 4 || (p[0] != "dev" && p[0] != "devmc")) return null
        val mc = p[0] == "devmc"
        val paired = p[3] == "1"
        val name = p.getOrNull(4)?.trim().orEmpty()
        // Decided by the advertised service; a paired radio not heard now keeps MeshCore's own "MeshCore-…" name as a hint.
        val proto = when { mc -> MeshProtocol.MESHCORE; paired && p[2] == "-" && name.startsWith("MeshCore", ignoreCase = true) -> MeshProtocol.MESHCORE
            paired && p[2] == "-" -> null; else -> MeshProtocol.MESHTASTIC }
        return BleDevice(p[1], name.ifEmpty { if (mc) "MeshCore radio (no name)" else "Meshtastic" }, p[2].toIntOrNull(), paired, proto)
    }

    fun adapterMessage(state: String): String? = when (state) {
        "ok" -> null
        "off" -> "Bluetooth is turned off. Turn it on in Windows Settings → Bluetooth & devices."
        "none" -> "No Bluetooth adapter found on this PC."
        "nole" -> "This PC's Bluetooth adapter does not support Bluetooth Low Energy."
        else -> "Bluetooth adapter state unknown ($state)."
    }

    /** Runs a short-lived helper: checks the adapter, scans [seconds], lists Meshtastic radios. Blocking. */
    fun scan(command: List<String>, seconds: Int = 5): BleScanResult {
        val lines = LinkedBlockingQueue<String>()
        val helper = try {
            BleHelperProcess(command, { lines.put(it) }, { lines.put("__exit $it") })
        } catch (e: IOException) {
            return BleScanResult.Unavailable("Bluetooth helper could not start: ${e.message}")
        }
        try {
            fun next(timeoutMs: Long): String? = lines.poll(timeoutMs, TimeUnit.MILLISECONDS)
            fun await(prefix: String, timeoutMs: Long): String? {
                val end = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val left = end - System.currentTimeMillis()
                    if (left <= 0) return null
                    val l = next(left) ?: return null
                    if (l.startsWith("__exit")) return l
                    if (l.startsWith(prefix)) return l
                }
            }
            helper.send("adapter")
            val a = await("adapter", 10_000) ?: return BleScanResult.Unavailable("Bluetooth helper did not respond.")
            if (a.startsWith("__exit")) return BleScanResult.Unavailable("Bluetooth helper stopped unexpectedly.")
            adapterMessage(a.removePrefix("adapter").trim())?.let { return BleScanResult.Unavailable(it) }
            helper.send("scan $seconds")
            val found = LinkedHashMap<String, BleDevice>()
            val end = System.currentTimeMillis() + (seconds + 15) * 1000L
            while (System.currentTimeMillis() < end) {
                val l = next(end - System.currentTimeMillis()) ?: break
                when {
                    l == "scan-done" || l.startsWith("__exit") -> break
                    l.startsWith("dev ") || l.startsWith("devmc ") -> parseDevice(l)?.let { found[it.address] = it }
                    l.startsWith("error scan") -> return BleScanResult.Unavailable("Bluetooth scan failed: ${l.removePrefix("error scan").trim()}")
                }
            }
            return BleScanResult.Found(found.values.toList())
        } finally {
            helper.close()
        }
    }
}

/**
 * A [RadioLink] over the helper process. Pairs first when a PIN is given (Meshtastic radios
 * require an encrypted, paired link), then connects. Callbacks are delivered through [post] so the
 * engine sees them on its single thread, like every other link.
 */
class HelperBleLink(
    private val command: List<String>,
    private val address: String,
    private val name: String,
    private val pin: String?,
    private val post: (Runnable) -> Unit,
    /**
     * Asks the user for the PIN the radio shows, when Windows needs one during pairing and none was entered. Called with
     * the answer callback (null = cancelled); returns a function that closes the prompt (pairing finished or failed).
     * Without it, a link with no PIN connects without pairing first (older behaviour).
     */
    private val askPin: ((answer: (String?) -> Unit) -> (() -> Unit))? = null,
) : RadioLink {
    override val kind = LinkKind.BLE
    override val description = "Bluetooth $name"
    private var helper: BleHelperProcess? = null
    private var listener: RadioLink.Listener? = null
    @Volatile private var connected = false
    @Volatile private var closed = false
    /** Reported by the helper on connect (which Bluetooth service the radio offers). */
    @Volatile private var proto = MeshProtocol.MESHTASTIC
    override val detectedProtocol: MeshProtocol get() = proto
    /** When pairing/connecting was requested; the link fails if the helper has not answered within [CONNECT_TIMEOUT_MS]. */
    private var connectStartedMs: Long? = null
    /** Windows' old pairing was removed once in this attempt (a reflashed radio forgot it); a second refusal fails the link. */
    private var repaired = false

    companion object {
        const val STALE_PAIRING_RETRY = "the radio refused Windows' old pairing (it may have been reflashed); removing it and " +
            "pairing again. Enter the radio's PIN if asked (shown on its screen; 123456 on radios without one)."
        /** What to try when the radio still refuses the pairing. */
        fun staleAdvice(afterRepair: Boolean) = (if (afterRepair) "Pairing again did not help. " else "") +
            "Make sure no phone or other computer is connected to the radio (a MeshCore radio takes one connection at a time), " +
            "then remove the radio in Windows Settings > Bluetooth & devices, restart the radio and connect again with its PIN."
        const val CONNECT_TIMEOUT_MS = 160_000L
        /** Writes waiting for the helper beyond this are refused (a stuck helper must not grow an unbounded queue). */
        const val MAX_QUEUED = 64
    }

    /**
     * Helper protocol 2+ answers every "tx" with "txdone" once its Bluetooth write finished (RF-01 follow-up). The app then
     * keeps at most one command with the helper and holds the rest here, asking each radiating send's permit again just
     * before it is handed over. Protocol 3 also tags radiating sends ("txr <id> <hex>") and can cancel the one the helper
     * holds ("cancel <id>", read by the helper's own stdin thread even while it is busy), so after STOP nothing waits inside
     * the helper either; only a write the helper has already started can still reach the radio. Protocol 1 helpers (no
     * "txdone") are written to directly, as before. All of this runs on the engine thread ([send], [tick], the posted [handle]).
     */
    private var helperProtocol = 1
    private var txInFlight = false
    private val txQueue = ArrayDeque<Pair<String, TxPermit?>>()
    /** Protocol 3: the radiating send the helper holds now (its id and permit), and whether a cancel was already sent for it. */
    private var heldId = 0L
    private var heldPermit: TxPermit? = null
    private var heldCancelSent = false
    private var nextTxrId = 0L

    private fun pumpTx() {
        val h = helper ?: return
        while (!txInFlight && txQueue.isNotEmpty()) {
            val (line, permit) = txQueue.removeFirst()
            if (permit != null && !permit.allowed()) { permit.cancelled(); continue }
            val out = if (permit != null && helperProtocol >= 3) { nextTxrId++; "txr $nextTxrId ${line.removePrefix("tx ")}" } else line
            if (!h.send(out)) { permit?.cancelled(); continue }
            txInFlight = true
            if (permit != null && helperProtocol >= 3) { heldId = nextTxrId; heldPermit = permit; heldCancelSent = false }
        }
    }

    /** Protocol 3: the send the helper holds lost its permit: ask the helper to drop it ("txcancelled" comes back if it did). */
    override fun recheckPermits() {
        val p = heldPermit ?: return
        if (heldCancelSent || p.allowed()) return
        heldCancelSent = helper?.send("cancel $heldId") == true
    }

    private fun clearHeld() { heldId = 0; heldPermit = null; heldCancelSent = false }

    /** Link gone: nothing held may be written later; held radiating sends are reported as cancelled. */
    private fun dropQueuedTx() {
        txInFlight = false
        clearHeld()        // a send the helper holds when the link goes is lost with it; it was counted as handed over
        val held = txQueue.toList(); txQueue.clear()
        held.forEach { (_, p) -> p?.cancelled() }
    }

    private fun queueTx(line: String, permit: TxPermit?): Boolean {
        val h = helper ?: return false
        if (helperProtocol < 2) return (permit == null || permit.allowed()) && h.send(line)
        if (txQueue.size >= MAX_QUEUED) return false
        txQueue.addLast(line to permit)
        pumpTx()
        return true
    }

    /** Closes an open PIN prompt (pairing finished, failed or the link closed). */
    private var closePrompt: (() -> Unit)? = null
    private fun endPrompt() { closePrompt?.let { closePrompt = null; it() } }

    override fun tick() {
        recheckPermits()   // backstop for permits that turned false without a revoke (e.g. a sender's own condition)
        val t = connectStartedMs ?: return
        if (connected || closed || System.currentTimeMillis() - t < CONNECT_TIMEOUT_MS) return
        connectStartedMs = null
        listener?.onLinkState(LinkState.FAILED, "No answer from the radio over Bluetooth. Make sure no phone app is connected to it, " +
            "and enter its PIN (shown on its screen; 123456 on radios without one).")
        helper?.let { h -> helper = null; thread(isDaemon = true) { h.close() } }
    }

    override fun start(listener: RadioLink.Listener) {
        this.listener = listener
        listener.onLinkState(LinkState.CONNECTING, "$description: starting Bluetooth")
        helper = try {
            BleHelperProcess(command, { l -> post(Runnable { handle(l) }) }, { code -> post(Runnable { exited(code) }) })
        } catch (e: IOException) {
            listener.onLinkState(LinkState.FAILED, "Bluetooth helper could not start: ${e.message}")
            null
        }
    }

    private fun handle(l: String) {
        if (closed) return
        val ls = listener ?: return
        val h = helper ?: return
        when {
            l.startsWith("ready") -> {
                helperProtocol = l.split(" ").getOrNull(2)?.toIntOrNull() ?: 1
                connectStartedMs = System.currentTimeMillis()
                pairOrConnect(ls, h)
            }
            // The radio refused Windows' stored pairing: remove it and pair again, once.
            l.startsWith("error connect stalebond") -> {
                val why = l.removePrefix("error connect stalebond").trim()
                if (!repaired && canPair()) {
                    repaired = true
                    connectStartedMs = System.currentTimeMillis()
                    ls.onLinkState(LinkState.CONNECTING, "$description: $STALE_PAIRING_RETRY")
                    h.send("unpair $address")
                } else ls.onLinkState(LinkState.FAILED, "Bluetooth: $why. ${staleAdvice(repaired)}")
            }
            l == "unpaired" -> pairOrConnect(ls, h)
            l.startsWith("error unpair") -> ls.onLinkState(LinkState.FAILED,
                "Bluetooth: could not remove Windows' old pairing with this radio (${l.removePrefix("error unpair").trim()}). ${staleAdvice(false)}")
            l == "pin-request" -> {
                ls.onLinkState(LinkState.CONNECTING, "$description: enter the PIN shown on the radio's screen")
                val ask = askPin
                if (ask == null) h.send("pin-cancel")
                else closePrompt = ask { answer ->
                    val d = answer?.filter(Char::isDigit).orEmpty()
                    helper?.send(if (d.isEmpty()) "pin-cancel" else "pin $d")
                }
            }
            l == "paired" -> { endPrompt(); ls.onLinkState(LinkState.CONNECTING, "$description: connecting"); h.send("connect $address") }
            l.startsWith("error pair") -> { endPrompt(); ls.onLinkState(LinkState.FAILED,
                "Pairing failed: ${l.removePrefix("error pair").trim()}. Check the PIN: radios with a screen show it (a new one for " +
                    "each pairing attempt in random-PIN mode); screenless radios such as the RAK4631 use 123456 unless changed.") }
            l.startsWith("connected") -> {
                proto = if (l.split(" ").getOrNull(2) == "meshcore") MeshProtocol.MESHCORE else MeshProtocol.MESHTASTIC
                connected = true; connectStartedMs = null; ls.onLinkState(LinkState.CONNECTED, description)
            }
            l.startsWith("log connect:") -> ls.onLinkState(LinkState.CONNECTING, "$description: " + l.removePrefix("log connect:").trim())
            l.startsWith("error connect") -> ls.onLinkState(LinkState.FAILED, "Bluetooth: ${l.removePrefix("error connect").trim()}")
            l.startsWith("rx ") -> l.substring(3).hexToBytes()?.let { if (proto == MeshProtocol.MESHCORE) ls.onMeshCoreFrame(it) else ls.onFromRadio(it) }
                ?: ls.onDebugText("Bluetooth helper sent malformed data")
            l.startsWith("txcancelled ") -> if (l.substringAfter(' ').trim().toLongOrNull() == heldId) { heldPermit?.cancelled(); clearHeld() }
            l == "txdone" -> { txInFlight = false; clearHeld(); pumpTx() }
            l == "lost" -> { connected = false; dropQueuedTx(); ls.onLinkState(LinkState.DISCONNECTED, "Bluetooth link lost") }
            l.startsWith("error ") || l.startsWith("log ") -> ls.onDebugText("Bluetooth: " + l.substringAfter(' '))
        }
    }

    private fun canPair() = askPin != null || pin?.any(Char::isDigit) == true

    /** Pairs first when a PIN is known or can be asked for, otherwise connects straight away. */
    private fun pairOrConnect(ls: RadioLink.Listener, h: BleHelperProcess) {
        val p = pin?.trim()?.filter(Char::isDigit)?.ifEmpty { null }
        when {
            p != null -> { ls.onLinkState(LinkState.CONNECTING, "$description: pairing"); h.send("pair $address $p") }
            // no PIN entered: pair, and ask the user only if the radio really wants one
            askPin != null -> { ls.onLinkState(LinkState.CONNECTING, "$description: pairing"); h.send("pair $address -") }
            else -> { ls.onLinkState(LinkState.CONNECTING, "$description: connecting"); h.send("connect $address") }
        }
    }

    private fun exited(code: Int?) {
        if (closed) return
        val was = connected
        connected = false
        dropQueuedTx()
        listener?.onLinkState(if (was) LinkState.DISCONNECTED else LinkState.FAILED, "Bluetooth helper stopped (exit code ${code ?: "?"})")
    }

    override fun send(toRadio: ByteArray): Boolean {
        if (!connected || closed || proto != MeshProtocol.MESHTASTIC) return false
        return queueTx("tx " + toRadio.toHex(), null)
    }

    /** Radiating send: with a protocol 2 helper the permit is asked again right before the line goes to the helper. */
    override fun send(toRadio: ByteArray, permit: TxPermit): Boolean {
        if (!connected || closed || proto != MeshProtocol.MESHTASTIC || !permit.allowed()) return false
        return queueTx("tx " + toRadio.toHex(), permit)
    }

    override fun sendMeshCore(frame: ByteArray): Boolean {
        if (!connected || closed || proto != MeshProtocol.MESHCORE) return false
        return queueTx("tx " + frame.toHex(), null)
    }

    /** A MeshCore frame that transmits: queued with its permit, so STOP drops it here or cancels it inside the helper (protocol 3). */
    override fun sendMeshCore(frame: ByteArray, permit: TxPermit): Boolean {
        if (!connected || closed || proto != MeshProtocol.MESHCORE || !permit.allowed()) return false
        return queueTx("tx " + frame.toHex(), permit)
    }

    override fun close() {
        if (closed) return
        endPrompt()
        closed = true
        connected = false
        dropQueuedTx()
        val h = helper
        helper = null
        if (h != null) thread(isDaemon = true, name = "ble-helper-close") { h.send("disconnect"); h.close() }
        listener?.onLinkState(LinkState.DISCONNECTED, "closed")
    }
}

/** Parses the helper's Windows location lines (`pos <lat> <lon> <acc> <alt> <epoch_ms> <source>`). */
object OsLocation {
    /** Windows PositionSource: 0 cellular, 1 satellite, 2 Wi-Fi, 3 IP address, 4 unknown, 5 default, 6 obfuscated. */
    fun sourceLabel(src: Int) = when (src) { 0 -> "cellular"; 1 -> "satellite"; 2 -> "Wi-Fi"; 3 -> "IP address"; 6 -> "obfuscated"; else -> "unknown" }

    sealed class Result {
        data class Ok(val fix: meshsurvey.core.model.Fix, val sourceLabel: String) : Result()
        data class Rejected(val reason: String) : Result()
    }

    /**
     * IP-address and deliberately obfuscated positions are rejected (kilometres off). The fix keeps Windows' own
     * timestamp; one older than [maxAgeMs] is rejected so a cached position is never logged as current.
     */
    fun parse(line: String, nowWallMs: Long, nowMonoMs: Long, maxAgeMs: Long = 10_000): Result? {
        val p = line.split(" ")
        if (p.size < 7 || p[0] != "pos") return null
        val lat = p[1].toDoubleOrNull() ?: return null
        val lon = p[2].toDoubleOrNull() ?: return null
        val acc = p[3].toDoubleOrNull()
        val alt = p[4].toDoubleOrNull()
        val ts = p[5].toLongOrNull() ?: return null
        val src = p[6].toIntOrNull() ?: 4
        if (src == 3 || src == 6) return Result.Rejected("Windows only has an ${sourceLabel(src)} position (too coarse); not used")
        val age = nowWallMs - ts
        if (age > maxAgeMs) return Result.Rejected("Windows position is ${age / 1000} s old; waiting for a fresh one")
        val ageClamped = age.coerceAtLeast(0)
        return Result.Ok(meshsurvey.core.model.Fix(lat, lon, acc, if (src == 1) alt else null,
            nowWallMs - ageClamped, nowMonoMs - ageClamped, meshsurvey.core.model.FixSource.OS_LOCATION), sourceLabel(src))
    }
}
