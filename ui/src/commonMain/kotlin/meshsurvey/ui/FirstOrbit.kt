package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** The first-launch galaxy: how long it turns, and how long the still version (reduced motion) stays up. */
object FirstOrbitTiming {
    const val TURN_MS = 1800L
    const val STILL_MS = 1500L
}

private val OrbitInk = Color(0xFF070E14)
private val OrbitCyan = Color(0xFF59ECDC)
private val OrbitGreen = Color(0xFFC6F080)
private val OrbitGold = Color(0xFFFFC16A)
private val OrbitBlue = Color(0xFF64B9FF)

/**
 * A short turning galaxy over the app on its first launch. It is only decoration: the screen underneath starts as usual, and
 * nothing here stands for real radios or traffic. Skip, Back or a tap ends it at once. With [still] (the system asks for less
 * motion) it shows one still frame instead and closes by itself. The caller stores that it was seen when [onDone] runs.
 */
@Composable
fun FirstOrbit(still: Boolean, onDone: () -> Unit) {
    val finish by rememberUpdatedState(onDone)
    var done by remember { mutableStateOf(false) }
    var t by remember { mutableFloatStateOf(if (still) .5f else 0f) }
    fun close() { if (!done) { done = true; finish() } }
    LaunchedEffect(still) {
        if (still) { delay(FirstOrbitTiming.STILL_MS); close(); return@LaunchedEffect }
        val start = withFrameNanos { it }
        while (t < 1f) t = withFrameNanos { ((it - start) / (FirstOrbitTiming.TURN_MS * 1_000_000f)).coerceIn(0f, 1f) }
        close()
    }
    PlatformBackHandler(!done) { close() }
    if (done) return
    // Covers the whole window and takes every tap, so nothing underneath can be pressed by accident.
    Box(Modifier.fillMaxSize().background(OrbitInk).testTag("firstOrbit")
        .clickable(MutableInteractionSource(), null) { close() }
        .semantics { contentDescription = "MeshSurvey start-up animation. Tap to skip." }) {
        Canvas(Modifier.fillMaxSize()) { drawOrbit(t) }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("MeshSurvey", color = OrbitGreen, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Text("Map what your radios hear", color = OrbitCyan.copy(alpha = .8f), fontSize = 15.sp)
        }
        TextButton(onClick = { close() }, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp)
            .testTag("firstOrbitSkip")) { Text("Skip", color = OrbitGreen, fontSize = 16.sp) }
    }
}

/** One frame of the first-launch galaxy at [progress] 0..1: a disc of points turning and tilting toward you. */
fun DrawScope.drawOrbit(progress: Float) {
    val t = progress.coerceIn(0f, 1f)
    drawRect(OrbitInk)
    val r = size.minDimension * .43f
    if (r <= 0f) return
    val c = center
    drawCircle(Brush.radialGradient(listOf(OrbitCyan.copy(alpha = .24f), Color.Transparent), c, r), r, c)
    repeat(1100) { i ->
        val d = .04f + .96f * ((i * 97 % 1103) / 1103f).pow(.78f)
        val a = i % 4 * PI.toFloat() * .5f + d * 4.1f + t * (1.8f - d) + sin(i * 41f) * .32f
        val x = cos(a) * d; val z = sin(a) * d
        val y = z * (.32f + .23f * t) + cos(i * 7f) * .04f
        val k = r / (1.2f - .35f * z)
        val p = c + Offset(x * .96f + y * .26f, y * .96f - x * .26f) * k
        val col = when (i % 9) { 0 -> OrbitGold; 1, 2 -> OrbitGreen; 3 -> OrbitBlue; else -> OrbitCyan }
        drawCircle(col.copy(alpha = .4f + .5f * (1 - d)), (if (i % 29 == 0) 1.65f else .8f) * density, p)
    }
    drawCircle(OrbitGreen, 3.5f * density, c)
}
