package meshsurvey.core.sources

import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.external.Provenance
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.proto.ProtoWriter
import meshsurvey.core.radio.Capabilities
import meshsurvey.core.radio.LinkState
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.ManualClock
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Inputs are built from the published formats by hand (APRS 1.01, Semtech PROTOCOL.TXT, RNode KISS, CoT); none is a capture. */
class SourcesTest {
    private val clock = ManualClock()

    private class Collect : SourceSink {
        val rows = ArrayList<ExternalObservation>(); val fixes = ArrayList<SourceFix>(); val spectrum = ArrayList<SpectrumSample>(); var note: String? = null
        override fun observation(o: ExternalObservation) { rows += o }
        override fun fix(f: SourceFix) { fixes += f }
        override fun spectrum(s: SpectrumSample) { spectrum += s }
        override fun note(text: String) { note = text }
    }

    private fun ctx(transport: String = "tcp") = DecoderContext("t1", transport, "test observer", "live:t1", clock::wallMs)
    private fun run(a: SourceAdapter, vararg chunks: ByteArray, transport: String = "tcp"): Pair<Collect, SourceDecoder> {
        val c = Collect(); val d = a.decoder(ctx(transport), c)
        chunks.forEach { d.feed(it, it.size) }; d.finish()
        return c to d
    }
    private fun near(a: Double?, b: Double, tol: Double = 1e-4) = assertTrue(a != null && abs(a - b) < tol, "expected $b, got $a")
    private fun aprs(src: String, dest: String, info: String, path: List<Ax25Frame.Digi> = emptyList()) =
        KissDeframer.encode(0, Ax25Frame.encode(src, dest, path, info))

    // ---------------- KISS and AX.25 ----------------

    @Test fun kissUnescapesAndSurvivesSplitReads() {
        val payload = byteArrayOf(1, 0xC0.toByte(), 2, 0xDB.toByte(), 3)
        val frame = KissDeframer.encode(0, payload)
        val got = ArrayList<ByteArray>()
        val d = KissDeframer { t, p -> assertEquals(0, t); got += p }
        val junk = "garbage before".encodeToByteArray()
        val all = junk + frame + frame
        for (b in all) d.feed(byteArrayOf(b), 1)            // one byte at a time
        assertEquals(2, got.size)
        assertTrue(got.all { it.contentEquals(payload) })
    }

    @Test fun ax25AddressesAndTheStationActuallyHeard() {
        val bytes = Ax25Frame.encode("VE3ABC-9", "APRS", listOf(Ax25Frame.Digi("WIDE1-1", false)), "!4903.50N/07201.75W-")
        val f = Ax25Frame.decode(bytes)!!
        assertEquals("VE3ABC-9", f.source); assertEquals("APRS", f.destination); assertTrue(f.isUi); assertEquals(0xF0, f.pid)
        assertEquals("VE3ABC-9", f.heard)
        val via = Ax25Frame.decode(Ax25Frame.encode("VE3ABC-9", "APRS", listOf(Ax25Frame.Digi("VE3RPT", true), Ax25Frame.Digi("WIDE2-1", false)), "x"))!!
        assertEquals("VE3RPT", via.heard)
        assertEquals("VE3ABC-9>APRS,VE3RPT*,WIDE2-1", via.tnc2Header)
        assertNull(Ax25Frame.decode(byteArrayOf(1, 2, 3)))
    }

    // ---------------- APRS positions (APRS 1.01 examples) ----------------

