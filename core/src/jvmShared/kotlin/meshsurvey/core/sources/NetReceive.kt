package meshsurvey.core.sources

import meshsurvey.core.radio.LinkState
import java.io.InputStream
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.Socket

/**
 * Base for receive-only byte streams (TCP, serial). Reads on a background thread and delivers every callback through [post]
 * (the main thread), like the radio links. There is no output stream: nothing is ever written to the device or service.
 */
abstract class StreamReceiveBase(private val post: (Runnable) -> Unit) : ReceiveTransport {
    @Volatile private var closed = false

    /** Opens the transport on the background thread and returns its input. */
    protected abstract fun openInput(): InputStream
    protected abstract fun closeTransport()

    override fun start(listener: ReceiveTransport.Listener) {
        post(Runnable { listener.onState(LinkState.CONNECTING, description) })
        Thread({
            try {
                val input = openInput()
                post(Runnable { if (!closed) listener.onState(LinkState.CONNECTED, description) })
                val buf = ByteArray(4096)
                while (!closed) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    val copy = buf.copyOf(n)
                    post(Runnable { if (!closed) listener.onBytes(copy, copy.size) })
                }
                if (!closed) post(Runnable { listener.onState(LinkState.DISCONNECTED, "connection closed") })
            } catch (e: Exception) {
                if (!closed) post(Runnable { listener.onState(LinkState.FAILED, e.message ?: e.toString()) })
            } finally {
                runCatching { closeTransport() }
            }
        }, "source-reader").apply { isDaemon = true }.start()
    }

    override fun close() { closed = true; runCatching { closeTransport() } }
}

/** A TCP client that only reads (Dire Wolf's KISS port, an rtl_433 pipe, a CoT stream, a GPS relay). */
class TcpReceive(private val host: String, private val port: Int, post: (Runnable) -> Unit) : StreamReceiveBase(post) {
    override val transport = SourceTransport.TCP
    override val description = "TCP $host:$port"
    @Volatile private var socket: Socket? = null

    override fun openInput(): InputStream {
        val s = Socket()
        socket = s
        s.connect(InetSocketAddress(host, port), 8000)
        // No shutdownOutput(): Dire Wolf and nc treat a half-closed socket as the client leaving. We simply never write.
        return s.getInputStream()
    }

    override fun closeTransport() { socket?.close() }

    companion object {
        /** "host:port", "host" (with [defaultPort]) or ":port". */
        fun parse(address: String, defaultPort: Int?): Pair<String, Int> {
            val a = address.trim()
            val colon = a.lastIndexOf(':')
            val host = (if (colon >= 0) a.substring(0, colon) else a).trim().ifEmpty { "127.0.0.1" }
            val port = if (colon >= 0) a.substring(colon + 1).trim().toIntOrNull() else defaultPort
            require(port != null && port in 1..65535) { "Enter host:port, for example 127.0.0.1:${defaultPort ?: 8001}" }
            return host to port
        }
    }
}

/**
 * Listens on a UDP port, optionally joined to a multicast [group] (TAK SA: 239.2.3.1). Each datagram is delivered whole, in
 * one [ReceiveTransport.Listener.onBytes] call. Receive only: the socket is never used to send. [beforeOpen]/[afterClose]
 * let Android hold a Wi-Fi multicast lock while listening.
 */
class UdpReceive(
    private val port: Int,
    private val group: String?,
    private val post: (Runnable) -> Unit,
    private val beforeOpen: () -> Unit = {},
    private val afterClose: () -> Unit = {},
) : ReceiveTransport {
    override val transport = SourceTransport.UDP
    override val description = if (group != null) "UDP multicast $group:$port" else "UDP port $port"
    @Volatile private var closed = false
    @Volatile private var socket: MulticastSocket? = null

    override fun start(listener: ReceiveTransport.Listener) {
        post(Runnable { listener.onState(LinkState.CONNECTING, description) })
        Thread({
            try {
                beforeOpen()
                val s = MulticastSocket(null as java.net.SocketAddress?)
                s.reuseAddress = true
                s.bind(InetSocketAddress(port))      // not inside apply {}: there `port` would be the socket's own (-1)
                socket = s
                if (group != null) {
                    val g = InetAddress.getByName(group)
                    require(g.isMulticastAddress) { "$group is not a multicast address" }
                    // join on every interface that is up and can multicast (Wi-Fi and Ethernet both)
                    var joined = 0
                    NetworkInterface.getNetworkInterfaces()?.toList()?.filter { runCatching { it.isUp && it.supportsMulticast() && !it.isLoopback }.getOrDefault(false) }
                        ?.forEach { ni -> if (runCatching { s.joinGroup(InetSocketAddress(g, port), ni) }.isSuccess) joined++ }
                    if (joined == 0) s.joinGroup(InetSocketAddress(g, port), null)
                }
                post(Runnable { if (!closed) listener.onState(LinkState.CONNECTED, description) })
                val buf = ByteArray(65535)
                while (!closed) {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val copy = buf.copyOfRange(p.offset, p.offset + p.length)
                    post(Runnable { if (!closed) listener.onBytes(copy, copy.size) })
                }
            } catch (e: Exception) {
                if (!closed) post(Runnable { listener.onState(LinkState.FAILED, e.message ?: e.toString()) })
            } finally {
                runCatching { socket?.close() }
                runCatching { afterClose() }
            }
        }, "source-udp").apply { isDaemon = true }.start()
    }

    override fun close() { closed = true; runCatching { socket?.close() } }

    companion object {
        /** "6969" (any address), "239.2.3.1:6969" (multicast group) or "" (the [defaultPort]). Group is null for plain UDP. */
        fun parse(address: String, defaultPort: Int?): Pair<String?, Int> {
            val a = address.trim()
            val colon = a.lastIndexOf(':')
            val group = if (colon > 0) a.substring(0, colon).trim().ifEmpty { null } else null
            val port = (if (colon >= 0) a.substring(colon + 1) else a).trim().ifEmpty { null }?.toIntOrNull() ?: defaultPort
            require(port != null && port in 1..65535) { "Enter a UDP port, or group:port for multicast" }
            return group to port
        }
    }
}
