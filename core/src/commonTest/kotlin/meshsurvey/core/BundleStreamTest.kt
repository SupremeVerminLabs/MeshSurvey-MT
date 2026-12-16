package meshsurvey.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import meshsurvey.core.export.Bundle
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.model.Source
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.Sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BundleStreamTest {
    private fun storeWith(observations: Int): SqlStore {
        val st = SqlStore(testDriver())
        st.transaction {
            for (i in 0 until observations) st.insertObservation(PredictionTest.obs(37.9 + i * 1e-5, -122.0, -100).copy(packetId = i + 1L, rxMs = 1_000L + i))
            st.insertTrack(TrackPoint(sessionId = "s", ms = 5, lat = 37.9, lon = -122.0, accuracyM = 4.0, radioReady = true, source = Source.LOCAL_RF))
        }
        return st
    }

    @Test fun aBundleIsWrittenOneRowPerLineAndEveryPageIsIncluded() {
        val st = storeWith(4_500)                                     // more than two pages of 2 000
        val lines = ArrayList<String>()
        Bundle.write(st, "devA", "t", 10) { lines += it }
        assertTrue(lines.all { it.endsWith("\n") && it.count { c -> c == '\n' } == 1 })
        val header = Json.parseToJsonElement(lines[0]).jsonObject
        assertEquals("3", header["version"]!!.jsonPrimitive.content); assertEquals("lines", header["layout"]!!.jsonPrimitive.content)
        val tables = lines.drop(1).map { Json.parseToJsonElement(it).jsonObject["t"]!!.jsonPrimitive.content }
        assertEquals(4_500, tables.count { it == "observations" }); assertEquals(1, tables.count { it == "track" })

        val other = SqlStore(testDriver())
        val r = Bundle.import(lines.asSequence().map { it.removeSuffix("\n") }, other, "devB", 11)
        assertNull(r.error); assertEquals(4_500, r.observations); assertEquals(1, r.track)
        assertEquals(4_500, other.countObservations())
        assertTrue(other.observations().all { it.originDevice == "devA" })
    }

    @Test fun theSameFileImportedTwiceIsRecognisedAndAddsNothing() {
        val text = Bundle.export(storeWith(3), "devA", "t", 10)
        val other = SqlStore(testDriver())
        assertEquals(3, Bundle.import(text, other, "devB", 11).observations)
        val again = Bundle.import(text.lineSequence(), other, "devB", 12)
        assertTrue(again.duplicateFile)
        assertEquals(3, other.countObservations())                   // the second pass was rolled back
    }

    @Test fun aVersion2BundleStillImports() {
        val v2 = """{"format":"meshsurvey.bundle","version":2,"origin_device":"old","sessions":[],"observations":[
            {"session_id":"s","receiver_node":1,"rx_ms":1000,"lat":37.9,"lon":-122.0,"rssi":-100,"snr":2.0,"packet_id":7,"from":43981,
             "to":4294967295,"type":"POSITION","status":"DECODED","source":"LOCAL_RF"}],
            "track":[{"session_id":"s","ms":5,"lat":37.9,"lon":-122.0,"radio_ready":true,"source":"LOCAL_RF"}]}"""
        val st = SqlStore(testDriver())
        val r = Bundle.import(v2.lineSequence(), st, "me", 1)          // read line by line, as from a file
        assertNull(r.error); assertEquals(1, r.observations); assertEquals(1, r.track)
        assertTrue(Bundle.import(v2, st, "me", 2).duplicateFile)       // the same file read whole has the same fingerprint
    }

    @Test fun aNewerOrForeignFileIsRefused() {
        val st = SqlStore(testDriver())
        val v4 = """{"format":"meshsurvey.bundle","version":4,"layout":"lines","origin_device":"x"}""" + "\n"
        assertTrue(Bundle.import(v4, st, "me", 1).error!!.contains("newer"))
        assertTrue(Bundle.import("""{"type":"FeatureCollection","features":[]}""", st, "me", 1).error!!.contains("GeoJSON"))
        assertTrue(Bundle.import("not json", st, "me", 1).error!!.startsWith("Not valid JSON"))
    }

    @Test fun shaInPiecesMatchesTheWholeDigest() {
        val data = ByteArray(1_000) { (it * 31 + 7).toByte() }
        for (cut in listOf(0, 1, 55, 56, 63, 64, 65, 119, 120, 128, 999, 1_000)) {
            val s = Sha256.Stream(); s.update(data.copyOfRange(0, cut)); s.update(data.copyOfRange(cut, data.size))
            assertEquals(Sha256.hex(data), s.hex())
            assertEquals(Sha256.hex(data.copyOf(cut)), Sha256.Stream().apply { update(data.copyOf(cut)) }.hex())
        }
        // a known answer: SHA-256("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc".encodeToByteArray()))
    }
}