    @Test fun aprsUncompressedCompressedObjectAndMicE() {
        val u = AprsInfo.parse("!4903.50N/07201.75W-Test 001234".encodeToByteArray(), "APRS")!!
        near(u.lat, 49.058333); near(u.lon, -72.029167); assertEquals("Test 001234", u.comment)
        val c = AprsInfo.parse("!/5L!!<*e7>7P[".encodeToByteArray(), "APRS")!!
        near(c.lat, 49.5); near(c.lon, -72.75)
        val o = AprsInfo.parse(";LEADER   *092345z4903.50N/07201.75W>".encodeToByteArray(), "APRS")!!
        assertEquals("LEADER", o.objectName); assertTrue(o.isObject); near(o.lat, 49.058333)
        // Mic-E: 33°25.64'N 112°07.74'W. Destination digits 3,3,2,5,6,4; 4th char north, 5th +100 offset, 6th west.
        val m = AprsInfo.parse("`(#flM\">/".encodeToByteArray(), "332UVT")!!
        near(m.lat, 33 + 25.64 / 60); near(m.lon, -(112 + 7.74 / 60))
        val status = AprsInfo.parse(">on the road".encodeToByteArray(), "APRS")!!
        assertNull(status.lat); assertEquals("on the road", status.comment)
    }

    @Test fun aprsKissRowsFollowTheImportersRules() {
        val (c, d) = run(AprsKissAdapter,
            aprs("VE3ABC-9", "APRS", "!4903.50N/07201.75W-home"),
            aprs("VE3ABC-9", "APRS", "!4903.50N/07201.75W-home", listOf(Ax25Frame.Digi("VE3RPT", true))),
            aprs("VE3XYZ", "APRS", "}W1AW>APRS,TCPIP,VE3XYZ*:!4100.00N/07300.00W-"),
            aprs("VE3GTW", "APRS", ">via igate", listOf(Ax25Frame.Digi("TCPIP", true))))
        assertEquals(4, c.rows.size)
        val (direct, digi) = c.rows[0] to c.rows[1]
        assertEquals(Provenance.LOCAL_RADIO, direct.provenance); assertEquals(0, direct.hops); near(direct.lat, 49.058333)
        assertEquals(direct.eventId, digi.eventId)                  // the digipeated copy joins the first copy's event
        assertNull(digi.hops); assertTrue(digi.detail!!.contains("heard through VE3RPT"))
        assertEquals(Provenance.INTERNET_REPORT, c.rows[2].provenance)
        assertEquals(Provenance.INTERNET_REPORT, c.rows[3].provenance)
        assertTrue(c.rows.all { it.rssi == null && it.snr == null })
        assertEquals(setOf(SourceCapability.PACKETS, SourceCapability.IDENTITY, SourceCapability.POSITIONS, SourceCapability.HOPS), d.discovered)
    }

    @Test fun aprsSaysSoWhenTheStreamIsNotKiss() {
        val (c, d) = run(AprsKissAdapter, ByteArray(5000) { 'A'.code.toByte() })
        assertTrue(c.rows.isEmpty()); assertTrue(d.discovered.isEmpty()); assertNotNull(c.note)
    }

    // ---------------- TAK ----------------

    @Test fun takXmlAcrossSplitReadsAndTheMeshProtobuf() {
        val xml = """<?xml version="1.0"?><event version="2.0" uid="ANDROID-1234" type="a-f-G-U-C" time="2026-12-01T10:00:00Z" start="2026-12-01T10:00:00Z" stale="2026-12-01T10:06:00Z" how="m-g"><point lat="38.9" lon="-120.8" hae="600" ce="9.9" le="9999999.0"/><detail><contact callsign="RIDGE-1" endpoint="*:-1:stcp"/></detail></event>"""
        val b = xml.encodeToByteArray()
        val (c, d) = run(TakCotAdapter, b.copyOfRange(0, 100), b.copyOfRange(100, b.size), transport = "udp")
        val r = c.rows.single()
        assertEquals("RIDGE-1", r.identity); near(r.lat, 38.9); near(r.lon, -120.8); assertEquals(Provenance.NON_RADIO, r.provenance)
        assertEquals(1_796_119_200_000L, r.sourceMs)
        assertTrue(r.detail!!.contains("accuracy 9 m"))
        assertTrue(SourceCapability.POSITIONS in d.discovered)
        // TAK protocol v1: 0xBF 0x01 0xBF + TakMessage{ cotEvent(2){ type 1, uid 5, sendTime 6, lat 10, lon 11, detail 15{ contact 2{ callsign 2 } } } }
        fun dbl(num: Int, v: Double): ByteArray { val bits = v.toRawBits(); return byteArrayOf(((num shl 3) or 1).toByte()) + ByteArray(8) { (bits ushr (8 * it)).toByte() } }
        val contact = ProtoWriter().string(2, "MESH-2")
        val detail = ProtoWriter().message(2, contact)
        val cot = ProtoWriter().string(1, "a-f-G").string(5, "uid-9").varint(6, 1_796_119_200_000L).toByteArray() + dbl(10, 39.0) + dbl(11, -121.0) +
            ProtoWriter().message(15, detail).toByteArray()
        val pkt = byteArrayOf(0xBF.toByte(), 1, 0xBF.toByte()) + ProtoWriter().messageAlways(2, cot).toByteArray()
        val (c2, _) = run(TakCotAdapter, pkt, transport = "udp")
        val p = c2.rows.single()
        assertEquals("MESH-2", p.identity); near(p.lat, 39.0); near(p.lon, -121.0)
    }

