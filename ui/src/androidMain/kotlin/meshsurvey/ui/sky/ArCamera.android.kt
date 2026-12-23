package meshsurvey.ui.sky

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import meshsurvey.core.model.Fix
import meshsurvey.core.sky.BearingStatus
import meshsurvey.core.sky.CameraPose
import meshsurvey.core.sky.Declination
import meshsurvey.core.sky.PoseFilter
import meshsurvey.core.sky.Quaternion
import meshsurvey.core.sky.ScreenRotation
import meshsurvey.core.sky.ViewGeometry
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

actual val arCameraSupported: Boolean = true

/** The camera preview is asked for 4:3, the usual sensor shape, so the displayed frame is the whole sensor (no crop to account for). */
private const val FRAME_ASPECT = 4.0 / 3.0

@Composable
actual fun ArCameraView(fix: Fix?, modifier: Modifier, content: @Composable BoxScope.(ArFrame?) -> Unit) {
    val ctx = LocalContext.current
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    if (!granted) {
        Column(modifier.padding(12.dp)) {
            Text(if (asked) "Camera permission was refused, so the live view can't open. The chart and lists still work." else "Waiting for camera permission…")
            TextButton(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Ask again") }
        }
        return
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var fov by remember { mutableStateOf<Pair<Double, Double>?>(null) }      // (long side, short side) of the 4:3 frame
    var cameraProblem by remember { mutableStateOf<String?>(null) }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().setResolutionSelector(
                    ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()).build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                provider.unbindAll()
                val cam = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                fov = fovOf(cam.cameraInfo)
                if (fov == null) cameraProblem = "This camera doesn't report its lens, so graphics can't be lined up."
            } catch (e: Exception) { cameraProblem = "Camera busy or unavailable: ${e.message ?: e.javaClass.simpleName}" }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { runCatching { if (future.isDone) future.get().unbindAll() } }
    }

    // rotation vector (gyro, accelerometer and magnetometer fused), read on every display frame
    val sm = remember { ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val sensor = remember { sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) }
    val latest = remember { AtomicReference<FloatArray?>(null) }
    val accuracy = remember { AtomicReference(SensorManager.SENSOR_STATUS_ACCURACY_HIGH) }
    // only while the app is started: Home or screen off unregisters it, so the fused sensors don't run all night
    val started by meshsurvey.ui.rememberAppStarted()
    DisposableEffect(sensor, started) {
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { latest.set(e.values.clone()); accuracy.set(e.accuracy) }
            override fun onAccuracyChanged(s: Sensor?, a: Int) { accuracy.set(a) }
        }
        if (sensor != null && started) sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(l) }
    }
    val view = LocalView.current
    val filter = remember { PoseFilter() }
    var frame by remember { mutableStateOf<ArFrame?>(null) }
    LaunchedEffect(fix?.lat, fix?.lon, fov, landscape, cameraProblem) {
        // declination is applied exactly once, from the current fix; without a fix there is no true north
        val decl = fix?.let { GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), (it.altitudeM ?: 0.0).toFloat(), System.currentTimeMillis()).declination.toDouble() }
        var lastShown = 0L
        while (true) {
            val t = withFrameNanos { it }
            val f = fov ?: continue
            val v = latest.get()
            if (v == null) { if (sensor == null) frame = ArFrame(null, null, null, null, 0.0, 0.0, "This phone has no rotation sensor, so it can't tell where it points."); continue }
            val q = Quaternion.fromRotationVector(v[0], v[1], v[2], if (v.size > 3) v[3] else null)
            @Suppress("DEPRECATION") val rot = ScreenRotation.fromSurfaceRotation(view.display?.rotation ?: 0)
            val pose = CameraPose.compute(q.toRotationMatrix(), rot)
            val p = filter.update(t, pose.bearingDeg, pose.elevationDeg, pose.rollDeg)
            val (hF, vF) = ViewGeometry.screenFov(f.first, f.second, landscape)
            val acc = accuracy.get()
            val problem = cameraProblem ?: when {
                fix == null -> "No GPS fix: true north is unknown, so the Sun and pins are hidden."
                acc == SensorManager.SENSOR_STATUS_UNRELIABLE || acc == SensorManager.SENSOR_STATUS_ACCURACY_LOW ->
                    "Compass accuracy is low: move the phone in a slow figure 8, away from metal."
                pose.bearingStatus == BearingStatus.ESTIMATED -> "Pointing almost straight up or down: the bearing is only an estimate."
                pose.bearingStatus == BearingStatus.UNAVAILABLE -> "Can't tell the bearing in this position."
                else -> null
            }
            val settled = acc != SensorManager.SENSOR_STATUS_UNRELIABLE && acc != SensorManager.SENSOR_STATUS_ACCURACY_LOW &&
                pose.bearingStatus != BearingStatus.ESTIMATED && pose.bearingStatus != BearingStatus.UNAVAILABLE
            val next = ArFrame(Declination.trueBearing(p.bearingDeg, decl), p.bearingDeg, p.elevationDeg, p.rollDeg, hF, vF, problem, settled)
            val old = frame
            // only redraw when something moved (or every quarter second): a still phone costs nothing
            if (old == null || moved(old, next) || t - lastShown > 250_000_000L || old.problem != next.problem) { frame = next; lastShown = t }
        }
    }
    val aspect = (if (landscape) FRAME_ASPECT else 1 / FRAME_ASPECT).toFloat()
    Box(modifier.fillMaxWidth().aspectRatio(aspect)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        content(frame)
    }
}

private fun moved(a: ArFrame, b: ArFrame): Boolean {
    fun d(x: Double?, y: Double?, wrap: Boolean): Boolean {
        if (x == null || y == null) return x != y
        var diff = x - y; if (wrap) { diff %= 360.0; if (diff > 180) diff -= 360; if (diff < -180) diff += 360 }
        return abs(diff) >= 0.02
    }
    return d(a.magneticBearingDeg, b.magneticBearingDeg, true) || d(a.elevationDeg, b.elevationDeg, false) || d(a.rollDeg, b.rollDeg, true) ||
        (a.trueBearingDeg == null) != (b.trueBearingDeg == null)
}

/** Field of view across the long and short side of a 4:3 frame from the lens focal length and sensor size (zoom 1). */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
private fun fovOf(info: CameraInfo): Pair<Double, Double>? {
    val c = Camera2CameraInfo.from(info)
    val f = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()?.toDouble() ?: return null
    val s = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
    val long = max(s.width, s.height).toDouble(); val short = min(s.width, s.height).toDouble()
    if (f <= 0 || short <= 0) return null
    // a 4:3 frame from a sensor of another shape is a centred crop: one side keeps its full field (as FieldSurveyCamera does)
    val cropShort = if (FRAME_ASPECT > long / short) long / FRAME_ASPECT else short
    val cropLong = if (FRAME_ASPECT < long / short) short * FRAME_ASPECT else long
    return ViewGeometry.fovDeg(f, cropLong) to ViewGeometry.fovDeg(f, cropShort)
}
