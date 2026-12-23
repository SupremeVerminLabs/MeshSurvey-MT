package meshsurvey.ui

import androidx.compose.ui.graphics.ImageBitmap
import meshsurvey.core.background.BackgroundStatus
import meshsurvey.core.model.Fix
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.sim.SimWorld
import meshsurvey.core.sim.SimulatedLink
import meshsurvey.core.sim.SimulatedLocation
import meshsurvey.core.util.Clock

/** A way to reach a radio, as discovered by the platform. */
data class ConnectionOption(
    val id: String,
    val kind: LinkKind,
    val label: String,
    val available: Boolean = true,
    val note: String? = null,
    val needsHost: Boolean = false,
    /** Windows Bluetooth: Windows needs the radio's PIN to pair (Android shows its own pairing dialog). */
    val needsPin: Boolean = false,
    /** The radio was found just now (seen in this Bluetooth scan, USB device plugged in, serial port present): listed first. */
    val foundNow: Boolean = false,
    /** Firmware family the radio advertised in this search (Bluetooth service), when known; checked again on connect. */
    val protocol: meshsurvey.core.radio.MeshProtocol? = null,
)

data class GpsOption(val id: String, val label: String, val needsManual: Boolean = false, val note: String? = null)

const val RADIO_GPS_ID = "radio"
/** Position-source ids for a running passive GPS source: this prefix plus the source id. */
const val SOURCE_GPS_PREFIX = "source:"

/** Available on every platform: the connected radio's own GPS or configured fixed position. */
val RADIO_GPS_OPTION = GpsOption(RADIO_GPS_ID, "Radio's own GPS (stationary receiver)",
    note = "Uses the position the radio reports about itself. Radios report it only every few minutes, so this is for a fixed " +
        "station; while moving use phone GPS, a USB GPS or Windows location. Recorded with source RADIO.")

