package meshsurvey.ui

import androidx.compose.runtime.staticCompositionLocalOf
import meshsurvey.ui.instruments.Quality

/**
 * The drawing quality chosen in Settings (the instruments' Low / Medium / High), shared by the heavier views: the 3D ground and
 * the network graph follow it too, so one setting covers older phones.
 */
val LocalQuality = staticCompositionLocalOf { Quality.HIGH }

/** Cells per side of the 3D ground for each quality. */
fun groundCells(q: Quality) = when (q) { Quality.HIGH -> 56; Quality.MEDIUM -> 40; Quality.LOW -> 28 }
