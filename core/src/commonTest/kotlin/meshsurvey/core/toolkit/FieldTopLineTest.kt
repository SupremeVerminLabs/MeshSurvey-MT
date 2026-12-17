package meshsurvey.core.toolkit

import meshsurvey.core.toolkit.FieldTopLine.Input
import meshsurvey.core.toolkit.FieldTopLine.Tone
import meshsurvey.core.toolkit.FieldTopLine.Tx
import kotlin.test.Test
import kotlin.test.assertEquals

class FieldTopLineTest {
    private val base = Input(viewRadio = null, liveRadios = 4, protocol = null, gps = "±5 m", gpsUsable = true, logging = true, tx = Tx.RX_ONLY)

    @Test fun allRadiosReadAsAFourAndEveryStateHasWords() {
        assertEquals("Showing all 4 radios · Both protocols · GPS ±5 m · Logging · RX only", FieldTopLine.text(base))
    }

    @Test fun theSendingRadioIsNamedApartFromTheMapFilter() {
        val p = FieldTopLine.parts(base.copy(viewRadio = "Hilltop", protocol = "meshcore", tx = Tx.SENDING, sendingOn = listOf("Base")))
        assertEquals("Showing Hilltop", p.first { it.key == "view" }.text)
        assertEquals("Sending on Base", p.first { it.key == "tx" }.text)
        assertEquals(Tone.ALERT, p.first { it.key == "tx" }.tone)
    }

    @Test fun rxOnlyArmedAndSendingAreDistinct() {
        val t = listOf(Tx.RX_ONLY, Tx.ARMED, Tx.SENDING).map { FieldTopLine.parts(base.copy(tx = it)).first { p -> p.key == "tx" } }
        assertEquals(listOf("RX only", "TX allowed", "Sending on this app"), t.map { it.text })
        assertEquals(listOf(Tone.GOOD, Tone.NORMAL, Tone.ALERT), t.map { it.tone })
    }

    @Test fun staleGpsAndNoRadioWarnInWords() {
        val p = FieldTopLine.parts(base.copy(liveRadios = 0, gps = "stale 40 s", gpsUsable = false, logging = false))
        assertEquals("No radio", p[0].text); assertEquals(Tone.WARN, p[0].tone)
        assertEquals("GPS stale 40 s", p[2].text); assertEquals("Not logging", p[3].text)
    }
}
