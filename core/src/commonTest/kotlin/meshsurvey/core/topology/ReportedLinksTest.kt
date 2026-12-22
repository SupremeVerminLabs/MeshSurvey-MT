package meshsurvey.core.topology

import meshsurvey.core.model.KnownNode
import meshsurvey.core.proto.ProtoWriter
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.topology.Topology.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReportedLinksTest {
    private fun neighbourInfo(reporter: Long?, vararg ns: Pair<Long, Float>): ByteArray {
        val w = ProtoWriter()
        if (reporter != null) w.uint32(1, reporter)
        w.uint32(3, 900)
        ns.forEach { (id, snr) -> w.message(4, ProtoWriter().uint32(1, id).float(2, snr)) }
        return w.toByteArray()
    }

    @Test fun decodesANeighbourReportAndDropsBadEntries() {
        val r = NeighbourReports.decode(0x0d000001, neighbourInfo(0x0d000001, 0x0d000002L to 6.25f, 0x0d000001L to 3f, 0xffffffffL to 1f,
            0x0d000003L to 99f), 1_000)!!
        assertEquals(0x0d000001, r.reporter)
        assertEquals(listOf(0x0d000002L, 0x0d000003L), r.neighbours.map { it.node })   // itself and broadcast left out
        assertEquals(6.25, r.neighbours[0].snr); assertNull(r.neighbours[1].snr)          // an impossible SNR is dropped, the node kept
        // No node_id in the message: the sender is the reporter.
        assertEquals(0x0d000009, NeighbourReports.decode(0x0d000009, neighbourInfo(null, 0x0d000002L to 1f), 1)!!.reporter)
        assertNull(NeighbourReports.decode(0x0d000009, byteArrayOf(0x0a, 0x7f), 1))
    }

    @Test fun keepsTheNewestReportPerNodeAndSurvivesAReload() {
        val a1 = NeighbourReports.Report(1, 1_000, listOf(NeighbourReports.Neighbour(2, 5.0)))
        val a2 = NeighbourReports.Report(1, 2_000, listOf(NeighbourReports.Neighbour(3, null)))
        val b = NeighbourReports.Report(7, 1_500, listOf(NeighbourReports.Neighbour(2, -3.5)))
        var meta: String? = null
        listOf(a1, b, a2).forEach { NeighbourReports.record({ meta }, { _, v -> meta = v }, it, 3_000) }
        val loaded = NeighbourReports.load { meta }
        assertEquals(listOf(a2, b), loaded)
        // Older than a week: forgotten.
        assertEquals(listOf(a2), NeighbourReports.merge(loaded, a2, 1_500 + NeighbourReports.KEEP_MS + 1))
        assertEquals(emptyList(), NeighbourReports.parse("not json"))
    }

    @Test fun contactPathLengthsFollowTheFirmwareEncoding() {
        val bytes = byteArrayOf(0x5c, 0x7a, 0x11, 0x22, 0x33, 0x44) + ByteArray(58)
        assertNull(ContactPaths.hops(0xff, bytes))                                   // no route learned yet
        assertEquals(emptyList(), ContactPaths.hops(0, bytes))                       // heard directly
        assertEquals(listOf("5c", "7a"), ContactPaths.hops(2, bytes))                // two repeaters, 1-byte hashes
        assertEquals(listOf("5c7a", "1122"), ContactPaths.hops(0x40 or 2, bytes))    // 2-byte hashes
        assertNull(ContactPaths.hops(0x3f, ByteArray(10)))                           // longer than the bytes given
    }

    @Test fun contactListFramesCarryTheirRoute() {
        val key = ByteArray(32) { (0x90 + it).toByte() }
        fun frame(len: Int, path: ByteArray) = byteArrayOf(MeshCore.RESP_CONTACT.toByte()) + key + byteArrayOf(1, 0, len.toByte()) +
            path + ByteArray(64 - path.size) + "Ana".encodeToByteArray() + ByteArray(29) + ByteArray(16)
        val c = MeshCore.decodeContact(frame(2, byteArrayOf(0x5c, 0x7a)))!!
        assertEquals(listOf("5c", "7a"), ContactPaths.hops(c.outPathLen, c.outPath))
        assertNull(ContactPaths.hops(MeshCore.decodeContact(frame(0xff, ByteArray(0)))!!.outPathLen, ByteArray(64)))
    }

    @Test fun reportsAndPathsBecomeReportedLinks() {
        val reports = listOf(NeighbourReports.Report(0x0d000001, 5_000, listOf(NeighbourReports.Neighbour(0x0d000002, 4.0))))
        val tower = KnownNode("meshcore", "5c00112233445566", "Tower RPT", "repeater", null, null, 0, "contacts")
        val ana = "a1b2c3d4e5f60718"
        val paths = listOf(ContactPaths.Path(ana, listOf("5c"), 6_000))
        val g = Topology.build(emptyList(), emptyList(), listOf(tower), 0, neighbourReports = reports, contactPaths = paths)
        val n = g.links.single { "neighbour report" in it.sources }
        assertEquals("mt:!0d000002" to "mt:!0d000001", n.from to n.to); assertEquals(Kind.REPORTED, n.kind); assertEquals(4.0, n.bestSnr)
        val chain = g.links.filter { "contact path" in it.sources }.map { it.from to it.to }.toSet()
        assertEquals(setOf("radio:meshcore" to "mc:5c0011223344", "mc:5c0011223344" to "mc:a1b2c3d4e5f6"), chain)
        assertTrue(g.links.all { it.kind == Kind.REPORTED })
    }

    @Test fun anUnnamedHopBreaksTheChainInsteadOfBridgingIt() {
        val twins = listOf(KnownNode("meshcore", "7a00000000000001", "A", "repeater", null, null, 0, "contacts"),
            KnownNode("meshcore", "7a00000000000002", "B", "repeater", null, null, 0, "contacts"))
        val g = Topology.build(emptyList(), emptyList(), twins, 0, contactPaths = listOf(ContactPaths.Path("a1b2c3d4e5f60718", listOf("7a"), 1)))
        // "7a" fits two repeaters, so the hop keeps the short id that is never drawn: no link joins your radio to the contact.
        assertTrue(g.links.none { it.from == "radio:meshcore" && it.to == "mc:a1b2c3d4e5f6" })
        assertTrue(g.links.any { it.to == "mc:7a" })
    }
}
