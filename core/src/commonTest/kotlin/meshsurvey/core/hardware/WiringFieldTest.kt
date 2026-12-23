package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring guide and Mini V2 layout, on small made-up packs shaped like Astra's pack 13 (no pack files are in the repo). */
class WiringFieldTest {
    private val profiles = """
    {"hosts": {"v3": {"name": "Heltec WiFi LoRa 32 V3.2", "orientation": "Display facing you · USB at bottom",
       "left": ["7","6","5","4","3","2","1","38","39","40","41","42","45","46","37","3V3","3V3","GND"],
       "right": ["19","20","21","26","48","47","33","34","35","36","0","RST","TX","RX","Ve","Ve","5V","GND"],
       "ports": {"V": ["J3.2","3V3","left",16], "G": ["J3.1","GND","left",17], "D": ["J3.8","GPIO41","left",10], "C": ["J3.7","GPIO42","left",11]},
       "sources": ["https://example.com/v3.pdf"], "note": "Use J3, the left row."}},
     "connections": [
      {"host": "v3", "module": "bme", "wires": [
        {"signal": "3V3", "hostPad": "J3.2", "hostLabel": "3V3", "sensorHeader": "JP2", "sensorPin": 1, "sensorLabel": "VIN", "sourceNet": "5.0V"},
        {"signal": "GND", "hostPad": "J3.1", "hostLabel": "GND", "sensorHeader": "JP2", "sensorPin": 3, "sensorLabel": "GND", "sourceNet": "GND"},
        {"signal": "SCL", "hostPad": "J3.7", "hostLabel": "GPIO42", "sensorHeader": "JP2", "sensorPin": 4, "sensorLabel": "SCK", "sourceNet": "SCK"},
        {"signal": "SDA", "hostPad": "J3.8", "hostLabel": "GPIO41", "sensorHeader": "JP2", "sensorPin": 6, "sensorLabel": "SDI", "sourceNet": "SDI"}]},
      {"host": "v3", "module": "sht", "wires": [
        {"signal": "SDA", "hostPad": "J3.8", "hostLabel": "GPIO41", "sensorHeader": "JP1", "sensorPin": 4, "sensorLabel": "SDA", "sourceNet": "SDA"}]}],
     "roles": {"V": ["3V3", "#ff8275"], "G": ["GND", "#cedbeb"], "D": ["SDA", "#37e6cd"], "C": ["SCL", "#ffd565"]},
     "reference": "https://example.com/telemetry", "scope": "Single breakout, I2C logic and power only."}
    """

    private fun pin(n: Int, x: Double, label: String, role: String?) =
        """{"pin": $n, "header": "JP${if (label == "SDA" && role == "D" && n == 4) 1 else 2}", "x": $x, "y": 15.0, "net": "$label", "label": "$label", "role": ${role?.let { "\"$it\"" } ?: "null"}}"""

    private val catalog = """
    [{"id": "bme", "name": "BME280 · #2652", "productUrl": "https://example.com/2652", "telemetry": {"label": "BME280", "sizeMm": [25.4, 17.8],
      "header": [${pin(1, 5.0, "VIN", "V")}, ${pin(2, 7.5, "3Vo", null)}, ${pin(3, 10.0, "GND", "G")}, ${pin(4, 12.5, "SCK", "C")}, ${pin(6, 17.5, "SDI", "D")}],
      "assumedAddress": "0x77", "metrics": "Temperature", "license": "Example credit"}},
     {"id": "sht", "name": "SHT31 · #2857", "telemetry": {"label": "SHT31", "sizeMm": [20.0, 12.0],
      "header": [${pin(4, 5.0, "SDA", "D")}], "assumedAddress": "0x44", "metrics": "Humidity"}},
     {"id": "bmp", "name": "BMP280 · #2651", "telemetry": {"label": "BMP280", "sizeMm": [20.0, 12.0], "header": [], "assumedAddress": "0x77", "metrics": "Pressure"}},
     {"id": "rak", "name": "Not a breakout"}]
    """

    private fun guide() = assertNotNull(WiringGuide.load(profiles, catalog))