    // ---------------- LoRaWAN gateway ----------------

    @OptIn(ExperimentalEncodingApi::class)
    @Test fun semtechPushDataGivesSignalAndTheGatewayPosition() {
        val phy = byteArrayOf(0x40, 0xDA.toByte(), 0x1B, 0x01, 0x26, 0x00, 0x05, 0x00, 0x01, 0x11, 0x22, 0x33, 0x44, 0x55)
        val js = """{"rxpk":[{"time":"2026-12-01T10:00:00.5Z","tmst":123,"freq":904.3,"stat":1,"modu":"LORA","datr":"SF7BW125","codr":"4/5","rssi":-97,"lsnr":7.5,"size":14,"data":"${Base64.encode(phy)}"},
            {"tmst":124,"stat":-1,"modu":"LORA","rssi":-120,"lsnr":-15,"data":"${Base64.encode(phy)}"}],"stat":{"lati":38.91,"long":-120.84,"alti":700}}"""
        val dgram = byteArrayOf(2, 0x12, 0x34, 0x00, 0xAA.toByte(), 0x55, 0, 0, 0, 0, 0, 1) + js.encodeToByteArray()
        val (c, d) = run(SemtechUdpAdapter, dgram, transport = "udp")
        val r = c.rows.single()                                    // the bad-CRC packet is not used
        assertEquals("26011bda", r.identity); assertEquals("devaddr", r.identityNamespace)
        assertEquals(-97.0, r.rssi); assertEquals(7.5, r.snr); assertEquals("gw:aa55000000000001", r.observer)
        near(r.observerLat, 38.91); near(r.observerLon, -120.84)
        assertTrue(r.detail!!.contains("frame 5")); assertEquals(Provenance.LOCAL_RADIO, r.provenance)
        assertTrue(SourceCapability.RSSI in d.discovered && SourceCapability.TELEMETRY in d.discovered)
        // PULL_DATA keepalives (identifier 2) carry nothing
        val (c2, _) = run(SemtechUdpAdapter, byteArrayOf(2, 0, 1, 0x02, 1, 2, 3, 4, 5, 6, 7, 8), transport = "udp")
        assertTrue(c2.rows.isEmpty())
    }

    // ---------------- SDR ----------------

