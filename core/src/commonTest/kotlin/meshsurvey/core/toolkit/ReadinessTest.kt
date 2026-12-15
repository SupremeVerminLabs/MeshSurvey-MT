package meshsurvey.core.toolkit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadinessTest {
    private fun radio(label: String = "T-Beam", fw: String? = "2.5.6", preset: String? = "LongFast", heard: Long? = 30) =
        Readiness.Radio(label, "meshtastic", ready = true, connecting = false, failed = false, firmware = fw, preset = preset, region = "US", lastHeardS = heard)
    private fun input(radios: List<Readiness.Radio> = listOf(radio()), gps: Readiness.Gps = Readiness.Gps.FRESH, acc: Double? = 5.0) =
        Readiness.Input(radios, gps, acc, 1, rxOnly = true, experimentalTx = false, offlineMap = false, terrainHere = 4, terrainNeeded = 4, savedThisSession = 12)
    private fun state(items: List<Readiness.Item>, key: String) = items.firstOrNull { it.key == key }?.state

    @Test fun allGoodIsReady() {
        val items = Readiness.check(input())
        assertEquals("Ready to survey", Readiness.summary(items))
        assertEquals(Readiness.State.READY, state(items, "radio"))
        assertEquals(Readiness.State.READY, state(items, "logging"))
        assertTrue(items.first { it.key == "radio" }.detail.contains("Meshtastic, LongFast, US"))
    }

    @Test fun noRadioNoGpsSaysWhatToDo() {
        val items = Readiness.check(input(radios = emptyList(), gps = Readiness.Gps.NONE, acc = null))
        assertEquals(Readiness.State.MISSING, state(items, "radio"))
        assertEquals(Readiness.State.MISSING, state(items, "gps"))
        assertEquals(Readiness.State.CHECK, state(items, "logging"))
        assertNull(state(items, "firmware")) // nothing to judge without a radio
        assertTrue(items.filter { it.state == Readiness.State.MISSING }.all { it.fix != null })
        assertEquals("3 things to look at before you go", Readiness.summary(items))
    }

    @Test fun quietMissingFirmwareRoughGpsAndMismatchedPresets() {
        val items = Readiness.check(input(radios = listOf(radio(fw = null, heard = null), radio("Heltec", preset = "MediumFast", heard = 900)), acc = 80.0))
        assertEquals(Readiness.State.CHECK, state(items, "firmware"))
        assertEquals(Readiness.State.CHECK, state(items, "settings"))
        // the most recent radio counts: 900 s is quiet
        assertTrue(items.first { it.key == "heard" }.detail.contains("15 min"))
        assertEquals(Readiness.State.CHECK, state(items, "gps"))
    }

    @Test fun armedTransmitAndMissingTerrainAreInformationNotProblems() {
        val i = input().copy(rxOnly = false, experimentalTx = true, terrainHere = 1, terrainNeeded = 4)
        val items = Readiness.check(i)
        assertEquals(Readiness.State.INFO, state(items, "sending"))
        assertEquals(Readiness.State.INFO, state(items, "terrain"))
        assertEquals("Ready to survey", Readiness.summary(items))
        assertEquals(Readiness.State.READY, state(Readiness.check(input().copy(mapFile = true)), "map"))
    }
}
