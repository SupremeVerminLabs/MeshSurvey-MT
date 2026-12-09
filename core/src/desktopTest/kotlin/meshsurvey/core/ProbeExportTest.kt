package meshsurvey.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import meshsurvey.core.export.Csv
import meshsurvey.core.export.GeoJson
import meshsurvey.core.probe.ProbeHeard
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Active-probe results leave the app in the CSV and GeoJSON exports (they are not part of uploads). */
class ProbeExportTest {
    private fun probe(id: String, kind: ProbeKind, lat: Double?, lon: Double?, outcome: ProbeOutcome, heard: List<ProbeHeard>, detail: String? = null) =
        ProbeResult(id, "s1", 0x1234L, kind, 1_700_000_000_000, lat, lon, 4.0, null, outcome, detail, heard, "tag")

    private val heardTwo = listOf(ProbeHeard("mc:ab", snr = 6.5, rssi = -95, hops = 1), ProbeHeard("mc:cd", snr = -2.0, rssi = -110, hops = 2))
    private val ping = probe("p1", ProbeKind.MC_PING, 38.9, -120.8, ProbeOutcome.HEARD, heardTwo)
    private val noAnswer = probe("p2", ProbeKind.MT_CHANNEL, 38.91, -120.81, ProbeOutcome.NONE, emptyList(), "no neighbour repeated it")
    private val noFix = probe("p3", ProbeKind.MC_DISCOVER, null, null, ProbeOutcome.FAILED, emptyList(), "no position")

    @Test fun csvHasHeaderAndOneRowPerProbe() {
        val lines = Csv.probes(listOf(ping, noAnswer, noFix)).trim().lines()
        assertEquals(4, lines.size)
        assertTrue(lines[0].startsWith("sent_ms,probe_id,session_id,radio_node,kind,"))
        assertTrue(lines[1].contains("MC_PING") && lines[1].contains("HEARD") && lines[1].contains("38.9") && lines[1].contains("-120.8"))
        // heard list is one cell: ids with SNR, quoted because it holds separators
        assertTrue(lines[1].contains("mc:ab"))
        assertTrue(lines[1].contains("mc:cd"))
        // heard count and best SNR are their own columns
        val header = lines[0].split(",")
        val cells = lines[1].split(",")
        assertEquals("2", cells[header.indexOf("heard_count")])
        assertEquals("6.5", cells[header.indexOf("best_snr")])
        assertTrue(lines[3].contains("FAILED") && lines[3].contains("no position"))
    }

    @Test fun geoJsonCarriesProbesWithPositionOnly() {
        val geo = Json.parseToJsonElement(GeoJson.export(emptyList(), emptyList(), emptyList(), listOf(ping, noAnswer, noFix))).jsonObject
        val feats = geo["features"]!!.jsonArray.map { it.jsonObject }
        val probes = feats.filter { it["properties"]!!.jsonObject["kind"]!!.jsonPrimitive.content == "probe" }
        assertEquals(2, probes.size) // the probe with no position is left out of the map file
        val p = probes.first { it["properties"]!!.jsonObject["probe_id"]!!.jsonPrimitive.content == "p1" }
        val props = p["properties"]!!.jsonObject
        assertEquals("MC_PING", props["probe_kind"]!!.jsonPrimitive.content)
        assertEquals("HEARD", props["outcome"]!!.jsonPrimitive.content)
        assertEquals("2", props["heard_count"]!!.jsonPrimitive.content)
        assertEquals(-120.8, p["geometry"]!!.jsonObject["coordinates"]!!.jsonArray[0].jsonPrimitive.content.toDouble())
    }

    @Test fun geoJsonWithoutProbesIsUnchanged() {
        val geo = Json.parseToJsonElement(GeoJson.export(emptyList(), emptyList(), emptyList())).jsonObject
        assertEquals(0, geo["features"]!!.jsonArray.size)
    }

    @Test fun strongestRepeatersAcrossProbesBestSnrEachTopThree() {
        val a = probe("a", ProbeKind.MC_PING, 1.0, 1.0, ProbeOutcome.HEARD,
            listOf(ProbeHeard("mc:ab", snr = 2.0), ProbeHeard("mc:cd", snr = -4.0), ProbeHeard("mc:ef", snr = null)))
        val b = probe("b", ProbeKind.MC_DISCOVER, 1.0, 1.0, ProbeOutcome.HEARD,
            listOf(ProbeHeard("mc:ab", snr = 7.5), ProbeHeard("mc:12", snr = 1.0), ProbeHeard("mt:neighbour", repeated = true)))
        val top = meshsurvey.core.probe.ProbeMatch.strongest(listOf(a, b, noAnswer))
        assertEquals(listOf("mc:ab", "mc:12", "mc:cd"), top.map { it.id })    // best SNR per repeater, strongest first, 3 at most
        assertEquals(7.5, top[0].snr)
        assertEquals(listOf("mc:ab", "mc:cd", "mc:ef"), meshsurvey.core.probe.ProbeMatch.strongest(listOf(a), 5).map { it.id }) // no SNR last
    }
}
