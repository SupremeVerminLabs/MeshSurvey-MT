package meshsurvey.ui.sky

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import meshsurvey.core.model.Fix

/**
 * One frame of the live camera pose. [trueBearingDeg] is null without a GPS fix (true north unknown), and then world-locked
 * graphics are hidden. [hFovDeg]/[vFovDeg] are of the frame as displayed. [problem] is a plain warning to show, if any.
 */
class ArFrame(
    val trueBearingDeg: Double?, val magneticBearingDeg: Double?, val elevationDeg: Double?, val rollDeg: Double?,
    val hFovDeg: Double, val vFovDeg: Double, val problem: String?,
    /** False while the compass reports low accuracy or the bearing is only estimated: draw a wide sector, not a precise marker. */
    val headingSettled: Boolean = true,
) {
    val usable: Boolean get() = trueBearingDeg != null && elevationDeg != null && rollDeg != null
}

/** True where a live camera view can run (Android). */
expect val arCameraSupported: Boolean

/**
 * The live rear-camera preview with the phone's pose. [content] is drawn over the displayed camera frame exactly (u -1..1
 * left to right, v -1..1 bottom to top); it gets null while the camera or sensors are not ready. Camera and sensors run only
 * while this is on screen and are released when it leaves.
 */
@Composable
expect fun ArCameraView(fix: Fix?, modifier: Modifier, content: @Composable BoxScope.(ArFrame?) -> Unit)
