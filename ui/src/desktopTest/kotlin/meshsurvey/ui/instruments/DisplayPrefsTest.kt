package meshsurvey.ui.instruments

import meshsurvey.core.model.TxStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DisplayPrefsTest {
    @Test fun nothingStoredOrDamagedGivesTheStandardLayout() {
        for (t in listOf(null, "", "garbage", "level=LOUD\nCOMPARE.master=maybe")) {
            val v = VisualSettings.load(t)
            assertEquals(Detail.STANDARD, v.level, "for $t")
            for (p in Panel.entries) assertFalse(v.effective(p).showMoreGui, "standard shows no extra layers ($t)")
        }
        println("LAYERS model: nothing stored or a damaged record opens the standard layout")
    }

    @Test fun renderingQualitySurvivesARestartAndDefaultsToFull() {
        assertEquals(Quality.FULL, VisualSettings.load(null).quality)
        assertEquals(Quality.FULL, VisualSettings.load("quality=TURBO").quality)
        for (q in Quality.entries) assertEquals(q, VisualSettings.load(VisualSettings(quality = q).text()).quality)
        assertEquals(listOf(56, 40, 28), Quality.entries.map { meshsurvey.ui.groundCells(it) })
    }

    @Test fun everyMaskAndSwitchSurvivesARestartOnBothScreens() {
        var checked = 0
        for (panel in Panel.entries) for (mask in 0 until 16) for (master in listOf(false, true)) {
            var p = DisplayPrefs(showMoreGui = master)
            Extra.entries.forEachIndexed { i, e -> p = p.choose(e, mask and (1 shl i) != 0) }
            val other = if (panel == Panel.COMPARE) Panel.LINK_TEST else Panel.COMPARE
            for (start in listOf(Detail.STANDARD, Detail.ENHANCED)) {
                val before = VisualSettings(level = start, link = DisplayPrefs(true, setOf("trend")), compare = DisplayPrefs(true, setOf("devices")))
                val otherShown = before.effective(other)
                val edited = before.edit(panel, p)
                assertEquals(Detail.CUSTOM, edited.level)
                assertEquals(otherShown, edited.effective(other), "editing one screen keeps what the other shows")
                val restarted = VisualSettings.load(edited.text())
                assertEquals(edited, restarted, "restored after a restart")
                assertEquals(p, restarted.effective(panel))
                Extra.entries.forEachIndexed { i, e -> assertEquals(master && mask and (1 shl i) != 0, restarted.effective(panel).visible(e)) }
                checked++
            }
        }
        assertEquals(2 * 16 * 2 * 2, checked)
        println("LAYERS model: 2 screens x 16 layer masks x 2 switch states x 2 starting levels restored after restart ($checked cases)")
    }

    @Test fun levelsDecideWhatShows() {
        val chosen = VisualSettings(compare = DisplayPrefs(true, setOf("trend")), link = DisplayPrefs(false))
        assertFalse(chosen.copy(level = Detail.MINIMAL).effective(Panel.COMPARE).showMoreGui)
        assertFalse(chosen.copy(level = Detail.STANDARD).effective(Panel.COMPARE).showMoreGui)
        val enhanced = chosen.copy(level = Detail.ENHANCED)
        assertTrue(enhanced.effective(Panel.LINK_TEST).visible(Extra.EVENTS), "Enhanced shows each chosen layer")
        assertFalse(enhanced.effective(Panel.COMPARE).visible(Extra.TREND), "an unticked layer stays hidden")
        assertTrue(chosen.copy(level = Detail.CUSTOM).effective(Panel.COMPARE).visible(Extra.DETAIL))
        assertFalse(chosen.copy(level = Detail.CUSTOM).effective(Panel.LINK_TEST).visible(Extra.DETAIL))
        assertFalse(VisualSettings(level = Detail.MINIMAL).animate(reducedMotion = false, foreground = true), "Minimal has no decorative motion")
        assertFalse(VisualSettings(motion = false).animate(false, true))
        assertFalse(VisualSettings().animate(reducedMotion = true, foreground = true))
        assertTrue(VisualSettings().animate(false, true))
        println("LAYERS model: Minimal and Standard hide extras, Enhanced shows chosen layers, Custom follows each screen")
    }

    @Test fun onlyADestinationAckCountsAsDelivered() {
        assertEquals(Delivery.DESTINATION_ACK, deliveryOf(TxStatus.DELIVERED))
        assertEquals(Delivery.RELAY_ONLY, deliveryOf(TxStatus.RELAY_OBSERVED))
        assertEquals(Delivery.PENDING, deliveryOf(TxStatus.SENT))
        for (s in listOf(TxStatus.REJECTED, TxStatus.NO_ACK, TxStatus.NOT_TRANSMITTED, TxStatus.UNKNOWN)) assertEquals(Delivery.UNKNOWN, deliveryOf(s))
        assertEquals(1, TxStatus.entries.count { deliveryOf(it) == Delivery.DESTINATION_ACK })
        println("LAYERS model: only a destination ACK is drawn as delivered; relay, refusal and no ACK never are")
    }
}