/** Everything the shared UI needs from Android or desktop. */
interface PlatformServices {
    val platformName: String
    /** May take a few seconds (BLE scan). Must include unavailable options with a [ConnectionOption.note] explaining why. */
    suspend fun discoverConnections(): List<ConnectionOption>
    /** Creates (does not start) a link. Throws with a user-readable message on failure. */
    /** [host] is the TCP host for network options, or the pairing PIN for options with [ConnectionOption.needsPin]. */
    fun openLink(option: ConnectionOption, host: String?): RadioLink
    fun gpsOptions(): List<GpsOption>
    fun startGps(option: GpsOption, manual: Triple<Double, Double, Double?>?, onFix: (Fix) -> Unit, onStatus: (String) -> Unit)
    fun stopGps()
    fun saveText(suggestedName: String, mime: String, text: String, done: (String?) -> Unit)
    /** Binary save (PNG charts). Platforms without a file dialog report "not saved". */
    fun saveBytes(suggestedName: String, mime: String, bytes: ByteArray, done: (String?) -> Unit) = done(null)
    fun openText(done: (String?) -> Unit)
    /**
     * Saves a large text file written line by line (full bundles), so it is never held in memory whole. [write] runs off the
     * UI thread and gets a sink for lines; it may throw (the file is then not saved). The default builds the text and uses [saveText].
     */
    fun saveLines(suggestedName: String, mime: String, write: ((String) -> Unit) -> Unit, done: (String?) -> Unit) =
        saveText(suggestedName, mime, buildString { write { append(it) } }, done)
    /** Picks a text file to read line by line; null when cancelled. The default reads it whole with [openText]. */
    fun openLines(done: (LineSource?) -> Unit) = openText { t -> done(t?.let { text -> LineSource { read -> read(text.lineSequence()) } }) }
    /** Pick one or more files of any kind (terrain imports); an empty list when cancelled or not supported. */
    fun openFiles(done: (List<PickedFile>) -> Unit) = done(emptyList())
    /**
     * Opens a receive-only transport for a passive source (docs/SOURCES.md): [address] is "host:port" for TCP, a port (or
     * "group:port" for multicast) for UDP, or a serial port id from [sourceSerialPorts]. Throws with a readable message. The
     * transport has no way to send, so no passive source can transmit or change a device.
     */
    fun openSourceTransport(transport: meshsurvey.core.sources.SourceTransport, address: String, baud: Int, defaultPort: Int?):
        meshsurvey.core.sources.ReceiveTransport = throw IllegalStateException("${transport.label} sources are not available on this device")
    /** Serial ports a passive source can read from: id to label. */
    fun sourceSerialPorts(): List<Pair<String, String>> = emptyList()
    /** Bluetooth LE devices a passive source can listen to (paired ones, and nearby ones offering BLE KISS or Nordic UART). */
    suspend fun sourceBleDevices(): List<Pair<String, String>> = emptyList()
    /** Pick GPX or KML route files; platforms without their own titled dialog use [openFiles]. */
    fun openRouteFiles(done: (List<PickedFile>) -> Unit) = openFiles(done)
    /**
     * Compass readings for the heading-up map: degrees from true north that the top of the screen (or, with the phone held
     * upright, its back) faces, smoothed. Collect only while needed (the sensor runs while collected). Null where the device
     * has no compass (Windows).
     */
    fun compassHeadings(): kotlinx.coroutines.flow.Flow<Float>? = null
    /** Desktop: keep running in the tray and start with the computer, for an always-on observer; null where not offered. */
    val alwaysOn: AlwaysOnSupport? get() = null
    /** Firmware installs by UF2 drive (toolkit build, computers only). */
    val firmware: FirmwareSupport? get() = null
    /** Whether [viewModelInAr] can hand a model to an AR or 3D viewer on this device. */
    val canViewInAr: Boolean get() = false
    /**
     * Opens a real-size glTF model (1 unit = 1 metre) for AR placement (Android: the app's own AR screen, with a 3D view where
     * AR can't run and another viewer one tap away). Returns null when it opened, or a plain reason it couldn't. Nothing is
     * uploaded: the file stays in the app's cache.
     */
    fun viewModelInAr(name: String, glb: ByteArray): String? = "AR isn't available on this device; use the 3D view or save the model."
    /** Turning makers' STEP files into hardware packs with an outside converter (computers only); null where not offered. */
    val stepImport: meshsurvey.ui.builder.StepImportSupport? get() = null
    /** Hardware packs (models and catalog entries for the node builder) kept on this device; null where not supported. */
    val hardwarePacks: meshsurvey.ui.builder.HardwarePackStore? get() = null
    /** Terrain tiles on this device for on-device predictions; null where not supported. */
    val terrain: TerrainStore? get() = null
    /** Threads a prediction may use. */
    val predictionWorkers: Int get() = 2
    /** The system asks for less motion (Android: animations turned off). Moving views then start still. */
    val reducedMotion: Boolean get() = false
    /**
     * Lets the UI answer Bluetooth PIN requests during pairing (Windows; Android shows its own system dialog). [prompt]
     * gets the radio's name and an answer callback (null = cancel) and returns a function that closes the prompt.
     */
    fun setPinPrompt(prompt: ((radio: String, answer: (String?) -> Unit) -> (() -> Unit))?) {}
    /** Android: light icons on the status and navigation bars for a dark app theme, dark icons for a light one. */
    fun setDarkSystemBars(dark: Boolean) {}
    /** Android: can the app hold the screen on (for drives with the phone on a mount)? Desktop: no. */
    val canKeepScreenOn: Boolean get() = false
    /** Android: keep the screen on while the app is in front. Does nothing elsewhere. */
    fun setKeepScreenOn(on: Boolean) {}
    /** Toolkit: a short sound when a radio's link drops ([back] false) or comes back ([back] true). Does nothing where unsupported. */
    fun playCue(back: Boolean) {}
    /** Lets the user pick a local .mbtiles file; returns a readable local path (Android copies it into app storage). */
    fun pickMbtiles(done: (String?) -> Unit)
    /** Opens an MBTiles file read-only (null if it can't be opened). */
    fun openMbtiles(path: String): meshsurvey.core.map.MbTiles?
    fun retainMbtiles(path: String?) {}
    val managesMbtilesCopies: Boolean get() = false
    fun removeUnusedMbtiles(activePath: String?): Int = 0
    /**
     * Fetches (or reads from the tile cache) one map tile. offlineOnly = never touch the network.
     * URLs of the form "mbtiles:<path>#z/x/y" are served from a local MBTiles file.
     */
    suspend fun tileBytes(url: String, offlineOnly: Boolean): ByteArray?
    /** Saves one tile into a saved offline area; its size in bytes, or -1 if it couldn't be fetched (or saving isn't supported). */
    suspend fun saveOfflineTile(areaId: Long, url: String): Long = -1L
    /** Whether this tile is in a saved offline area: true, false, or null when this device can't tell. Disk only, no network. */
    fun offlineTileSaved(url: String): Boolean? = null
    /** Deletes a saved offline area's tiles; the bytes freed. */
    fun deleteOfflineArea(areaId: Long): Long = 0L
    fun formatTime(ms: Long): String
    fun formatDateTime(ms: Long): String
    /**
     * Called with true when the user connects a radio and false when they disconnect. Android starts its
     * foreground service (with a partial wake lock) here, while the app is visible, and keeps it through
     * reconnects, so passive logging continues with the screen locked.
     */
    fun onSurveyActive(active: Boolean) {}
    /**
     * What background logging is actually doing, as confirmed by the OS (Android: whether the foreground service really
     * started, and with which types). Platforms that do not suspend logging report [BackgroundStatus.NotNeeded].
     */
    val backgroundStatus: kotlinx.coroutines.flow.StateFlow<BackgroundStatus> get() = NOT_NEEDED
    /** Re-checks permissions and GPS mode and starts background logging again if a radio is connected (user's Retry). */
    fun retryBackground() {}
    /** Opens this app's page in the OS settings (permissions); false if not applicable. */
    fun openAppSettings(): Boolean = false
    /** Which layout family to use. Android gets the phone navigation; a narrow desktop window keeps the desktop one. */
    val uiVariant: UiVariant get() = UiVariant.DESKTOP
    /** Opens the OS setting that exempts the app from battery optimisation; false if not applicable. */
    fun openBatterySettings(): Boolean = false
    /** HTTP POST of a JSON body (community sharing). Blocking: call off the UI thread. Returns the response text or throws. */
    fun httpPost(url: String, body: String): String = throw UnsupportedOperationException("network not available on this platform")
    /** HTTP GET (community map squares). Blocking: call off the UI thread. */
    fun httpGet(url: String): String = throw UnsupportedOperationException("network not available on this platform")
    /** The local time zone's offset from UTC at [ms] (for grouping history by calendar day). */
    fun utcOffsetMs(ms: Long): Long = 0
    fun localDayStart(ms: Long, daysBack: Long): Long =
        (ms.floorDiv(meshsurvey.core.history.History.DAY_MS) - daysBack) * meshsurvey.core.history.History.DAY_MS
    /** "Sat 27 Nov 2026" in local time. */
    fun formatDay(ms: Long): String = formatDateTime(ms).take(10)
    /** Offline place names (bundled GeoNames extract) for naming history days; null if unavailable. Slow: call off the UI thread. */
    fun loadPlaces(): meshsurvey.core.history.Places? = null
    /** Default GPS source to start automatically (phone GPS on Android), or null. */
    fun defaultGps(): GpsOption? = null
    /** Whether this install can update itself (Settings → Updates), and if not, why. */
    val updateSupport: UpdateSupport get() = UpdateSupport.Unavailable("Updates are not available on this platform.")
    /**
     * Downloads [offer]'s file into app storage, checks its size and SHA-256 against update.json, and hands it to the system
     * installer. Blocking: call off the UI thread. [progress] gets 0..1. Throws with a user-readable message on failure.
     */
    fun installUpdate(offer: meshsurvey.core.update.UpdateOffer, progress: (Float) -> Unit): UpdateResult =
        throw UnsupportedOperationException("Updates are not available on this platform.")
}

