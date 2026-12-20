package meshsurvey.core.external

import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Events here follow ChirpStack v4's UplinkEvent layout in protobuf JSON names; they are written by hand, not captured. */
class ChirpStackImportTest {
    private fun gw(id: String, rssi: Int, snr: Double, lat: Double? = null, lon: Double? = null) =
        """{"gatewayId":"$id","uplinkId":1234,"rssi":$rssi,"snr":$snr,"channel":2,"crcStatus":"CRC_OK","nsTime":"2026-12-01T10:15:00.120Z"""" +
            (if (lat != null) ""","location":{"latitude":$lat,"longitude":$lon,"altitude":300}""" else "") + "}"

    private fun uplink(dedup: String, fCnt: Int, gws: List<String>, time: String = "2026-12-01T10:15:00.100Z", extra: String = "") = """
        {"deduplicationId":"$dedup","time":"$time",
         "deviceInfo":{"tenantName":"Home","applicationName":"Sensors","deviceName":"Barn temp","devEui":"A84041000181C0DE"},
         "devAddr":"01ab23cd","adr":true,"dr":5,"fCnt":$fCnt,"fPort":2,"confirmed":false,"data":"AQID",
         "rxInfo":[${gws.joinToString(",")}],
         "txInfo":{"frequency":904300000,"modulation":{"lora":{"bandwidth":125000,"spreadingFactor":7,"codeRate":"CR_4_5"}}}$extra}
    """.trimIndent().replace("\n", " ")

    private val three = listOf(gw("0016c001ff10aaaa", -97, 7.5, 45.10, -75.20), gw("0016c001ff10bbbb", -112, -3.25), gw("0016c001ff10cccc", -120, -12.0, 45.30, -75.40))

    @Test fun oneUplinkHeardByThreeGatewaysIsOneEventAndThreeObservations() {
        val store = SqlStore(testDriver())
        val r = ChirpStackImport.import(uplink("5b6ac7e4-1b1d-4f7a-9c11-0e2a7a1f0001", 41, three), store)
        assertEquals(1, r.uplinks); assertEquals(3, r.observations); assertEquals(0, r.alreadyHad)
        val rows = store.externalObservations(ChirpStackImport.TECHNOLOGY)
        assertEquals(3, rows.size)
        assertEquals(1, rows.map { it.eventId }.toSet().size)
        assertTrue(rows.all { it.hops == 0 })                               // zero mesh hops
        assertTrue(rows.all { it.provenance == Provenance.NETWORK_SERVER && it.identity == "a84041000181c0de" })
        val a = rows.single { it.observer == "gw:0016c001ff10aaaa" }
        assertEquals(-97.0, a.rssi); assertEquals(7.5, a.snr); assertEquals(45.10, a.observerLat)
        val b = rows.single { it.observer == "gw:0016c001ff10bbbb" }
        assertEquals(-112.0, b.rssi); assertEquals(-3.25, b.snr)           // each gateway keeps its own values
        assertNull(b.observerLat); assertNull(b.positionSource)             // no gateway location: stays empty
        assertTrue(rows.all { it.lat == null && it.lon == null })         // the device's own position is not known
        assertEquals(1_796_120_100_100L, a.sourceMs)                        // 2026-12-01T10:15:00.100Z
        assertTrue(a.detail!!.contains("fCnt 41"))
        // nothing enters MeshSurvey's own reception table
        assertEquals(0, store.observations(ObsFilter()).size)
    }

    @Test fun importingTheSameFileTwiceAddsNothing() {
        val store = SqlStore(testDriver())
        val text = uplink("dedup-1", 1, three)
        ChirpStackImport.import(text, store)
        val again = ChirpStackImport.import(text, store)
        assertEquals(0, again.uplinks); assertEquals(0, again.observations); assertEquals(3, again.alreadyHad)
        assertEquals(3, store.externalCount())
    }

    @Test fun arraysLinesWrappedPayloadsAndOtherEventsAreHandled() {
        val up1 = uplink("d1", 1, three.take(1)); val up2 = uplink("d2", 2, three.take(2))
        val join = """{"deduplicationId":"j1","time":"2026-12-01T10:00:00Z","deviceInfo":{"devEui":"a84041000181c0de"},"devAddr":"01ab23cd"}"""
        val v3 = """{"applicationID":"1","devEUI":"qEBBAAGBwN4=","rxInfo":[{"gatewayID":"ABbAAf8QqqoS","rssi":-90,"loRaSNR":8}]}"""
        val wrapped = """{"topic":"application/1/device/a84041000181c0de/event/up","payload":${uplink("d3", 3, three.takeLast(1))}}"""
        val lines = listOf(up1, join, v3, "not json", wrapped).joinToString("\n")
        val p = ChirpStackImport.parse(lines)
        assertEquals(listOf("d1", "d3"), p.uplinks.map { it.eventId })
        assertEquals(1, p.otherEvents); assertEquals(1, p.olderFormat); assertEquals(1, p.unreadable)
        val arr = ChirpStackImport.parse("[$up1,$up2,$up1]")
        assertEquals(2, arr.uplinks.size)                                   // the repeated event is one uplink
        assertEquals(2, arr.uplinks.single { it.eventId == "d2" }.gateways.size)
    }

    @Test fun relayedUplinkCountsOneHopAndSnakeCaseNamesAreRead() {
        val relayed = ChirpStackImport.parse(uplink("r1", 9, three.take(1), extra = ""","relayRxInfo":{"devAddr":"0a0b0c0d","frequency":868100000,"dr":3,"snr":4,"rssi":-80,"worChannel":0}"""))
        assertEquals(1, ChirpStackImport.observations(relayed.uplinks.single(), "x").single().hops)
        val snake = """{"deduplication_id":"s1","time":"2026-12-01T10:15:00+01:00","device_info":{"dev_eui":"0102030405060708"},"f_cnt":5,
            "rx_info":[{"gateway_id":"aa00","rssi":-101,"snr":2.5}]}""".replace("\n", " ")
        val u = ChirpStackImport.parse(snake).uplinks.single()
        assertEquals("0102030405060708", u.devEui); assertEquals(5L, u.fCnt)
        assertEquals(1_796_116_500_000L, u.timeMs)                          // 09:15:00Z
        assertEquals(-101.0, u.gateways.single().rssi)
    }

    @Test fun isoTimesParse() {
        assertEquals(0L, IsoTime.parseMs("1970-01-01T00:00:00Z"))
        assertEquals(951_782_400_000L, IsoTime.parseMs("2000-02-29T00:00:00Z"))
        assertEquals(1_796_120_100_123L, IsoTime.parseMs("2026-12-01T10:15:00.123456789Z"))
        assertEquals(1_796_120_100_000L, IsoTime.parseMs("2026-12-01T02:15:00-08:00"))
        assertNull(IsoTime.parseMs("yesterday")); assertNull(IsoTime.parseMs("2026-13-01T00:00:00Z"))
    }
}
