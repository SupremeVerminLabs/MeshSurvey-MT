package meshsurvey.core.external

import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lines follow Dire Wolf's documented log columns; they are written by hand, not captured from a real station. */
class AprsImportTest {
    private val header = "chan,utime,isotime,source,heard,level,error,dti,name,symbol,latitude,longitude,speed,course,altitude,frequency,offset,tone,system,status,telemetry,comment"
    private fun line(t: Long, src: String, heard: String, dti: String = "!", name: String = src, lat: String = "45.123400", lon: String = "-75.567800",
                     comment: String = "home") =
        "0,$t,2026-12-01T10:00:00Z,$src,$heard,30(12/9),0,$dti,$name,/-,$lat,$lon,,,,,,,Kenwood TH-D72,,,\"$comment\""

    private val t0 = 1_796_120_000L

    @Test fun ownStationPacketsBecomeLocalRadioObservations() {
        val store = SqlStore(testDriver())
        val text = listOf(header, line(t0, "VE3ABC-9", "VE3ABC-9"), line(t0 + 5, "VE3ABC-9", "VE3RPT"), line(t0 + 600, "VE3XYZ", "VE3XYZ", comment = "hi, there")).joinToString("\n")
        val r = AprsImport.import(text, store)
        assertEquals(2, r.events); assertEquals(3, r.observations)
        val rows = store.externalObservations(AprsImport.TECHNOLOGY)
        val abc = rows.filter { it.identity == "VE3ABC-9" }
        assertEquals(1, abc.map { it.eventId }.toSet().size)               // direct and digipeated copy: one packet
        assertEquals(0, abc.single { it.detail?.contains("heard through") != true }.hops)
        assertNull(abc.single { it.detail?.contains("heard through VE3RPT") == true }.hops)   // count unknown through a digipeater
        assertTrue(rows.all { it.provenance == Provenance.LOCAL_RADIO && it.isRf && it.rssi == null && it.snr == null })
        assertEquals(45.1234, abc.first().lat); assertEquals("reported in the packet", abc.first().positionSource)
        assertTrue(rows.single { it.identity == "VE3XYZ" }.detail!!.contains("hi, there"))
        assertEquals(0, store.observations(ObsFilter()).size)               // never in MeshSurvey's own receptions
    }

    @Test fun internetFedReportsNeverBecomeLocalRfHits() {
        val store = SqlStore(testDriver())
        val text = listOf(header, line(t0, "W1AW", "VE3GATE", dti = "}"),
            "VE3ABC>APRS,TCPIP*,qAC,T2TEST:!4507.40N/07534.07W-from the internet",
            "VE3DEF>APDW16,WIDE1-1,qAR,VE3IGT:=4507.40N/07534.07W-gated").joinToString("\n")
        val r = AprsImport.import(text, store)
        assertEquals(1, r.internetReports); assertEquals(2, r.internetLinesSkipped)
        val row = store.externalObservations().single()
        assertEquals(Provenance.INTERNET_REPORT, row.provenance); assertFalse(row.isRf); assertNull(row.hops)
        assertTrue(r.message.contains("internet"))
    }

    @Test fun repeatedReportsAndStalePositionsAreHandled() {
        val store = SqlStore(testDriver())
        val text = listOf(header, line(t0, "VE3FIX", "VE3FIX"), line(t0 + 10, "VE3FIX", "VE3FIX"), line(t0 + 1800, "VE3FIX", "VE3FIX"),
            line(t0 + 3600, "VE3FIX", "VE3FIX", lat = "45.200000")).joinToString("\n")
        AprsImport.import(text, store)
        val rows = store.externalObservations(AprsImport.TECHNOLOGY).sortedBy { it.sourceMs }
        assertEquals(3, rows.map { it.eventId }.toSet().size)               // the copy 10 s later is the same packet
        val stale = rows.single { it.sourceMs == (t0 + 1800) * 1000 }
        assertEquals(t0 * 1000, AprsImport.firstReportedMs(stale))          // same position, first reported 30 minutes earlier
        assertNull(AprsImport.firstReportedMs(rows.last()))                 // it moved: a fresh position
        val again = AprsImport.import(text, store)
        assertEquals(0, again.observations); assertEquals(4, again.alreadyHad)
    }

    @Test fun objectReportsPlaceTheObjectAndOddFilesAreRefused() {
        val obj = AprsImport.parse(listOf(header, line(t0, "VE3EOC", "VE3EOC", dti = ";", name = "FIELDDAY")).joinToString("\n")).packets.single()
        val row = AprsImport.observations(listOf(obj), "x").single()
        assertEquals("FIELDDAY", row.identity); assertEquals("aprs_object_position", row.measurement)
        assertTrue(row.detail!!.contains("sent by VE3EOC"))
        assertTrue(AprsImport.parse("hello,world\n1,2").noHeader)
        val noPos = AprsImport.parse(listOf(header, line(t0, "VE3MSG", "VE3MSG", dti = ":", lat = "", lon = "")).joinToString("\n")).packets.single()
        assertNull(noPos.lat)
        assertEquals("aprs_packet", AprsImport.observations(listOf(noPos), "x").single().measurement)
        assertEquals(listOf("a", "b,c", "d\"e", ""), AprsImport.splitCsv("a,\"b,c\",\"d\"\"e\","))
    }
}

class ImportedLayerTest {
    @Test fun pointsKeepTheirSourceAndRealAge() {
        val header = "chan,utime,isotime,source,heard,level,error,dti,name,symbol,latitude,longitude,comment"
        val t0 = 1_796_120_000L
        val text = listOf(header,
            "0,$t0,,VE3FIX,VE3FIX,30,0,!,VE3FIX,/-,45.1,-75.1,",
            "0,${t0 + 3600},,VE3FIX,VE3FIX,30,0,!,VE3FIX,/-,45.1,-75.1,",
            "0,${t0 + 60},,W1AW,VE3GATE,30,0,},W1AW,/-,41.7,-72.7,").joinToString("\n")
        val rows = AprsImport.observations(AprsImport.parse(text).packets, "x")
        val pts = ImportedLayer.points(rows)
        val fix = pts.single { it.name == "VE3FIX" }
        assertEquals(ImportedLayer.Kind.APRS_HEARD, fix.kind)
        assertEquals(t0 * 1000, fix.positionSinceMs)                         // first reported an hour before the newest copy
        assertTrue(fix.label((t0 + 3600) * 1000).endsWith("position 1 h old"))
        assertEquals(ImportedLayer.Kind.APRS_INTERNET, pts.single { it.name == "W1AW" }.kind)
    }
}
