package meshsurvey.ui

import meshsurvey.core.model.KnownNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The prediction dialog's input rules: what counts as a number, and which heard node a prediction is compared with. */
class PredictInputTest {
    @Test fun numbersAcceptACommaAndRefuseEverythingElse() {
        assertEquals(1.5, parseNumber("1,5"))
        assertEquals(1.5, parseNumber(" 1.5 "))
        assertEquals(-3.0, parseNumber("-3"))
        assertEquals(0.0, parseNumber("0"))
        for (bad in listOf("", "  ", "abc", "1.2.3", "1,000.5", "NaN", "Infinity", "-Infinity", "1e999", "--1")) assertNull(parseNumber(bad), "'$bad'")
    }

    private fun node(protocol: String, id: String) = KnownNode(protocol, id, null, null, 37.0, -122.0, 0L, "advert")

    @Test fun theComparisonKeyNamesTheTransmitterTheSameWayTheMapDoes() {
        assertEquals("mt:!1a2b3c4d", targetKey(node("meshtastic", "!1A2B3C4D")))   // Meshtastic: the whole node id, lower case
        assertEquals("mc:ab", targetKey(node("meshcore", "AB12CD34")))              // MeshCore: the first key byte only
        assertNull(targetKey(node("meshcore", "a")))                                 // too short to name a byte
        assertNull(targetKey(node("other", "!1a2b3c4d")))
    }
}
