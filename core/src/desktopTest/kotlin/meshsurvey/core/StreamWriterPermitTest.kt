package meshsurvey.core

import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.LinkState
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.radio.StreamFramer
import meshsurvey.core.radio.StreamLinkBase
import meshsurvey.core.radio.TxPermit
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * RF-01 on the real stream writer thread: a radiating send accepted while the writer is busy is dropped if its permit is
 * withdrawn before the writer reaches it. Ordinary (non-radiating) frames are unaffected.
 */
class StreamWriterPermitTest {
    /** Output whose first write blocks until [release] opens. */
    private class GatedOut(private val release: CountDownLatch, private val entered: CountDownLatch) : OutputStream() {
        val bytes = ByteArrayOutputStream()
        private var first = true
        @Synchronized override fun write(b: Int) { bytes.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (first) { first = false; entered.countDown(); release.await(5, TimeUnit.SECONDS) }
            synchronized(this) { bytes.write(b, off, len) }
        }
        @Synchronized fun snapshot(): ByteArray = bytes.toByteArray()
    }

    private class TestStreamLink(private val out: OutputStream) : StreamLinkBase({ it.run() }) {
        override val kind = LinkKind.SERIAL
        override val description = "gated"
        private val feed = PipedOutputStream()
        private val input: InputStream = PipedInputStream(feed)
        override fun openStreams() = input to out
        override fun closeTransport() { runCatching { feed.close() } }
    }

    private fun contains(hay: ByteArray, needle: ByteArray) =
        (0..hay.size - needle.size).any { i -> needle.indices.all { hay[i + it] == needle[it] } }

    @Test fun aSendWhoseWriteFailsIsReportedAsNotSent() {
        val broken = object : OutputStream() { override fun write(b: Int) { throw java.io.IOException("cable pulled") } }
        val link = TestStreamLink(broken)
        val connected = CountDownLatch(1)
        link.start(object : RadioLink.Listener {
            override fun onLinkState(state: LinkState, detail: String) { if (state == LinkState.CONNECTED) connected.countDown() }
            override fun onFromRadio(bytes: ByteArray) {}
        })
        assertTrue(connected.await(5, TimeUnit.SECONDS))
        val cancelled = CountDownLatch(1)
        assertTrue(link.send(byteArrayOf(9, 9, 9), TxPermit({ true }) { cancelled.countDown() }))
        assertTrue(cancelled.await(5, TimeUnit.SECONDS), "a ping that never left must not be scored as sent")
        link.close()
    }

    @Test fun permitIsCheckedAgainWhenTheWriterReachesTheSend() {
        val release = CountDownLatch(1); val entered = CountDownLatch(1)
        val out = GatedOut(release, entered)
        val link = TestStreamLink(out)
        val connected = CountDownLatch(1)
        link.start(object : RadioLink.Listener {
            override fun onLinkState(state: LinkState, detail: String) { if (state == LinkState.CONNECTED) connected.countDown() }
            override fun onFromRadio(bytes: ByteArray) {}
        })
        assertTrue(connected.await(5, TimeUnit.SECONDS))
        val first = byteArrayOf(1, 2, 3); val radiating = byteArrayOf(9, 9, 9, 9); val later = byteArrayOf(4, 5, 6)
        assertTrue(link.send(first))                                   // occupies the writer
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val authorized = AtomicBoolean(true); val cancelled = AtomicInteger()
        assertTrue(link.send(radiating, TxPermit({ authorized.get() }) { cancelled.incrementAndGet() }))   // accepted, queued
        authorized.set(false)                                          // RX-only / STOP before the writer gets to it
        assertTrue(link.send(later))
        release.countDown()
        val deadline = System.currentTimeMillis() + 5000
        while (!contains(out.snapshot(), StreamFramer.encode(later)) && System.currentTimeMillis() < deadline) Thread.sleep(10)
        val written = out.snapshot()
        assertTrue(contains(written, StreamFramer.encode(first)))
        assertTrue(contains(written, StreamFramer.encode(later)))
        assertTrue(!contains(written, StreamFramer.encode(radiating)), "the withdrawn send must not be written")
        assertEquals(1, cancelled.get())
        link.close()
    }

    /** The same for a MeshCore frame that transmits (ping, discovery, trace): STOP before the writer reaches it drops it. */
    @Test fun aMeshCoreProbeWithdrawnBeforeTheWriterReachesItIsNotWritten() {
        val release = CountDownLatch(1); val entered = CountDownLatch(1)
        val out = GatedOut(release, entered)
        val link = TestStreamLink(out)
        val connected = CountDownLatch(1)
        link.start(object : RadioLink.Listener {
            override fun onLinkState(state: LinkState, detail: String) { if (state == LinkState.CONNECTED) connected.countDown() }
            override fun onFromRadio(bytes: ByteArray) {}
        })
        assertTrue(connected.await(5, TimeUnit.SECONDS))
        link.setProtocol(MeshProtocol.MESHCORE)
        val first = byteArrayOf(22, 3); val probe = byteArrayOf(3, 0, 7, 7, 7, 7); val later = byteArrayOf(22, 4)
        assertTrue(link.sendMeshCore(first))                           // occupies the writer
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val authorized = AtomicBoolean(true); val cancelled = AtomicInteger()
        assertTrue(link.sendMeshCore(probe, TxPermit({ authorized.get() }) { cancelled.incrementAndGet() }))
        authorized.set(false)                                          // STOP / RX-only
        assertTrue(link.sendMeshCore(later))
        release.countDown()
        val deadline = System.currentTimeMillis() + 5000
        while (!contains(out.snapshot(), MeshCore.frameToRadio(later)) && System.currentTimeMillis() < deadline) Thread.sleep(10)
        val written = out.snapshot()
        assertTrue(contains(written, MeshCore.frameToRadio(first)))
        assertTrue(contains(written, MeshCore.frameToRadio(later)))
        assertTrue(!contains(written, MeshCore.frameToRadio(probe)), "the withdrawn probe must not be written")
        assertEquals(1, cancelled.get())
        link.close()
    }
}
