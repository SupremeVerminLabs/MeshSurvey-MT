package meshsurvey.core.background

/**
 * Which Android foreground-service types background logging should run with (audit IND-02). Pure decision logic so it can be
 * tested without a device; the Android app maps the result to `ServiceInfo` flags.
 *
 * Android 14+ checks each type's prerequisites at `startForeground`:
 * - `connectedDevice`: a declared `CHANGE_NETWORK_STATE`/`CHANGE_WIFI_STATE`/… permission, **or** a granted `BLUETOOTH_CONNECT`/
 *   `BLUETOOTH_SCAN`/…, or a USB permission. The app declares `CHANGE_NETWORK_STATE` (an install-time permission) so USB and TCP
 *   radios qualify even when Bluetooth permission is denied.
 * - `location`: location services on **and** coarse or fine location granted; it also cannot be added while the app is in the
 *   background.
 * Asking for a type whose prerequisites are missing makes Android refuse the whole service, which is what used to happen when
 * location was denied: the service stopped and logging silently ended when the screen locked.
 */
object BackgroundPlan {
    data class Inputs(
        /** A radio is connected or wanted (the reason the service exists). */
        val active: Boolean,
        /** The phone's own location is the selected GPS source. */
        val phoneGps: Boolean,
        val locationGranted: Boolean,
        val locationEnabled: Boolean,
        val bluetoothConnectGranted: Boolean,
        val networkStateDeclared: Boolean,
        val sdk: Int,
    )

    data class Plan(val connectedDevice: Boolean, val location: Boolean, val warnings: List<String>, val problem: String?) {
        val canStart: Boolean get() = problem == null && (connectedDevice || location)
    }

    /** Null when no service is wanted (no radio). */
    fun plan(i: Inputs): Plan? {
        if (!i.active) return null
        val warnings = mutableListOf<String>()
        val connected = i.sdk < 34 || i.networkStateDeclared || i.bluetoothConnectGranted
        val locationUsable = i.locationGranted && (i.sdk < 34 || i.locationEnabled)
        val location = i.phoneGps && locationUsable
        if (i.phoneGps && !i.locationGranted)
            warnings += "Phone GPS has no location permission, so receptions are logged without positions. Allow location for MeshSurvey, or use the radio's GPS."
        else if (i.phoneGps && !locationUsable)
            warnings += "Location is off in Android settings, so receptions are logged without positions while the screen is locked."
        val problem = if (connected || location) null
            else "Android 14 needs Bluetooth permission (or a USB permission) before MeshSurvey may keep a radio connection running in the background."
        return Plan(connected, location, warnings, problem)
    }
}

/** What background logging is actually doing, as confirmed by the platform (not what the app asked for). */
sealed interface BackgroundStatus {
    /** Desktop and other platforms where the OS does not suspend logging. */
    data object NotNeeded : BackgroundStatus
    /** No radio connected, so no service. */
    data object Off : BackgroundStatus
    data object Starting : BackgroundStatus
    data class Running(val location: Boolean, val warnings: List<String>) : BackgroundStatus
    data class Failed(val reason: String) : BackgroundStatus

    /** Something the user should see and may be able to fix. */
    val isProblem: Boolean get() = this is Failed || (this is Running && warnings.isNotEmpty())

    val summary: String get() = when (this) {
        NotNeeded -> "Not needed on this platform"
        Off -> "Off (no radio connected)"
        Starting -> "Starting…"
        is Running -> if (warnings.isEmpty()) "Running" + (if (location) " with phone location" else "") else "Running · " + warnings.joinToString(" ")
        is Failed -> "Background logging is not running, so logging stops when the screen locks or the app is closed. $reason"
    }
}