    @Test fun loadsHostsModulesAndWires() {
        val g = guide()
        assertEquals(setOf("v3"), g.hosts.keys)
        assertEquals(setOf("bme", "sht", "bmp"), g.modules.keys)
        assertEquals(listOf("bme", "sht"), g.modulesFor("v3").map { it.id })
        val c = assertNotNull(g.connection("v3", "bme"))
        assertEquals(listOf("V", "G", "C", "D"), c.wires.map { it.role })
        assertEquals("J3.8", c.wires.last().hostPad)
        assertNull(WiringGuide.load("not json", catalog))
    }

    @Test fun drawingKeepsPadIdApartFromLabelAndFollowsARoute() {
        val g = guide()
        val all = assertNotNull(WiringGuide.draw(g, "v3", "bme", null))
        val labels = all.shapes.filterIsInstance<WiringGuide.Shape.Label>().map { it.text }
        assertTrue("41 · J3.8" in labels, "the wired pad shows its pad id beside the pinout label")
        assertTrue(labels.any { it.contains("USB at bottom") }, "orientation is in the view")
        assertTrue(labels.any { it.contains("V3.2") })
        assertEquals(4, all.shapes.count { it is WiringGuide.Shape.Lead && !it.dim })

        val sda = assertNotNull(WiringGuide.draw(g, "v3", "bme", "D"))
        val leads = sda.shapes.filterIsInstance<WiringGuide.Shape.Lead>()
        assertEquals(listOf("D"), leads.filter { !it.dim }.map { it.role })
        assertEquals(3, leads.count { it.dim })

        // Tapping the SDA pad on the host or its lead picks SDA; empty space picks nothing.
        val hostSda = sda.shapes.filterIsInstance<WiringGuide.Shape.Pad>().first { it.key == "host:J3.8" }
        assertEquals("D", all.roleAt(hostSda.x, hostSda.y))
        assertNull(all.roleAt(-50.0, -50.0))
    }

    @Test fun cautionsCoverRevisionFiveVoltNetsAndThreeVo() {
        val c = WiringGuide.cautions(guide(), "v3", "bme")
        assertTrue(c.any { it.contains("V3.7") })
        assertTrue(c.any { it.contains("\"5.0V\"") && it.contains("not a reason to apply 5 V") })
        assertTrue(c.any { it.contains("3Vo") && it.contains("never tie it to VIN") })
        assertTrue(c.any { it.contains("0x77") && it.contains("assumption") })
        assertTrue(c.any { it.contains("#2652") })
    }

    @Test fun addressComparisonIsAnAssumption() {
        val g = guide()
        val clash = WiringGuide.addressCheck(g.modules.getValue("bme"), g.modules.getValue("bmp"))
        assertTrue(clash.startsWith("Possible clash") && clash.contains("bus scan"))
        val fine = WiringGuide.addressCheck(g.modules.getValue("bme"), g.modules.getValue("sht"))
        assertTrue(fine.contains("no address clash is expected") && fine.contains("bus scan"))
    }

    @Test fun exportCarriesRevisionOrientationWiresAndNoSecondSensor() {
        val g = guide()
        val svg = assertNotNull(WiringGuide.exportSvg(g, "v3", "bme", "D"))
        assertTrue(svg.startsWith("<svg") && svg.endsWith("</svg>"))
        assertTrue(svg.contains("Heltec WiFi LoRa 32 V3.2") && svg.contains("USB at bottom"))
        assertTrue(svg.contains("SDA: Heltec WiFi LoRa 32 V3.2 pad J3.8 (GPIO41) to JP2 pin 6 SDI"))
        assertTrue(svg.contains("Example credit"))
        assertTrue(!svg.contains("SHT31") && !svg.contains("0x44"), "the comparison sensor stays out of the export")
        assertEquals("wifi-lora-32-v3-2-bme280-wiring.svg", WiringGuide.fileName(g, "v3", "bme"))
    }

    private val variants = """
    {"variants": [{"name": "22 dBm · standard", "parts": ["RAK19003", "RAK4631"]},
                  {"name": "22 dBm · GNSS", "parts": ["RAK19003", "RAK4631", "RAK12501"], "gps": true},
                  {"name": "30 dBm · high power", "parts": ["RAK19007", "RAK3401", "RAK13302"], "high": true}],
     "links": {"RAK4631": "https://store.example.com/rak4631", "RAK19003": "http://insecure.example.com"},
     "source": "https://store.example.com/mini-v2", "verifiedByManufacturer": false, "shellMm": [150, 100, 50], "capacityMah": 3200}
    """

