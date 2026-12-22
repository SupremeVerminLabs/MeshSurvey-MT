package meshsurvey.core.sources

import meshsurvey.core.radio.LinkState
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Loopback only: proves the receive transports deliver bytes and never write anything back. */
class NetReceiveTest {
    private class Got : ReceiveTransport.Listener {
        val bytes = java.io.ByteArrayOutputStream(); val states = ArrayList<LinkState>(); val latch = CountDownLatch(1)
        @Synchronized override fun onState(state: LinkState, detail: String) { states += state }
        @Synchronized override fun onBytes(data: ByteArray, len: Int) { bytes.write(data, 0, len); latch.countDown() }
    }

    @Test fun tcpReadsAndSendsNothing() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val got = Got()
            val t = TcpReceive("127.0.0.1", server.localPort) { it.run() }
            t.start(got)
            server.accept().use { c ->
                c.getOutputStream().write(byteArrayOf(0xC0.toByte(), 0, 1, 2, 0xC0.toByte())); c.getOutputStream().flush()
                assertTrue(got.latch.await(5, TimeUnit.SECONDS))
                c.soTimeout = 300
                val sent = runCatching { c.getInputStream().read() }.getOrElse { -2 }     // -2: timed out with nothing from the client
                assertEquals(-2, sent)
            }
            t.close()
            assertEquals(5, got.bytes.size()); assertTrue(LinkState.CONNECTED in got.states)
        }
    }

    @Test fun udpDeliversEachDatagramWhole() {
        val port = DatagramSocket(0).use { it.localPort }
        val got = Got()
        val t = UdpReceive(port, null, { it.run() })
        t.start(got)
        DatagramSocket().use { s ->
            val payload = ByteArray(300) { it.toByte() }
            repeat(20) {
                s.send(DatagramPacket(payload, payload.size, InetAddress.getLoopbackAddress(), port))
                if (got.latch.await(100, TimeUnit.MILLISECONDS)) return@repeat
            }
        }
        assertTrue(got.latch.await(5, TimeUnit.SECONDS))
        t.close()
        assertEquals(0, got.bytes.size() % 300)
    }

    @Test fun addressParsing() {
        assertEquals("10.0.0.2" to 8001, TcpReceive.parse("10.0.0.2:8001", null))
        assertEquals("127.0.0.1" to 8001, TcpReceive.parse(":8001", 1))
        assertEquals("host" to 8001, TcpReceive.parse("host", 8001))
        assertEquals((null as String?) to 1700, UdpReceive.parse("", 1700))
        assertEquals("239.2.3.1" to 6969, UdpReceive.parse("239.2.3.1:6969", null))
        assertTrue(runCatching { TcpReceive.parse("host:99999", null) }.isFailure)
    }
}
