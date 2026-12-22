package meshsurvey.ui

import androidx.compose.runtime.staticCompositionLocalOf
import meshsurvey.ui.instruments.Quality

/** The rendering quality chosen in Settings > Appearance, for the heavier views (3D ground, network graph). */
val LocalQuality = staticCompositionLocalOf { Quality.FULL }

/** Cells per side of the 3D ground for each quality. */
fun groundCells(q: Quality) = when (q) { Quality.FULL -> 56; Quality.BALANCED -> 40; Quality.SAVER -> 28 }
