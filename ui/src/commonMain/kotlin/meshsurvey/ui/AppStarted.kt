package meshsurvey.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State

/**
 * True while the app's screen is started (visible); false once it goes to the background (Home, screen off). Sensors and
 * polling loops that only feed the screen key on it, so they stop while nobody can see them. Always true on desktop.
 */
@Composable
expect fun rememberAppStarted(): State<Boolean>
