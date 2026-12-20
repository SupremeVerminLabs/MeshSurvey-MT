package meshsurvey.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import meshsurvey.core.community.PrivacyZone
import meshsurvey.core.export.Bundle
import meshsurvey.core.export.Redaction
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P3 of the 07 protocol roadmap: dry-run import with duplicate and conflict preview, unknown fields, redacted export. */
class BundlePreviewTest {
    private val home = PrivacyZone(37.9000, -122.0000, 250.0)

    private fun source(): SqlStore {
        val st = SqlStore(testDriver())
        st.transaction {
            st.insertSession(SurveySession(id = "sess-1", startedMs = 1_000, endedMs = 9_000, status = SessionStatus.ENDED, receiverNode = 0x111,
                linkKind = "SERIAL", firmware = "2.7", preset = "LONG_FAST", region = "US", source = Source.LOCAL_RF, duplicatesSuppressed = true,
                notes = "roof of 12 Elm St"))
            st.insertObservation(PredictionTest.obs(37.9001, -122.0001, -100).copy(sessionId = "sess-1", packetId = 1, rxMs = 2_000, summary = "nodeinfo Alice"))  // at home
            st.insertObservation(PredictionTest.obs(37.9500, -122.0500, -105).copy(sessionId = "sess-1", packetId = 2, rxMs = 3_000, summary = "position"))     // away
            st.insertTrack(TrackPoint(sessionId = "sess-1", ms = 2_000, lat = 37.9001, lon = -122.0001, accuracyM = 4.0, radioReady = true, source = Source.LOCAL_RF))
            st.insertTrack(TrackPoint(sessionId = "sess-1", ms = 3_000, lat = 37.9500, lon = -122.0500, accuracyM = 4.0, radioReady = true, source = Source.LOCAL_RF))
        }
        return st
    }

    @Test fun aDryRunStoresNothingAndSaysWhatAnImportWouldAdd() {
        val text = Bundle.export(source(), "devA", "t", 10)
        val other = SqlStore(testDriver())
        val preview = Bundle.import(text, other, "devB", 11, dryRun = true)
        assertTrue(preview.preview); assertNull(preview.error)
        assertEquals(2, preview.observations); assertEquals(2, preview.track)
        assertEquals(0, other.countObservations()); assertEquals(0, other.track().size); assertTrue(other.sessions().isEmpty())
        assertTrue(preview.previewText.startsWith("Would add 2 receptions, 2 track points"))
        // the real import afterwards is not mistaken for a repeat of the preview
        val real = Bundle.import(text, other, "devB", 12)
        assertFalse(real.duplicateFile); assertEquals(2, real.observations)
        // and the same bundle twice adds nothing; the preview says so
        val again = Bundle.import(text, other, "devB", 13, dryRun = true)
        assertTrue(again.duplicateFile); assertTrue(again.previewText.contains("imported before"))
        assertTrue(Bundle.import(text, other, "devB", 14).duplicateFile)
        assertEquals(2, other.countObservations())
    }

    @Test fun rowsAlreadyHereAndConflictsArePreviewed() {
        val text = Bundle.export(source(), "devA", "t", 10)
        val other = SqlStore(testDriver())
        Bundle.import(text, other, "devB", 11)
        // a re-export with one more line is a different file, but its rows are mostly already here
        val second = text + """{"t":"observations","session_id":"sess-1","receiver_node":273,"rx_ms":4000,"lat":37.96,"lon":-122.06,"rssi":-99,"snr":1.0,""" +
            """"packet_id":3,"from":43981,"to":4294967295,"type":"POSITION","status":"DECODED","source":"LOCAL_RF"}""" + "\n" +
            """{"t":"sessions","id":"sess-1","started_ms":5555,"receiver_node":273,"status":"ENDED","source":"LOCAL_RF"}""" + "\n"
        val p = Bundle.import(second, other, "devB", 12, dryRun = true)
        assertEquals(1, p.observations); assertEquals(4, p.alreadyHere)    // 2 receptions + 2 track points already here
        assertEquals(1, p.conflicts.size); assertTrue(p.conflicts.single().contains("sess-1"))
        assertTrue(p.previewText.contains("the copy already here is kept"))
        assertEquals(2, other.countObservations())                          // still a preview
        assertEquals(1_000L, other.sessions().single().startedMs)
    }

    @Test fun unknownFieldsAndTablesDoNotBreakHistory() {
        val text = Bundle.export(source(), "devA", "t", 10).lineSequence().filter { it.isNotBlank() }.map { l ->
            val o = Json.parseToJsonElement(l).jsonObject
            JsonObject(o + mapOf("future_field" to JsonPrimitive("x"), "nested" to JsonObject(mapOf("a" to JsonPrimitive(1))))).toString()
        }.joinToString("\n") + "\n" + """{"t":"future_table","x":1}"""
        val other = SqlStore(testDriver())
        val r = Bundle.import(text, other, "devB", 11)
        assertNull(r.error); assertEquals(2, r.observations); assertEquals(2, r.track); assertEquals(1, r.skippedRows)
        assertEquals(0, r.alreadyHere)
    }

    @Test fun aRedactedBundleHasNoNotesSummariesOrPositionsInsidePrivacyZones() {
        val st = source()
        val text = Bundle.export(st, "devA", "t", 10, Redaction(listOf(home)))
        val rows = text.lineSequence().filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }.toList()
        assertEquals("true", rows[0]["redacted"]!!.jsonPrimitive.content)
        assertFalse(text.contains("12 Elm St")); assertFalse(text.contains("Alice"))
        assertFalse(text.contains("37.9001"))                               // the home position is nowhere in the file
        val obs = rows.filter { it["t"]?.jsonPrimitive?.content == "observations" }
        assertEquals(2, obs.size)                                           // the reception is kept, without its position
        assertTrue(obs.any { it["lat"] is JsonNull && it["accuracy_m"] is JsonNull })
        assertTrue(obs.any { it["lat"]?.jsonPrimitive?.content == "37.95" })
        assertEquals(1, rows.count { it["t"]?.jsonPrimitive?.content == "track" })
        assertEquals(0, rows.count { it["t"]?.jsonPrimitive?.content == "equipment_profiles" })
        // and it still imports
        val other = SqlStore(testDriver())
        val r = Bundle.import(text, other, "devB", 11)
        assertNull(r.error); assertEquals(2, r.observations); assertEquals(1, r.track)
    }
}
