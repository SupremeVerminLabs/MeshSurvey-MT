package meshsurvey.core.toolkit

import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadioSnapshotTest {
    private val before = RadioInfo(myNodeNum = 7, firmware = "2.5.6", preset = "LONG_FAST", region = "US", channelNum = 20, hopLimit = 3,
        txEnabled = true, txPowerDbm = 0, primaryChannelName = "", usePreset = true, bandwidth = 250, publicKeyHex = "abc")

    @Test fun roundTripsAndIgnoresSecretsAndRawBytes() {
        val f = RadioSnapshot.fields(before.copy(loraRaw = byteArrayOf(1, 2), primaryChannelName = "a=b\nc"))
        assertTrue(f.none { it.value.contains("abc") })
        assertNull(f.firstOrNull { it.key == "bw" }) // preset in use: bandwidth comes from the preset
        val back = RadioSnapshot.decode(RadioSnapshot.encode(f))
        assertEquals(f.map { it.key }, back.map { it.key })
        assertEquals("a-b c", back.first { it.key == "channel" }.value)
        assertEquals(emptyList(), RadioSnapshot.diff(back, RadioSnapshot.fields(before.copy(primaryChannelName = "a-b c"))))
    }

    @Test fun reportsWhatChangedInPlainWords() {
        val after = before.copy(firmware = "2.6.1", preset = "MEDIUM_FAST", hopLimit = null, txPowerDbm = 22)
        val d = RadioSnapshot.diff(RadioSnapshot.fields(before), RadioSnapshot.fields(after)).map { it.text() }
        assertEquals(listOf("Firmware: 2.5.6 → 2.6.1", "Preset: LONG_FAST → MEDIUM_FAST", "Transmit power setting: firmware default → 22 dBm",
            "Hop limit: was 3, not reported now"), d)
    }

    @Test fun keyNeedsAnIdentity() {
        assertEquals("toolkit.snapshot.meshtastic.7", RadioSnapshot.metaKey(before))
        assertNull(RadioSnapshot.metaKey(RadioInfo()))
        assertEquals("toolkit.snapshot.meshcore.Hill", RadioSnapshot.metaKey(RadioInfo(protocol = MeshProtocol.MESHCORE, nodeName = "Hill")))
    }
}
