package meshsurvey.core.radio

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Base for byte-stream links (USB serial, TCP). Reads on a background thread, writes on a
 * single writer thread, and delivers every callback through [post] (the UI/main thread).
 */
abstract class StreamLinkBase(private val post: (Runnable) -> Unit) : RadioLink {
    @Volatile private var closed = false
    private var listener: RadioLink.Listener? = null
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "radio-writer").apply { isDaemon = true } }
    private var out: OutputStream? = null
    /** null while the protocol is being probed: both framings are watched. */
    @Volatile private var framing: MeshProtocol? = null
    /** Protocol known in advance (e.g. Meshtastic's TCP port 4403); null = probe on connect. */
    protected open val initialProtocol: MeshProtocol? = null
    override val detectedProtocol: MeshProtocol? get() = initialProtocol
    override fun setProtocol(p: MeshProtocol) { framing = p }
    /** For a link that learns while opening that it must probe after all (TCP falling back to MeshCore's port). */
    protected fun probeFraming() { framing = null }

    /** Open the transport (called on a background thread). */
    protected abstract fun openStreams(): Pair<InputStream, OutputStream>
    protected abstract fun closeTransport()
    /** Called once after opening, before the handshake (e.g. wake a sleeping serial device). */
    protected open fun afterOpen(out: OutputStream) {}

    override fun start(listener: RadioLink.Listener) {
        this.listener = listener
        framing = initialProtocol
        post.invoke(Runnable { listener.onLinkState(LinkState.CONNECTING, description) })
        Thread({
            try {
                val (input, output) = openStreams()
                out = output
                afterOpen(output)
                post.invoke(Runnable { if (!closed) listener.onLinkState(LinkState.CONNECTED, description) })
                val framer = StreamFramer(
                    onFrame = { frame -> post.invoke(Runnable { if (!closed) listener.onFromRadio(frame) }) },
                    onText = { t -> post.invoke(Runnable { if (!closed) listener.onDebugText(t) }) },
                )
                val mc = MeshCoreFramer({ frame -> post.invoke(Runnable { if (!closed) listener.onMeshCoreFrame(frame) }) })
                // While probing, only a well-formed DEVICE_INFO answer counts as MeshCore (a Meshtastic console may print '>').
                mc.accept = { f -> framing == MeshProtocol.MESHCORE || (f.size >= 4 && (f[0].toInt() and 0xff) == MeshCore.RESP_DEVICE_INFO) }
                val buf = ByteArray(1024)
                while (!closed) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    when (framing) {
                        MeshProtocol.MESHTASTIC -> framer.feed(buf, n)
                        MeshProtocol.MESHCORE -> mc.feed(buf, n)
                        null -> {
                            var found = false
                            val prev = mc.accept
                            mc.accept = { f -> prev(f).also { if (it) found = true } }
                            mc.feed(buf, n)
                            mc.accept = prev
                            if (found) framing = MeshProtocol.MESHCORE else framer.feed(buf, n)
                        }
                    }
                }
                if (!closed) post.invoke(Runnable { listener.onLinkState(LinkState.DISCONNECTED, "connection closed by device") })
            } catch (e: Exception) {
                if (!closed) post.invoke(Runnable { listener.onLinkState(LinkState.FAILED, e.message ?: e.toString()) })
            } finally {
                try { closeTransport() } catch (_: Exception) {}
            }
        }, "radio-reader").apply { isDaemon = true }.start()
    }

    override fun send(toRadio: ByteArray): Boolean {
        val o = out ?: return false
        if (closed || framing == MeshProtocol.MESHCORE) return false
        val frame = StreamFramer.encode(toRadio)
        writer.execute { try { o.write(frame); o.flush() } catch (_: Exception) {} }
        return true
    }

    /** Radiating send: the permit is asked again on the writer thread, right before the bytes go out (RF-01). */
    override fun send(toRadio: ByteArray, permit: TxPermit): Boolean {
        val o = out ?: return false
        if (closed || framing == MeshProtocol.MESHCORE || !permit.allowed()) return false
        val frame = StreamFramer.encode(toRadio)
        writer.execute {
            if (closed || !permit.allowed()) { post.invoke(Runnable { permit.cancelled() }); return@execute }
            // a failed write never reached the radio: report it as not sent, so it is not scored as a miss for the far radio
            try { o.write(frame); o.flush() } catch (_: Exception) { post.invoke(Runnable { permit.cancelled() }) }
        }
        return true
    }

    override fun sendMeshCore(frame: ByteArray): Boolean {
        val o = out ?: return false
        if (closed || framing == MeshProtocol.MESHTASTIC) return false
        val bytes = MeshCore.frameToRadio(frame)
        writer.execute { try { o.write(bytes); o.flush() } catch (_: Exception) {} }
        return true
    }

    /** A MeshCore frame that transmits (ping, discovery, trace): like [send] with a permit, asked again on the writer thread. */
    override fun sendMeshCore(frame: ByteArray, permit: TxPermit): Boolean {
        val o = out ?: return false
        if (closed || framing == MeshProtocol.MESHTASTIC || !permit.allowed()) return false
        val bytes = MeshCore.frameToRadio(frame)
        writer.execute {
            if (closed || !permit.allowed()) { post.invoke(Runnable { permit.cancelled() }); return@execute }
            // a failed write never reached the radio: report it as not sent, so it is not scored as a miss for the far radio
            try { o.write(bytes); o.flush() } catch (_: Exception) { post.invoke(Runnable { permit.cancelled() }) }
        }
        return true
    }

    override fun close() {
        closed = true
        writer.execute { try { closeTransport() } catch (_: Exception) {} }
        writer.shutdown()
    }
}