    @Test fun rtl433SensorAndRtlPowerSweep() {
        val line = """{"time":1796119200,"model":"Acurite-Tower","id":1234,"channel":"A","battery_ok":1,"temperature_C":21.25,"humidity":45,"rssi":-12.1,"snr":15.2,"freq":433.92}"""
        val (c, d) = run(Rtl433Adapter, ("<14>1 2026-12-01T10:00:00Z host rtl_433 - - - $line\n").encodeToByteArray(), transport = "udp")
        val r = c.rows.single()
        assertEquals("Acurite-Tower:1234/chA", r.identity); assertEquals(1_796_119_200_000L, r.sourceMs)
        assertTrue(r.detail!!.contains("21.25 °C")); assertEquals(-12.1, r.rssi)
        assertTrue(SourceCapability.ENVIRONMENT in d.discovered)
        // a file line with a zone-less local time: kept, but not given a made-up exact time
        val (cf, _) = run(Rtl433Adapter, """{"time":"2026-12-01 10:00:00","model":"X"}""".encodeToByteArray(), transport = "file")
        assertNull(cf.rows.single().timeUncertaintyMs); assertNotNull(cf.note)
        val (cs, ds) = run(RtlPowerAdapter, "2026-12-01, 10:00:00, 902000000, 902300000, 100000.00, 10, -40.1, -38.2, -41.0\n".encodeToByteArray(), transport = "file")
        assertEquals(3, cs.spectrum.size); assertEquals(902_100_000L, cs.spectrum[1].hzLow); assertFalse(cs.spectrum[0].calibrated)
        assertEquals(setOf(SourceCapability.SPECTRUM), ds.discovered)
    }

    // ---------------- GPS, custom boards, RNode ----------------

    private fun nmea(body: String): String { var x = 0; body.forEach { x = x xor it.code }; return "$$body*${x.toString(16).uppercase().padStart(2, '0')}\r\n" }

    @Test fun nmeaGpsOnlyMeasuredFixes() {
        clock.wall = 1_763_942_400_000L + 36_000_000L                 // 10:00:00 UTC, the time in the sentences
        val (c, d) = run(NmeaGpsAdapter, (nmea("GPGST,100000.00,1.0,2.0,1.5,0,3.0,4.0,5.0") + nmea("GPGGA,100000.00,3854.6000,N,12050.4000,W,1,09,0.9,700.0,M,,M,,") +
            nmea("GPGGA,100001.00,3854.6000,N,12050.4000,W,6,09,0.9,700.0,M,,M,,") + "\$GPGGA,bad*00\r\n").encodeToByteArray(), transport = "serial")
        val f = c.fixes.single()
        near(f.lat, 38.91); near(f.lon, -120.84); assertEquals(5.0, f.accuracyM); assertEquals(9, f.satellites)
        assertEquals(setOf(SourceCapability.GPS_FIX), d.discovered)
    }

    /** Review S5: a stale stream is skipped and an old GST accuracy is not attached to later fixes. */
    @Test fun nmeaGpsSkipsStaleFixesAndExpiresAccuracy() {
        clock.wall = 1_763_942_400_000L + 36_000_000L                 // 10:00:00 UTC
        val c = Collect(); val d = NmeaGpsAdapter.decoder(ctx("tcp"), c)
        fun feed(s: String) = s.encodeToByteArray().let { d.feed(it, it.size) }
        feed(nmea("GPGGA,094000.00,3854.6000,N,12050.4000,W,1,09,0.9,700.0,M,,M,,"))   // 20 min old
        assertTrue(c.fixes.isEmpty()); assertTrue(c.note!!.contains("clock"))
        feed(nmea("GPGST,100000.00,1.0,2.0,1.5,0,3.0,4.0,5.0") + nmea("GPGGA,100000.00,3854.6000,N,12050.4000,W,1,09,0.9,700.0,M,,M,,"))
        assertEquals(5.0, c.fixes.last().accuracyM)
        clock.advance(6_000)
        feed(nmea("GPGGA,100006.00,3854.6000,N,12050.4000,W,1,09,0.9,700.0,M,,M,,"))
        assertEquals(2, c.fixes.size); assertNull(c.fixes.last().accuracyM, "the GST is 6 s old")
    }

