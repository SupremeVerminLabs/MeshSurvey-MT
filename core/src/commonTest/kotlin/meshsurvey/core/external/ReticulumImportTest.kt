package meshsurvey.core.external

import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Exports here are written by hand in MeshSurvey's own v1 format; they are not produced by a real Reticulum instance. */
class ReticulumImportTest {
    private val head = """{"format":"meshsurvey.reticulum.events","version":1,"rns_version":"1.0.0","exporter":"test",
        "interfaces":[{"name":"RNode UHF","type":"RNodeInterface","frequency_hz":867200000},{"name":"Testnet","type":"TCPClientInterface"},
        {"name":"Local","type":"AutoInterface"}]}""".replace("\n", " ")
    private val d1 = "5245a8efe1788c6a1cd36144a270e13b"; private val d2 = "e7536ee90bd4a440e130490b87a25124"
    private fun ann(dest: String, iface: String, time: String, extra: String = "") =
        """{"type":"announce","time":"$time","destination":"$dest","aspect":"lxmf.delivery","interface":"$iface","hops":1,"rssi":-73,"snr":12.0$extra}"""

    @Test fun onlyTheRNodeAnnounceMayReachAnRfLayer() {
        val store = SqlStore(testDriver())
        val t = 1_796_120_100_000L
        store.insertTrack(TrackPoint(sessionId = null, ms = t + 5_000, lat = 45.5, lon = -75.5, accuracyM = 4.0, radioReady = true, source = Source.LOCAL_RF))
        val text = listOf(head, ann(d1, "RNode UHF", "2026-12-01T10:15:00Z"), ann(d2, "Testnet", "2026-12-01T10:15:02Z")).joinToString("\n")
        val r = ReticulumImport.import(text, store)
        assertEquals(2, r.announces); assertEquals(1, r.overAir); assertEquals(1, r.notOverAir); assertEquals(1, r.placed)
        val rows = store.externalObservations(ReticulumImport.TECHNOLOGY)
        val rf = rows.single { it.identity == d1 }; val net = rows.single { it.identity == d2 }
        assertEquals(Provenance.LOCAL_RADIO, rf.provenance); assertTrue(rf.isRf)
        assertEquals(-73.0, rf.rssi); assertEquals(45.5, rf.observerLat); assertTrue(rf.positionSource!!.contains("5 s"))
        assertEquals(Provenance.NON_RADIO, net.provenance); assertTrue(!net.isRf)
        assertNull(net.rssi); assertNull(net.snr); assertNull(net.observerLat)  // a TCP link has no radio signal and no RF position
        val pts = ImportedLayer.points(rows)
        assertEquals(listOf(ImportedLayer.Kind.RETICULUM_HEARD), pts.map { it.kind })
        assertEquals(0, store.observations(ObsFilter()).size)
        assertEquals(0, ReticulumImport.import(text, store).announces)   // same file again adds nothing
    }

    @Test fun anInterfaceTheHeaderDoesNotDeclareIsNeverRadio() {
        val p = ReticulumImport.parse(listOf(head, ann(d1, "Mystery RNode", "2026-12-01T10:15:00Z")).joinToString("\n"))
        val row = ReticulumImport.observations(p, "x").single()
        assertEquals(Provenance.NON_RADIO, row.provenance)
        assertTrue(row.observer!!.contains("not declared"))
    }

    @Test fun versionsUnknownFieldsAndOddLines() {
        assertNotNull(ReticulumImport.parse("""{"format":"something else"}""").error)
        assertTrue(ReticulumImport.parse("""{"format":"meshsurvey.reticulum.events","version":2}""").error!!.contains("version 2"))
        val text = listOf(head, ann(d1, "Local", "2026-12-01T10:15:00Z", ""","future_field":{"x":1},"packet_hash":"AB12""""),
            """{"type":"path_response","destination":"$d1"}""", """{"type":"announce","destination":"nothex","time":"2026-12-01T10:15:00Z"}""",
            "garbage").joinToString("\n")
        val p = ReticulumImport.parse(text)
        assertEquals(1, p.announces.size); assertEquals(1, p.otherEvents); assertEquals(2, p.unreadable)
        assertEquals("reticulum:ab12", ReticulumImport.observations(p, "x").single().eventId)
        assertEquals("1.0.0", p.rnsVersion)
    }
}
