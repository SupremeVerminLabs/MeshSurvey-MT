package meshsurvey.core

import meshsurvey.core.background.BackgroundPlan
import meshsurvey.core.background.BackgroundPlan.Inputs
import meshsurvey.core.background.BackgroundStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Audit IND-02: the Android foreground-service types must follow GPS mode and granted permissions. */
class BackgroundPlanTest {
    private val base = Inputs(active = true, phoneGps = true, locationGranted = true, locationEnabled = true,
        bluetoothConnectGranted = true, networkStateDeclared = true, sdk = 34)

    @Test fun noRadioMeansNoService() {
        assertNull(BackgroundPlan.plan(base.copy(active = false)))
    }

    @Test fun phoneGpsWithLocationGrantedUsesBothTypes() {
        val p = assertNotNull(BackgroundPlan.plan(base))
        assertTrue(p.connectedDevice); assertTrue(p.location); assertTrue(p.canStart)
        assertTrue(p.warnings.isEmpty())
    }

    @Test fun bluetoothGrantedLocationDeniedStillStartsWithoutTheLocationType() {
        // The audited failure: LOCATION was always requested, so a denied location permission stopped the whole service.
        val p = assertNotNull(BackgroundPlan.plan(base.copy(locationGranted = false)))
        assertTrue(p.canStart)
        assertTrue(p.connectedDevice)
        assertFalse(p.location)
        assertTrue(p.warnings.any { "location permission" in it }, p.warnings.toString())
    }

    @Test fun locationServicesOffDropsTheLocationTypeOnAndroid14() {
        val p = assertNotNull(BackgroundPlan.plan(base.copy(locationEnabled = false)))
        assertTrue(p.canStart); assertFalse(p.location)
        assertTrue(p.warnings.any { "Location is off" in it }, p.warnings.toString())
    }

    @Test fun radioGpsNeedsNoLocationType() {
        val p = assertNotNull(BackgroundPlan.plan(base.copy(phoneGps = false, locationGranted = false)))
        assertTrue(p.canStart); assertTrue(p.connectedDevice); assertFalse(p.location)
        assertTrue(p.warnings.isEmpty(), "location is not needed, so no warning")
    }

    @Test fun usbOrTcpWithBluetoothDeniedStillQualifiesThroughTheNetworkStatePermission() {
        val p = assertNotNull(BackgroundPlan.plan(base.copy(bluetoothConnectGranted = false, phoneGps = false)))
        assertTrue(p.canStart); assertTrue(p.connectedDevice)
    }

    @Test fun nothingQualifiesOnAndroid14ExplainsWhy() {
        val p = assertNotNull(BackgroundPlan.plan(base.copy(bluetoothConnectGranted = false, networkStateDeclared = false, locationGranted = false)))
        assertFalse(p.canStart)
        assertNotNull(p.problem)
    }

    @Test fun beforeAndroid14ConnectedDeviceHasNoPrerequisite() {
        val p = assertNotNull(BackgroundPlan.plan(base.copy(sdk = 33, bluetoothConnectGranted = false, networkStateDeclared = false, phoneGps = false)))
        assertTrue(p.canStart); assertTrue(p.connectedDevice)
    }

    @Test fun statusTextSaysWhenLoggingStopsWithTheScreenLocked() {
        val failed = BackgroundStatus.Failed("Android refused: SecurityException")
        assertTrue(failed.isProblem)
        assertTrue("screen" in failed.summary, failed.summary)
        assertFalse(BackgroundStatus.Running(location = true, warnings = emptyList()).isProblem)
        assertTrue(BackgroundStatus.Running(location = false, warnings = listOf("x")).isProblem)
        assertFalse(BackgroundStatus.Off.isProblem)
        assertFalse(BackgroundStatus.NotNeeded.isProblem)
    }
}
