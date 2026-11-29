package meshsurvey.core

import meshsurvey.core.abtest.PingPosition
import meshsurvey.core.abtest.TestPayload
import meshsurvey.core.community.Community
import meshsurvey.core.community.Contributions
import meshsurvey.core.community.PrivacyZone
import meshsurvey.core.map.Grid
import meshsurvey.core.model.Fix
import meshsurvey.core.model.Source
import meshsurvey.core.model.TestRx
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.Geo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PingPositionTest {
    private val sid = "0123456789abcdef"
    private fun fix(lat: Double, lon: Double, acc: Double? = 8.0) = Fix(lat, lon, acc, null, 0, 0, meshsurvey.core.model.FixSource.values().first())

    @Test fun v3RoundTripsPositionAndCode() {
        val p = TestPayload(sid, 513, 1_764_000_000, 123456, 45.1234567, -75.7654321)
        val b = p.encode()
        assertEquals(TestPayload.SIZE_V3, b.size)
        val d = TestPayload.decode(b)!!
        assertEquals(123456, d.refCode); assertEquals(513, d.seq)
        assertEquals(45.1234567, d.senderLat!!, 1e-7); assertEquals(-75.7654321, d.senderLon!!, 1e-7)
        val noCode = TestPayload.decode(TestPayload(sid, 1, 5, null, -33.9, 151.2).encode())!!
        assertNull(noCode.refCode); assertEquals(-33.9, noCode.senderLat!!, 1e-7)
    }

    @Test fun olderVersionsStillDecodeAndFutureBytesAreIgnored() {
        assertEquals(TestPayload.SIZE, TestPayload(sid, 1, 5).encode().size)
        assertEquals(TestPayload.SIZE_V2, TestPayload(sid, 1, 5, 222222).encode().size)
        assertEquals(222222, TestPayload.decode(TestPayload(sid, 1, 5, 222222).encode())!!.refCode)
        val longer = TestPayload(sid, 1, 5, 222222, 10.0, 20.0).encode() + byteArrayOf(9, 9, 9, 9)   // a later version's extra bytes
        assertEquals(10.0, TestPayload.decode(longer)!!.senderLat!!, 1e-7)
        assertNull(TestPayload.decode(ByteArray(70)))                                                // too large: not ours
        val v1Long = TestPayload(sid, 1, 5).encode() + byteArrayOf(0)                                  // v1 must be exactly 18 bytes
        assertNull(TestPayload.decode(v1Long))
    }

    @Test fun positionIsTheSquareCentreNeverThePoint() {
        val f = fix(45.40012, -75.70031)
        val (la, lo) = PingPosition.coarse(f, emptyList())!!
        val g = Grid(Community.CELL_M); val b = g.bounds(g.key(f.lat, f.lon))
        assertEquals(b.centerLat, la, 1e-12); assertEquals(b.centerLon, lo, 1e-12)
        assertTrue(Geo.distanceM(la, lo, f.lat, f.lon) < Community.CELL_M)
    }

    @Test fun nothingInsideZonesWithPoorFixOrUnknownZones() {
        val f = fix(45.4, -75.7)
        assertNull(PingPosition.coarse(f, listOf(PrivacyZone(45.4005, -75.7, 250.0))))   // inside a zone
        assertNull(PingPosition.coarse(f.copy(accuracyM = 300.0), emptyList()))          // poor fix
        assertNull(PingPosition.coarse(f.copy(accuracyM = null), emptyList()))           // accuracy unknown
        assertNull(PingPosition.coarse(f, null))                                          // zones unknown
        assertNull(PingPosition.coarse(null, emptyList()))
        assertNotNull(PingPosition.coarse(f, listOf(PrivacyZone(46.0, -75.7, 250.0))))   // far from the zone
    }

    @Test fun zonesAreReadWithoutChangingSettings() {
        val store = SqlStore(testDriver())
        assertEquals(emptyList<PrivacyZone>(), Contributions.zonesIn(store))                          // nothing configured
        store.setMeta(Contributions.KEY_SETTINGS_V1, "{}")
        assertNull(Contributions.zonesIn(store))                                          // old settings not migrated: unknown
        store.setMeta(Contributions.KEY_SETTINGS, """{"zones":[{"lat":45.0,"lon":-75.0,"radius_m":300}]}""")
        assertEquals(300.0, Contributions.zonesIn(store)!!.single().radiusM)
        store.setMeta(Contributions.KEY_SETTINGS, "not json")
        assertNull(Contributions.zonesIn(store))
    }

    @Test fun senderPositionIsStored() {
        val store = SqlStore(testDriver())
        store.insertTestRx(TestRx(testSessionId = sid, seq = 1, fromNode = 1, toNode = 2, packetId = 9, rxMs = 1000, senderTimeS = 1,
            rssi = -90, snr = 3.0, hopStart = 3, hopLimit = 3, relayByte = null, lat = null, lon = null, accuracyM = null,
            source = Source.LOCAL_RF, senderLat = 45.1, senderLon = -75.2))
        val r = store.testRx(null).single()
        assertEquals(45.1, r.senderLat); assertEquals(-75.2, r.senderLon)
    }
}