/** Whether this install can download and install newer builds. */
sealed interface UpdateSupport {
    /** [platform] is the update.json file kind ("android" or "windows"); [build] is this build's CI run number. */
    data class Available(val platform: String, val build: Int) : UpdateSupport
    data class Unavailable(val reason: String) : UpdateSupport
}

/** [message] for the user; [tryAgain] = nothing was installed and the same offer should stay on screen (e.g. permission needed). */
data class UpdateResult(val message: String, val tryAgain: Boolean = false)

private val NOT_NEEDED = kotlinx.coroutines.flow.MutableStateFlow<BackgroundStatus>(BackgroundStatus.NotNeeded)

/** Android phones get the five-tab phone bar, sheets and row lists; desktop keeps tabs, tables and dialogs at any width. */
enum class UiVariant { DESKTOP, ANDROID }

/** The radios screen is "Radios" on phones and "Setup" in the Windows sidebar; say the one this build shows. */
@androidx.compose.runtime.Composable
fun radiosWhere(text: String): String =
    if (LocalUiVariant.current == UiVariant.DESKTOP) text.replace("in Radios", "in Setup") else text

/** A picked text file. [read] opens it, hands its lines to the block, and closes it again (the file is read when called). */
fun interface LineSource { fun read(block: (Sequence<String>) -> Unit) }

