package meshsurvey.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction

/** Single-line fields: the keyboard's Enter key is "Done" … */
val DoneKeyboard = KeyboardOptions(imeAction = ImeAction.Done)

/** … and closes the on-screen keyboard (Android) and leaves the field (all platforms). */
@Composable
fun doneActions(): KeyboardActions {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return KeyboardActions(onDone = { keyboard?.hide(); focus.clearFocus() })
}
