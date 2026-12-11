package meshsurvey.android

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import meshsurvey.core.model.Fix
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The phone's compass for the heading-up map, in degrees from true north.
 *
 * Uses Android's rotation-vector sensor (gyro + magnetometer + accelerometer). The direction is that of the top of the screen
 * when the phone lies flat and that of the phone's back when it stands upright (a dash mount), blended in between, so it
 * never jumps as the phone tilts. Screen rotation (landscape) is allowed for. Magnetic north is turned into true north with
 * the declination at the current position (about 13° east around Georgetown, CA). Readings are smoothed a little so the
 * map does not shiver.
 */
internal object AndroidCompass {
    fun headings(app: Context, position: () -> Fix?): Flow<Float>? {
        val sm = app.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return null
        val dm = app.getSystemService(DisplayManager::class.java)
        return callbackFlow {
            val r = FloatArray(9)
            var sx = 0.0; var sy = 0.0; var started = false
            var decl = 0.0; var declAtMs = 0L
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    SensorManager.getRotationMatrixFromVector(r, e.values)
                    // device axes in world terms (x east, y north): column i of r is device axis i
                    val (ux, uy) = when (dm?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation) {
                        Surface.ROTATION_90 -> r[0] to r[3]      // screen top = device +X
                        Surface.ROTATION_180 -> -r[1] to -r[4]   // device -Y
                        Surface.ROTATION_270 -> -r[0] to -r[3]   // device -X
                        else -> r[1] to r[4]                     // device +Y
                    }
                    val bx = -r[2]; val by = -r[5]             // the phone's back (camera side)
                    val ex = ux + bx; val ey = uy + by
                    if (hypot(ex, ey) < 0.2) return             // pointing straight up or down: no useful direction
                    val now = System.currentTimeMillis()
                    if (now - declAtMs > 60_000) position()?.let { f ->
                        decl = GeomagneticField(f.lat.toFloat(), f.lon.toFloat(), (f.altitudeM ?: 0.0).toFloat(), now).declination.toDouble()
                        declAtMs = now
                    }
                    val deg = Math.toDegrees(atan2(ex.toDouble(), ey.toDouble())) + decl
                    // smoothed on the unit circle (so 359° and 1° average to 0°, not 180°)
                    val a = Math.toRadians(deg)
                    if (!started) { sx = sin(a); sy = cos(a); started = true } else { sx += 0.2 * (sin(a) - sx); sy += 0.2 * (cos(a) - sy) }
                    val out = ((Math.toDegrees(atan2(sx, sy)) % 360.0) + 360.0) % 360.0
                    trySend(out.toFloat())
                }
                override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
            }
            sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_UI)
            awaitClose { sm.unregisterListener(l) }
        }
    }
}