    @Test fun fieldVariantsLoadWithDirectHttpsLinksOnly() {
        val f = assertNotNull(FieldBuilds.load(variants))
        assertEquals(3, f.variants.size)
        assertTrue(f.variants[1].gps && f.variants[2].high)
        assertEquals(setOf("RAK4631"), f.links.keys)
        assertNull(FieldBuilds.load("""{"variants": []}"""))
    }

    @Test fun cellCheckMatchesThePackNotes() {
        val f = assertNotNull(FieldBuilds.load(variants))
        val gps = f.variants[1]
        fun issues(offset: Double): List<String> {
            val pieces = FieldBuilds.layout(gps, offset, FieldBuilds.Mount.NONE)
            return FieldBuilds.check(pieces, FieldBuilds.boundsFor(pieces, emptyMap()))
        }
        assertEquals(emptyList(), issues(23.0), "+23 mm is clear")
        assertTrue(issues(-15.0).any { it.contains("cell's box overlaps RAK19003") }, "-15 mm overlaps the base")
        assertTrue(issues(42.0).any { it.contains("the cell reaches outside the estimated cavity") })
        val high = FieldBuilds.layout(f.variants[2], 23.0, FieldBuilds.Mount.POLE)
        assertTrue(high.any { it.key == "CoreProxy" } && high.any { it.key == "Pole" })
        assertTrue(FieldBuilds.notes(f, f.variants[2]).any { it.contains("RAK13302 needs a RAK3401") })
    }

    @Test fun separationLiftsPiecesAndTheLidCanComeOff() {
        val f = assertNotNull(FieldBuilds.load(variants))
        val pieces = FieldBuilds.layout(f.variants[0], 23.0, FieldBuilds.Mount.NONE)
        val closed = FieldBuilds.scene(pieces, emptyMap(), 0.0, lidOff = false)
        val open = FieldBuilds.scene(pieces, emptyMap(), 100.0, lidOff = true)
        assertEquals(closed.triangleCount - 24, open.triangleCount, "lid and panel (two boxes) are hidden")
        val overall = assertNotNull(FieldBuilds.overallMm(pieces, FieldBuilds.boundsFor(pieces, emptyMap())))
        assertEquals(173.0, overall[0], "case plus the antenna blade"); assertEquals(100.0, overall[2])
    }

    @Test fun energyFollowsTheBenchFormulas() {
        val e = FieldBuilds.Energy()
        assertTrue(abs(e.averageMa - 17.14) < 1e-9)
        assertTrue(abs(e.loadWhPerDay - 3.7 * 17.14 * 24 / 1000) < 1e-9)
        assertTrue(abs(e.harvestWhPerDay - 2.6) < 1e-9)
        assertTrue(abs(e.storedWh - 9.472) < 1e-9)
        assertTrue(abs(assertNotNull(e.breakEvenPanelW) - e.loadWhPerDay / 2.6) < 1e-9)
        assertNull(FieldBuilds.Energy(sunHours = 0.0).breakEvenPanelW)
    }

    @Test fun deploymentRecordIsValidJsonAndLabelsTheReading() {
        val f = assertNotNull(FieldBuilds.load(variants))
        val v = f.variants[0]
        val text = FieldBuilds.record(f, v, FieldBuilds.Mount.WALL, 23.0, listOf(161.0, 212.0, 100.0), emptyList(), listOf("RAK4631"),
            FieldBuilds.Energy(), FieldBuilds.Reading("!abcd1234", 1_700_000_000_000, mapOf("batteryPct" to "87")), "2026-12-23T00:00:00Z")
        val o = Json.parseToJsonElement(text) as JsonObject
        assertEquals("true", o["estimate"]!!.jsonPrimitive.content)
        assertEquals("Wall bracket", o["assembly"]!!.jsonObject["mount"]!!.jsonPrimitive.content)
        assertEquals("reported", o["latest"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals("https://store.example.com/rak4631", o["links"]!!.jsonObject["RAK4631"]!!.jsonPrimitive.content)
        val none = FieldBuilds.record(f, v, FieldBuilds.Mount.NONE, 0.0, null, emptyList(), emptyList(), FieldBuilds.Energy(), null, "x")
        assertTrue(Json.parseToJsonElement(none).jsonObject["latest"].toString() == "null")
    }
}