    @Test fun customBoardLinesAndTheMeshtasticHeader() {
        // Meshtastic header: to ffffffff, from 0x1a2b3c4d, id 0x00000042, flags hop_limit 1, hop_start 3
        val hdr = "ffffffff" + "4d3c2b1a" + "42000000" + "61" + "08" + "00" + "00" + "deadbeef"
        val lines = """boot: listening on 906.875
{"msl":1,"rssi":-101.5,"snr":6.25,"freq":906.875,"sf":11,"bw":250,"cr":5,"hex":"$hdr","proto":"meshtastic","batt_v":4.1}
{"msl":2,"rssi":-1}
{"msl":1,"rssi":-90,"id":"board-7","lat":38.9,"lon":-120.8,"temp_c":4.5}
"""
        val (c, d) = run(LoraLineAdapter, lines.encodeToByteArray(), transport = "serial")
        assertEquals(2, c.rows.size)                              // the boot line and the unknown version are skipped
        val m = c.rows[0]
        assertEquals("!1a2b3c4d", m.identity); assertEquals(2, m.hops); assertEquals(-101.5, m.rssi); assertEquals("meshtastic_node", m.identityNamespace)
        assertEquals("board-7", c.rows[1].identity); near(c.rows[1].lat, 38.9)
        assertTrue(d.discovered.containsAll(setOf(SourceCapability.HOPS, SourceCapability.ENVIRONMENT, SourceCapability.TELEMETRY)))
    }

    @Test fun rnodeTncFramesWithSignalReports() {
        val dest = ByteArray(16) { (0x10 + it).toByte() }
        val announce = byteArrayOf(0x01, 2) + dest + byteArrayOf(0) + ByteArray(40)
        val masked = byteArrayOf(0x81.toByte(), 1) + ByteArray(30)
        val bytes = KissDeframer.encode(0x23, byteArrayOf(57)) + KissDeframer.encode(0x24, byteArrayOf(24)) + KissDeframer.encode(0x00, announce) +
            KissDeframer.encode(0x40, ByteArray(20) { 1 }) +              // CMD_RANDOM: not a packet
            KissDeframer.encode(0x00, announce) + KissDeframer.encode(0x00, masked)
        val (c, d) = run(RNodeTncAdapter, bytes, transport = "serial")
        assertEquals(2, c.rows.size)
        val r = c.rows[0]
        assertEquals("101112131415161718191a1b1c1d1e1f", r.identity); assertEquals(-100.0, r.rssi); assertEquals(6.0, r.snr); assertEquals(2, r.hops)
        assertEquals("announce", r.measurement)
        assertNull(c.rows[1].rssi)                                  // a signal report belongs to one packet only
        assertTrue(c.note!!.contains("access code"))
        assertTrue(SourceCapability.RSSI in d.discovered)
    }

    // ---------------- hub ----------------

    private class FakeTransport(override val transport: SourceTransport = SourceTransport.TCP) : ReceiveTransport {
        override val description = "fake"
        var listener: ReceiveTransport.Listener? = null
        var closed = false
        override fun start(listener: ReceiveTransport.Listener) { this.listener = listener; listener.onState(LinkState.CONNECTED) }
        override fun close() { closed = true }
        fun push(b: ByteArray) = listener!!.onBytes(b, b.size)
    }

    @Test fun hubWritesRowsOnTickAndStampsOnlyOwnRadioRows() {
        val store = SqlStore(testDriver())
        val hub = SourceHub(store, clock)
        hub.onFix(Fix(38.9, -120.8, 5.0, null, clock.wallMs(), clock.monotonicMs(), FixSource.GPS))
        val t = FakeTransport()
        val id = hub.start(AprsKissAdapter, t)
        t.push(aprs("VE3ABC-9", "APRS", "!4903.50N/07201.75W-") + aprs("VE3XYZ", "APRS", "}W1AW>APRS,TCPIP:!4100.00N/07300.00W-"))
        assertEquals(0, store.externalCount())                      // nothing written until the tick
        hub.tick()
        val rows = store.externalObservations("aprs")
        assertEquals(2, rows.size)
        assertEquals(38.9, rows.single { it.provenance == Provenance.LOCAL_RADIO }.observerLat)
        assertNull(rows.single { it.provenance == Provenance.INTERNET_REPORT }.observerLat)
        val s = hub.statuses.value.single()
        assertEquals(LinkState.CONNECTED, s.state); assertEquals(2, s.received); assertTrue(SourceCapability.POSITIONS in s.discovered)
        hub.stop(id); assertTrue(t.closed); assertTrue(hub.statuses.value.isEmpty())
    }