/** Meshtastic TCP API (Wi-Fi/Ethernet nodes, default port 4403), or a MeshCore Wi-Fi companion radio (probed). */
class TcpLink(
    private val host: String,
    private val port: Int = MESHTASTIC_PORT,
    /** null = probe on connect. */
    protocol: MeshProtocol? = if (port == MESHTASTIC_PORT) MeshProtocol.MESHTASTIC else null,
    /** false = the user typed no port: if Meshtastic's port refuses, MeshCore's Wi-Fi companion port is tried before giving up. */
    private val portTyped: Boolean = true,
    post: (Runnable) -> Unit,
) : StreamLinkBase(post) {
    companion object {
        const val MESHTASTIC_PORT = 4403
        /** MeshCore Wi-Fi companion firmware listens here. */
        const val MESHCORE_PORT = 5000

        /**
         * Reads what the user typed: "192.168.1.20", "meshtastic.local:4403", "http://192.168.1.20/" or "[fe80::1]:5000".
         * Returns the host and the port, null when none was typed.
         */
        fun parseAddress(input: String): Pair<String, Int?> {
            var t = input.trim().substringAfter("://").substringBefore("/").trim()
            if (t.isEmpty()) throw IllegalArgumentException("Enter the node's host name or IP")
            if (t.startsWith("[")) {   // IPv6 in brackets, optional port after
                val host = t.substringAfter("[").substringBefore("]")
                return host to t.substringAfter("]", "").removePrefix(":").toIntOrNull()
            }
            if (t.count { it == ':' } > 1) return t to null   // bare IPv6, no port
            val port = t.substringAfter(":", "").trim()
            t = t.substringBefore(":").trim()
            if (t.isEmpty()) throw IllegalArgumentException("Enter the node's host name or IP")
            if (port.isNotEmpty() && (port.toIntOrNull() ?: 0) !in 1..65535) throw IllegalArgumentException("\"$port\" is not a port number")
            return t to port.toIntOrNull()
        }

        /** A link for what the user typed (see [parseAddress]). */
        fun forAddress(input: String, post: (Runnable) -> Unit): TcpLink {
            val (h, p) = parseAddress(input)
            return TcpLink(h, p ?: MESHTASTIC_PORT, post = post, portTyped = p != null)
        }
    }

    override val kind = LinkKind.TCP
    @Volatile private var usedPort = port
    override val description get() = "TCP $host:$usedPort"
    /** 4403 is Meshtastic's API port; any other port is probed (MeshCore companion radios over Wi-Fi use their own port). */
    @Volatile private var proto: MeshProtocol? = protocol
    override val initialProtocol: MeshProtocol? get() = proto
    private var socket: Socket? = null

    override fun openStreams(): Pair<InputStream, OutputStream> {
        val s = try { open(port) } catch (e: java.net.ConnectException) {
            if (portTyped || port != MESHTASTIC_PORT) throw IOException(unreachable(port, e), e)
            // Nothing listens on Meshtastic's port: perhaps a MeshCore Wi-Fi companion radio.
            try { open(MESHCORE_PORT).also { usedPort = MESHCORE_PORT; proto = null; probeFraming() } }
            catch (e2: IOException) { throw IOException(unreachable(port, e) + " Port $MESHCORE_PORT (MeshCore) did not answer either.", e2) }
        } catch (e: java.net.UnknownHostException) {
            throw IOException("\"$host\" was not found on this network. Use the radio's IP address (shown on its screen, " +
                "in its app, or in your router's list of devices).", e)
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("No answer from $host:$port within 8 s. Check that this device and the radio are on the same Wi-Fi " +
                "network and that the address is right.", e)
        }
        socket = s
        return s.getInputStream() to s.getOutputStream()
    }

    private fun open(p: Int): Socket {
        val s = Socket()
        try { s.connect(InetSocketAddress(host, p), 8_000) } catch (e: IOException) { runCatching { s.close() }; throw e }
        s.tcpNoDelay = true
        return s
    }

    private fun unreachable(p: Int, e: Exception) = "$host refused a connection on port $p (${e.message}). Meshtastic radios need " +
        "Wi-Fi or Ethernet turned on in their Network settings and use port $MESHTASTIC_PORT; MeshCore Wi-Fi companion radios use " +
        "port $MESHCORE_PORT (type host:$MESHCORE_PORT)."

    override fun closeTransport() { socket?.close() }
}
