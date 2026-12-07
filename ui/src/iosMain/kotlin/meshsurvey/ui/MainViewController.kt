package meshsurvey.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.window.ComposeUIViewController

fun makeMainViewController() = ComposeUIViewController {
    MaterialTheme { Text("MeshSurvey") }
}
