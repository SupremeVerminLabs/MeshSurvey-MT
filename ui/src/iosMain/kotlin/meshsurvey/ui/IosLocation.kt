@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package meshsurvey.ui

import kotlinx.cinterop.useContents
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.util.Clock
import platform.CoreLocation.*
import platform.Foundation.NSError
import platform.darwin.NSObject

/** Location callbacks, authorization changes and lifecycle transitions are delivered on the main queue. */
internal class IosLocation(private val clock: Clock, private val clearFix: () -> Unit) :
    NSObject(), CLLocationManagerDelegateProtocol {

    private val manager by lazy {
        CLLocationManager().apply {
            desiredAccuracy = kCLLocationAccuracyBest
            delegate = this@IosLocation
        }
    }
    private var foreground = true
    private var fix: ((Fix) -> Unit)? = null
    private var status: ((String) -> Unit)? = null

    fun start(onFix: (Fix) -> Unit, onStatus: (String) -> Unit) {
        fix = onFix
        status = onStatus
        applyAuthorization()
    }

    fun stop() {
        if (fix != null) manager.stopUpdatingLocation()
        fix = null
        status = null
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (fix == null) return
        if (active) applyAuthorization()
        else {
            manager.stopUpdatingLocation()
            status?.invoke("Phone GPS paused in the background.")
        }
    }

    private fun applyAuthorization() {
        if (fix == null || !foreground) return
        when (manager.authorizationStatus) {
            kCLAuthorizationStatusNotDetermined -> {
                status?.invoke("Waiting for location permission.")
                manager.requestWhenInUseAuthorization()
            }
            kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusAuthorizedAlways -> {
                status?.invoke("Waiting for iPhone location.")
                manager.startUpdatingLocation()
            }
            else -> {
                manager.stopUpdatingLocation()
                clearFix()
                status?.invoke("Location permission is off. Allow MeshSurvey in iOS Settings.")
            }
        }
    }

    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) = applyAuthorization()

    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        if (!foreground) return
        val location = didUpdateLocations.lastOrNull() as? CLLocation ?: return
        val now = clock.wallMs()
        val measured = (location.timestamp.timeIntervalSince1970 * 1_000).toLong()
        val age = now - measured
        if (location.horizontalAccuracy < 0 || age !in 0..15_000) return
        val (lat, lon) = location.coordinate.useContents { latitude to longitude }
        val altitude = location.altitude.takeIf { location.verticalAccuracy >= 0 }
        fix?.invoke(Fix(lat, lon, location.horizontalAccuracy, altitude, now, clock.monotonicMs() - age,
            FixSource.OS_LOCATION, positionTimeMs = measured))
        status?.invoke(if (manager.accuracyAuthorization == CLAccuracyAuthorizationReducedAccuracy)
            "Approximate iPhone location. Enable Precise Location for finer coverage." else "iPhone location available.")
    }

    override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
        if (!foreground) return
        if (didFailWithError.code == kCLErrorDenied) {
            clearFix()
            applyAuthorization()
        } else status?.invoke("Waiting for iPhone location: ${didFailWithError.localizedDescription}")
    }

    private companion object {
        // CLError.denied is stable across iOS; the generated enum constant is a UInt on some SDKs.
        const val kCLErrorDenied = 1L
    }
}
