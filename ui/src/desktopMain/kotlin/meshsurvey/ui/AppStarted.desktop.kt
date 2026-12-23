package meshsurvey.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

@Composable
actual fun rememberAppStarted(): State<Boolean> = remember { mutableStateOf(true) }
