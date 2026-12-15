package meshsurvey.core.map

import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScalesTest {
    private fun lum(c: Long): Double {
        fun ch(v: Long): Double { val x = (v and 0xFF) / 255.0; return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(c shr 16) + 0.7152 * ch(c shr 8) + 0.0722 * ch(c)
    }

    @Test fun standardColoursUnchanged() {
        assertEquals(0xFF1B9E4BL, Scales.snr(6.0, SignalPalette.STANDARD))
        assertEquals(0xFFD32F2FL, Scales.snr(-20.0, SignalPalette.STANDARD))
        assertEquals(0xFFFFC107L, Scales.rssi(-110, SignalPalette.STANDARD))
    }

    @Test fun safeKeepsTheSameBands() {
        val snrs = listOf(6.0, 5.0, 4.9, 0.0, -0.1, -7.0, -7.1, -12.0, -12.1)
        val std = snrs.map { Scales.snr(it, SignalPalette.STANDARD) }
        val safe = snrs.map { Scales.snr(it, SignalPalette.COLOUR_SAFE) }
        // Same value pairs share a band in one palette exactly when they do in the other.
        for (i in snrs.indices) for (j in snrs.indices) assertEquals(std[i] == std[j], safe[i] == safe[j])
    }

    @Test fun safeGetsDarkerBandByBand() {
        val l = Scales.COLOUR_SAFE.map { lum(it) }
        for (i in 1 until l.size) assertTrue(l[i] < l[i - 1] * 0.8, "band $i is not clearly darker")
    }
}