    @Test fun hubNeverStampsSimulatedPositionsOrRemoteGateways() {
        val store = SqlStore(testDriver())
        val hub = SourceHub(store, clock)
        hub.onFix(Fix(1.0, 2.0, 5.0, null, clock.wallMs(), clock.monotonicMs(), FixSource.SIMULATED))
        val t = FakeTransport(); hub.start(AprsKissAdapter, t)
        t.push(aprs("VE3ABC-9", "APRS", ">hi")); hub.tick()
        assertNull(store.externalObservations("aprs").single().observerLat)
        assertFalse(SemtechUdpAdapter.receiverAtStation)
    }

    @Test fun aSourceThatThrowsIsStoppedNotFatal() {
        val bad = object : SourceAdapter {
            override val id = "bad"; override val label = "bad"; override val technology = Capabilities.Technology.SDR
            override val transports = setOf(SourceTransport.TCP); override val declared = setOf(SourceCapability.PACKETS); override val setupNote = ""
            override fun decoder(ctx: DecoderContext, sink: SourceSink) = object : SourceDecoder {
                override val discovered = emptySet<SourceCapability>()
                override fun feed(data: ByteArray, len: Int) { throw IllegalStateException("boom") }
            }
        }
        val hub = SourceHub(SqlStore(testDriver()), clock)
        val t = FakeTransport(); hub.start(bad, t); t.push(byteArrayOf(1))
        val s = hub.statuses.value.single()
        assertEquals(LinkState.FAILED, s.state); assertTrue(s.detail.contains("boom")); assertTrue(t.closed)
    }

    @Test fun replayStoresFileRowsWithoutAPosition() {
        val store = SqlStore(testDriver())
        val hub = SourceHub(store, clock)
        hub.onFix(Fix(38.9, -120.8, 5.0, null, clock.wallMs(), clock.monotonicMs(), FixSource.GPS))
        val file = """{"time":1796119200,"model":"Acurite-Tower","id":1}
{"time":1796119260,"model":"Acurite-Tower","id":1}""".encodeToByteArray()
        val r = hub.replay(Rtl433Adapter, file, "sensors.json")
        assertEquals(2, r.added); assertEquals(0, hub.replay(Rtl433Adapter, file, "sensors.json").added)   // the same file twice adds nothing
        assertTrue(store.externalObservations("sdr").all { it.observerLat == null && it.transport == "file" })
    }

    // ---------------- registry ----------------

    @Test fun registryIsListenOnlyAndConsistent() {
        assertEquals(SourceRegistry.ADAPTERS.size, SourceRegistry.ADAPTERS.map { it.id }.toSet().size)
        for (a in SourceRegistry.ADAPTERS) {
            assertFalse(SourceCapability.TEST_SEND in a.declared, a.id)
            assertTrue(a.transports.isNotEmpty() && a.setupNote.isNotBlank() && a.declared.isNotEmpty(), a.id)
            if (SourceTransport.TCP in a.transports || SourceTransport.UDP in a.transports) assertNotNull(a.defaultPort, a.id)
        }
        assertTrue(SourceRegistry.MESH.all { SourceCapability.TEST_SEND in it.declared })
        assertEquals(Capabilities.Technology.entries.toSet() - setOf(Capabilities.Technology.MESHTASTIC, Capabilities.Technology.MESHCORE),
            SourceRegistry.ADAPTERS.map { it.technology }.toSet())
    }
}
