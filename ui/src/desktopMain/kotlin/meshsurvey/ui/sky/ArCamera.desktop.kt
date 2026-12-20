package meshsurvey.ui.sky

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import meshsurvey.core.model.Fix

actual val arCameraSupported: Boolean = false

@Composable
actual fun ArCameraView(fix: Fix?, modifier: Modifier, content: @Composable BoxScope.(ArFrame?) -> Unit) {
    Box(modifier) { Text("The camera view runs on the Android app. The chart and lists here work the same.", modifier = Modifier.padding(12.dp)) }
}