/** Imports a bundle file read line by line (a version 3 bundle is never held in memory whole). */
fun meshsurvey.core.export.Bundle.import(file: LineSource, store: meshsurvey.core.store.SqlStore, ownDevice: String, nowMs: Long,
                                         dryRun: Boolean = false): meshsurvey.core.export.ImportResult {
    var result: meshsurvey.core.export.ImportResult? = null
    file.read { lines -> result = import(lines, store, ownDevice, nowMs, dryRun = dryRun) }
    return result ?: meshsurvey.core.export.ImportResult(false, false, null, error = "The file could not be read")
}

/** System Back (Android); a no-op on desktop. The innermost enabled handler wins. */
@androidx.compose.runtime.Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

expect fun decodeImage(bytes: ByteArray): ImageBitmap?
/** A file bundled with the app (under src/jvmShared/resources), or null if it is missing. */
expect fun bundledBytes(path: String): ByteArray?
/** PNG bytes of [img], or null if encoding failed. */
expect fun encodePng(img: ImageBitmap): ByteArray?

/** For photographs: much smaller than PNG. No transparency. */
expect fun encodeJpeg(img: ImageBitmap): ByteArray?

/** One simulated world shared by the simulated radio and the simulated GPS. */
object SimSupport {
    val world by lazy { SimWorld(seed = 7) }
    private var location: SimulatedLocation? = null
    fun location(clock: Clock): SimulatedLocation = location ?: SimulatedLocation(world, clock).also { location = it }
    /** Simulated radio. Receiver position follows whatever GPS source is active. */
    fun link(clock: Clock, receiver: () -> Fix?, peerSendsTests: Boolean, peerRefCode: () -> Int? = { null }): RadioLink =
        SimulatedLink(world, clock, { receiver()?.let { it.lat to it.lon } }, peerSendsTests, peerRefCode)
}


/** Field Edition always-on observer on a desktop computer. */
interface AlwaysOnSupport {
    /** Closing the window hides it to the tray (notification area) and listening carries on. */
    var keepInTray: Boolean
    /** Whether "start when the computer starts" can be offered here (Windows). */
    val canStartWithComputer: Boolean
    fun startsWithComputer(): Boolean
    /** Turns starting with the computer on or off; null when done, otherwise what went wrong. */
    fun setStartWithComputer(on: Boolean): String?
    /** Started by the computer at sign-in (or with --observer): open hidden in the tray and reconnect the last USB radio. */
    val launchedAsObserver: Boolean
}


/** A release zip in memory: its file names and a way to read one. */
class FirmwareZip(val names: List<String>, val read: (String) -> ByteArray)
/** A board's bootloader drive: its folder, volume name and the Board-ID line of INFO_UF2.TXT. */
data class Uf2Drive(val path: String, val label: String, val boardId: String?)

/** Blocking calls: run them off the UI thread. Every method returns or throws a message meant for the user. */
interface FirmwareSupport {
    /** Downloads [asset] (checking its SHA-256 when the release lists one) and opens it as a zip. */
    fun download(asset: meshsurvey.core.toolkit.Firmware.Asset, progress: (Float) -> Unit): FirmwareZip
    /** Opens and closes the USB port at 1200 baud, which restarts nRF52 and RP2040 boards into their USB drive. */
    fun resetToBootloader(portName: String): String?
    fun uf2Drives(): List<Uf2Drive>
    /** Copies the file to the drive. The board restarts as soon as the last block lands, so the drive can vanish at the end. */
    fun copyToDrive(drive: Uf2Drive, fileName: String, bytes: ByteArray, progress: (Float) -> Unit): String?
}
