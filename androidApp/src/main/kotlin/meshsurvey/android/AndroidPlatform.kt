package meshsurvey.android

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import meshsurvey.core.background.BackgroundPlan
import meshsurvey.core.background.BackgroundStatus
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.map.MbTiles
import meshsurvey.core.store.AndroidSqlDriver
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.radio.StreamLinkBase
import meshsurvey.core.radio.TcpLink
import meshsurvey.ui.ConnectionOption
import meshsurvey.ui.Formats
import meshsurvey.ui.GpsOption
import meshsurvey.ui.PlatformServices
import meshsurvey.ui.SIM_GPS_ID
import meshsurvey.ui.SimGps
import meshsurvey.ui.TileDiskCache
import meshsurvey.ui.UpdateDownload
import meshsurvey.ui.UpdateResult
import meshsurvey.ui.UpdateSupport
import meshsurvey.core.update.UpdateOffer
import java.io.File
import java.io.InputStream
import java.io.OutputStream

private val mainHandler = Handler(Looper.getMainLooper())
private const val PHONE_GPS_ID = "phone"
private const val START_TIMEOUT_MS = 15_000L
private val post: (Runnable) -> Unit = { mainHandler.post(it) }

@SuppressLint("MissingPermission")
class AndroidPlatform(private val app: Context, private val engine: SurveyEngine) : PlatformServices {
    override val platformName = "Android ${android.os.Build.VERSION.RELEASE}"
    override val uiVariant = meshsurvey.ui.UiVariant.ANDROID
    private val tiles = TileDiskCache(File(app.cacheDir, "tiles"), "MeshSurvey/0.1.0 (Android; Meshtastic RF survey tool)", File(app.filesDir, "offline-maps")) { openMbtiles(it) }
    private val simGps = SimGps(engine.clock, post)
    private var locListener: LocationListener? = null
    /** Callbacks of the selected phone GPS, so updates can start once location permission is granted later. */
    private var phoneGpsCallbacks: Pair<(Fix) -> Unit, (String) -> Unit>? = null
    /** Set by MainActivity: launches a document picker. */
    var fileUi: FileUi? = null
    /** Set by the activity: status/navigation bar icons dark or light to match the app's theme (not the phone's). */
    var barsUi: ((darkApp: Boolean) -> Unit)? = null
    override fun setDarkSystemBars(dark: Boolean) { barsUi?.invoke(dark) }
    private var screenOn = false
    /** Set by the activity; applies the wanted state straight away (the activity is recreated on rotation and the like). */
    var screenOnUi: ((Boolean) -> Unit)? = null
        set(v) { field = v; v?.invoke(screenOn) }
    override val canKeepScreenOn: Boolean get() = true
    override fun setKeepScreenOn(on: Boolean) { screenOn = on; screenOnUi?.invoke(on) }
    // Toolkit link cues: system tones on the notification stream (follows the phone's volume and Do Not Disturb). No permission needed.
    override fun playCue(back: Boolean) {
        try {
            val tg = android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 80)
            tg.startTone(if (back) android.media.ToneGenerator.TONE_PROP_ACK else android.media.ToneGenerator.TONE_PROP_NACK, 400)
            Handler(Looper.getMainLooper()).postDelayed({ tg.release() }, 600)
        } catch (_: RuntimeException) { }
    }
    override fun compassHeadings() = AndroidCompass.headings(app) { engine.fix.value }

    interface FileUi {
        fun save(name: String, mime: String, text: String, done: (String?) -> Unit) = saveBytes(name, mime, text.encodeToByteArray(), done)
        fun saveBytes(name: String, mime: String, bytes: ByteArray, done: (String?) -> Unit)
        fun open(done: (String?) -> Unit)
        /** Large text written line by line (full bundles). */
        fun saveLines(name: String, mime: String, write: ((String) -> Unit) -> Unit, done: (String?) -> Unit)
        /** A picked document read line by line when used. */
        fun openLines(done: (meshsurvey.ui.LineSource?) -> Unit)
        /** Picks a document and copies it to [dest]; returns the destination path. */
        fun copyIn(dest: File, done: (String?) -> Unit)
        /** Picks one or more documents (terrain imports). */
        fun openMany(done: (List<meshsurvey.ui.PickedFile>) -> Unit) = done(emptyList())
    }

    override suspend fun discoverConnections(): List<ConnectionOption> {
        val list = ArrayList<ConnectionOption>()
        val bt = (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (bt == null || !bt.isEnabled) {
            list += ConnectionOption("ble:none", LinkKind.BLE, "Bluetooth is off", available = false)
        } else {
            val found = LinkedHashMap<String, String>()
            /** Address -> protocol, when the scan saw which service the radio advertises. */
            val seenAs = HashMap<String, meshsurvey.core.radio.MeshProtocol>()
            /** Addresses heard in this search. */
            val seen = HashSet<String>()
            // Android 12+: reading paired devices needs Nearby Devices. Without it this throws, which used to abort the whole
            // search, so USB and TCP radios were not listed either.
            try { bt.bondedDevices?.forEach { found[it.address] = (it.name?.trim()?.ifEmpty { null } ?: "Radio") + " (paired)" } } catch (_: SecurityException) {}
            val scanner = try { bt.bluetoothLeScanner } catch (_: SecurityException) { null }
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, r: ScanResult) {
                    val uuids = r.scanRecord?.serviceUuids.orEmpty().map { it.uuid }
                    // Decided by the service the radio advertises, never by its name (a RAK board can run either firmware).
                    val p = when {
                        BleLink.NUS_SERVICE in uuids -> meshsurvey.core.radio.MeshProtocol.MESHCORE
                        BleLink.SERVICE in uuids -> meshsurvey.core.radio.MeshProtocol.MESHTASTIC
                        else -> seenAs[r.device.address]   // a scan reply without the service list: keep what an earlier one said
                    }
                    if (p != null) seenAs[r.device.address] = p
                    seen += r.device.address
                    // A freshly flashed MeshCore radio can advertise with no name, or just "MeshCore-": still listed, by its service.
                    val nm = listOfNotNull(r.device.name, r.scanRecord?.deviceName).map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.equals("MeshCore-", true) }
                    found.putIfAbsent(r.device.address, (nm ?: p?.let { "${it.label} radio (no name)" } ?: "Radio") + " ${r.rssi} dBm")
                }
            }
            try {
                scanner?.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleLink.SERVICE)).build(),
                    ScanFilter.Builder().setServiceUuid(ParcelUuid(BleLink.NUS_SERVICE)).build()),
                    ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
                delay(4000)
            } catch (e: SecurityException) {
                list += ConnectionOption("ble:perm", LinkKind.BLE, "Bluetooth permission missing", available = false, note = e.message)
            } finally { try { scanner?.stopScan(cb) } catch (_: Exception) {} }
            // MeshCore companion firmware names itself "MeshCore-<name>": a paired radio that did not advertise in this search is
            // still labelled by it (the connect step reads the radio's own services and corrects a stale name).
            found.forEach { (addr, label) -> if (seenAs[addr] == null && label.startsWith("MeshCore", ignoreCase = true)) seenAs[addr] = meshsurvey.core.radio.MeshProtocol.MESHCORE }
            found.forEach { (addr, label) ->
                val note = when (seenAs[addr]) {
                    meshsurvey.core.radio.MeshProtocol.MESHCORE -> "MeshCore companion radio (pings from the Pings screen). Close the MeshCore app first. " +
                        "Android asks to pair: enter the PIN shown on the radio (123456 on radios without a screen)."
                    meshsurvey.core.radio.MeshProtocol.MESHTASTIC -> "Close the official Meshtastic app first: a node accepts one Bluetooth client at a time."
                    null -> if (addr in seen) "Meshtastic or MeshCore, detected when connecting." else
                        "Paired, but not seen in this search: it may be off, out of range, or connected to another app. " +
                        "Meshtastic or MeshCore, detected when connecting."
                }
                list += ConnectionOption("ble:$addr", LinkKind.BLE, seenAs[addr]?.let { "$label · ${it.label}" } ?: label,
                    note = note, foundNow = addr in seen, protocol = seenAs[addr])
            }
        }
        val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
        UsbSerialProber.getDefaultProber().findAllDrivers(usb).forEachIndexed { i, d ->
            list += ConnectionOption("usb:$i", LinkKind.SERIAL, "${d.device.productName ?: "USB serial"} (${d.device.deviceName})",
                note = if (usb.hasPermission(d.device)) null else "Android will ask for USB permission on connect", foundNow = true)
        }
        list += ConnectionOption("tcp", LinkKind.TCP, "Network node (enter host above)", needsHost = true)
        list += ConnectionOption("sim", LinkKind.SIMULATED, "Simulated radio (development only, data marked SIMULATED)")
        return list
    }

    override fun openLink(option: ConnectionOption, host: String?): RadioLink = when (option.kind) {
        LinkKind.BLE -> BleLink(app, option.id.removePrefix("ble:"), option.label, advertised = option.protocol)
        LinkKind.SERIAL -> {
            val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
            val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usb).getOrNull(option.id.removePrefix("usb:").toInt())
                ?: throw IllegalStateException("USB device no longer attached")
            if (!usb.hasPermission(driver.device)) {
                usb.requestPermission(driver.device, PendingIntent.getBroadcast(app, 0, Intent("meshsurvey.USB_PERMISSION").setPackage(app.packageName),
                    PendingIntent.FLAG_IMMUTABLE))
                throw IllegalStateException("Grant USB permission, then press Connect again")
            }
            UsbSerialLink(usb, driver.ports.first(), option.label)
        }
        LinkKind.TCP -> {
            TcpLink.forAddress(host.orEmpty(), post)
        }
        LinkKind.SIMULATED -> throw IllegalStateException("handled by shared UI")
    }

    override fun gpsOptions() = listOf(
        GpsOption(PHONE_GPS_ID, "Phone GPS", note = "Accuracy is Android's reported horizontal accuracy (68% confidence radius)."),
        GpsOption(SIM_GPS_ID, "Simulated position (development only)"),
    )

    override fun startGps(option: GpsOption, manual: Triple<Double, Double, Double?>?, onFix: (Fix) -> Unit, onStatus: (String) -> Unit) {
        stopGpsUpdates()
        phoneGpsSelected = option.id == PHONE_GPS_ID
        applyBackground() // the service's location type follows the GPS source (IND-02)
        if (option.id == SIM_GPS_ID) { phoneGpsCallbacks = null; simGps.start(onFix); onStatus("Simulated GPS — not a real position"); return }
        phoneGpsCallbacks = onFix to onStatus
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val l = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                @Suppress("DEPRECATION")
                val mock = if (android.os.Build.VERSION.SDK_INT >= 31) loc.isMock else loc.isFromMockProvider
                // Fix age is derived from elapsedRealtimeNanos (when the fix was computed), never from loc.time,
                // so cached or delayed locations are correctly treated as old.
                onFix(Fix(loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
                    if (loc.hasAltitude()) loc.altitude else null, loc.time, loc.elapsedRealtimeNanos / 1_000_000 + monoOffset(),
                    if (mock) FixSource.MOCK else FixSource.GPS))
                onStatus("Phone GPS")
            }
            override fun onProviderDisabled(provider: String) { onStatus("Location is turned off") }
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("old API") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, l, Looper.getMainLooper())
            locListener = l; onStatus("Waiting for GPS fix…")
        } catch (e: SecurityException) { onStatus("Location permission missing") }
    }

    /** Fix.monotonicMs must share the engine clock's timebase (System.nanoTime), not elapsedRealtime. */
    private fun monoOffset(): Long = engine.clock.monotonicMs() - android.os.SystemClock.elapsedRealtimeNanos() / 1_000_000

    override fun stopGps() {
        stopGpsUpdates()
        phoneGpsCallbacks = null
        if (phoneGpsSelected) { phoneGpsSelected = false; applyBackground() }
    }

    private fun stopGpsUpdates() {
        simGps.stop()
        locListener?.let { (app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(it) }
        locListener = null
    }

    override fun saveText(suggestedName: String, mime: String, text: String, done: (String?) -> Unit) =
        fileUi?.save(suggestedName, mime, text, done) ?: done(null)

    override fun saveBytes(suggestedName: String, mime: String, bytes: ByteArray, done: (String?) -> Unit) =
        fileUi?.saveBytes(suggestedName, mime, bytes, done) ?: done(null)

    override fun openText(done: (String?) -> Unit) = fileUi?.open(done) ?: done(null)
    override fun saveLines(suggestedName: String, mime: String, write: ((String) -> Unit) -> Unit, done: (String?) -> Unit) =
        fileUi?.saveLines(suggestedName, mime, write, done) ?: done(null)
    override fun openLines(done: (meshsurvey.ui.LineSource?) -> Unit) = fileUi?.openLines(done) ?: done(null)
    override fun openFiles(done: (List<meshsurvey.ui.PickedFile>) -> Unit) = fileUi?.openMany(done) ?: done(emptyList())
    override val canViewInAr: Boolean get() = true
    override fun viewModelInAr(name: String, glb: ByteArray): String? = try {
        val dir = File(app.cacheDir, "ar").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, "build.glb").apply { writeBytes(glb) }
        val uri = androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".arfiles", f)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/gltf-binary")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (view.resolveActivity(app.packageManager) == null) {
            "No app on this phone opens 3D models yet. An AR viewer that opens .glb files (for example a 3D or AR model viewer " +
                "from the Play Store) shows the build at real size; until then use the 3D view, or save the model."
        } else {
            app.startActivity(Intent.createChooser(view, "Open $name in").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); null
        }
    } catch (e: Exception) { "Couldn't open the model: ${e.message ?: e}" }
    override val hardwarePacks: meshsurvey.ui.builder.HardwarePackStore = meshsurvey.ui.builder.FilePackStore(File(app.filesDir, "hardware-packs"))
    override val terrain: meshsurvey.ui.TerrainStore = meshsurvey.ui.autoFetching(meshsurvey.ui.FileTerrainStore(File(app.filesDir, "terrain"),
        "MeshSurvey (Android; terrain for coverage prediction)"))
    override val predictionWorkers: Int get() = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 6)
    override val reducedMotion: Boolean get() = runCatching {
        android.provider.Settings.Global.getFloat(app.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    override fun openSourceTransport(transport: meshsurvey.core.sources.SourceTransport, address: String, baud: Int, defaultPort: Int?):
        meshsurvey.core.sources.ReceiveTransport = when (transport) {
        meshsurvey.core.sources.SourceTransport.TCP -> meshsurvey.core.sources.TcpReceive.parse(address, defaultPort).let { (h, p) -> meshsurvey.core.sources.TcpReceive(h, p, post) }
        meshsurvey.core.sources.SourceTransport.UDP -> meshsurvey.core.sources.UdpReceive.parse(address, defaultPort).let { (g, p) ->
            if (g == null) meshsurvey.core.sources.UdpReceive(p, null, post) else {
                val wifi = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                val lock = wifi.createMulticastLock("meshsurvey-source").apply { setReferenceCounted(false) }
                meshsurvey.core.sources.UdpReceive(p, g, post, beforeOpen = { lock.acquire() }, afterClose = { if (lock.isHeld) lock.release() })
            }
        }
        meshsurvey.core.sources.SourceTransport.SERIAL -> {
            val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
            val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usb).getOrNull(address.removePrefix("usb:").toIntOrNull() ?: -1)
                ?: throw IllegalStateException("USB device no longer attached")
            if (!usb.hasPermission(driver.device)) {
                usb.requestPermission(driver.device, PendingIntent.getBroadcast(app, 0, Intent("meshsurvey.USB_PERMISSION").setPackage(app.packageName),
                    PendingIntent.FLAG_IMMUTABLE))
                throw IllegalStateException("Grant USB permission, then press Start again")
            }
            UsbSerialReceive(usb, driver.ports.first(), driver.device.productName ?: "USB serial", baud)
        }
        meshsurvey.core.sources.SourceTransport.BLE -> {
            val addr = address.trim().ifEmpty { throw IllegalStateException("Pick a Bluetooth device") }
            BleReceive(app, addr, bleNames[addr] ?: addr)
        }
        else -> throw IllegalStateException("${transport.label} sources are not available on Android yet")
    }

    private val bleNames = HashMap<String, String>()

    /** Paired devices plus a short scan for devices advertising the BLE KISS or Nordic UART service. Listing only. */
    override suspend fun sourceBleDevices(): List<Pair<String, String>> {
        val bt = (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return emptyList()
        if (!bt.isEnabled) return emptyList()
        val found = LinkedHashMap<String, String>()
        try { bt.bondedDevices?.forEach { found[it.address] = (it.name?.trim()?.ifEmpty { null } ?: it.address) + " (paired)" } } catch (_: SecurityException) {}
        val scanner = try { bt.bluetoothLeScanner } catch (_: SecurityException) { null }
        val wanted = setOf(BleReceive.KISS_SERVICE, BleLink.NUS_SERVICE)
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, r: ScanResult) {
                val uuids = r.scanRecord?.serviceUuids.orEmpty().map { it.uuid }
                if (uuids.none { it in wanted }) return
                val kind = if (BleReceive.KISS_SERVICE in uuids) "BLE KISS" else "Nordic UART"
                val nm = listOfNotNull(r.device.name, r.scanRecord?.deviceName).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: r.device.address
                found["${r.device.address}"] = "$nm · $kind · ${r.rssi} dBm"
            }
        }
        try {
            scanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
            kotlinx.coroutines.delay(4000)
        } catch (_: SecurityException) {
        } finally { try { scanner?.stopScan(cb) } catch (_: Exception) {} }
        found.forEach { (a, l) -> bleNames[a] = l.substringBefore(" · ").removeSuffix(" (paired)") }
        return found.toList()
    }

    override fun sourceSerialPorts(): List<Pair<String, String>> {
        val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
        return UsbSerialProber.getDefaultProber().findAllDrivers(usb).mapIndexed { i, d -> "usb:$i" to "${d.device.productName ?: "USB serial"} (${d.device.deviceName})" }
    }

    override fun pickMbtiles(done: (String?) -> Unit) {
        // SQLite cannot open a content:// URI, so the chosen file is copied into app storage.
        val dir = File(app.filesDir, "maps").apply { mkdirs() }
        fileUi?.copyIn(File(dir, "map-${System.currentTimeMillis()}.mbtiles"), done) ?: done(null)
    }

    override fun openMbtiles(path: String): MbTiles? =
        try { if (File(path).isFile) MbTiles(AndroidSqlDriver.openReadOnly(path)) else null } catch (_: Exception) { null }

    override fun retainMbtiles(path: String?) = tiles.retainMbtiles(path)
    override val managesMbtilesCopies = true
    override fun removeUnusedMbtiles(activePath: String?): Int {
        val active = activePath?.let { File(it).canonicalFile }
        val dir = File(app.filesDir, "maps")
        val canonicalDir = dir.canonicalFile
        val managedName = Regex("map-[0-9]+\\.mbtiles")
        return dir.listFiles().orEmpty().count { file ->
            if (!managedName.matches(file.name) || !file.isFile) return@count false
            val canonical = file.canonicalFile
            canonical == File(canonicalDir, file.name) && canonical != active && tiles.removeMbtiles(file)
        }
    }

    override suspend fun tileBytes(url: String, offlineOnly: Boolean) = tiles.bytes(url, offlineOnly)
    override fun offlineTileSaved(url: String) = tiles.savedState(url)
    override suspend fun saveOfflineTile(areaId: Long, url: String) = tiles.saveOffline(areaId, url)
    override fun deleteOfflineArea(areaId: Long) = tiles.deleteOffline(areaId)
    override fun formatTime(ms: Long) = Formats.time(ms)
    override fun formatDateTime(ms: Long) = Formats.dateTime(ms)
    override fun formatDay(ms: Long) = Formats.day(ms)
    override fun httpPost(url: String, body: String) = meshsurvey.ui.Http.post(url, body)
    override fun httpGet(url: String) = meshsurvey.ui.Http.get(url)
    override fun utcOffsetMs(ms: Long) = Formats.utcOffsetMs(ms)
    override fun localDayStart(ms: Long, daysBack: Long) = Formats.localDayStart(ms, daysBack)
    override fun loadPlaces() = runCatching { Formats.places(app.assets.open("places/places.tsv.gz")) }.getOrNull()

    // ---- In-app updates (Settings → Updates; only when the user asks) ----
    override val updateSupport: UpdateSupport get() = when {
        meshsurvey.core.toolkit.BuildVariant.updatesBlocked != null ->
            UpdateSupport.Unavailable(meshsurvey.core.toolkit.BuildVariant.updatesBlocked!!)
        BuildConfig.DEBUG -> UpdateSupport.Unavailable("This is a debug build, signed with the public test key. Android installs an " +
            "update only if it has the same signing key, so install an alpha or beta (release) build to get updates.")
        BuildConfig.VERSION_CODE <= 1 -> UpdateSupport.Unavailable("This build has no CI build number (local build), so it cannot " +
            "tell which builds are newer.")
        else -> UpdateSupport.Available("android", BuildConfig.VERSION_CODE)
    }

    override fun installUpdate(offer: UpdateOffer, progress: (Float) -> Unit): UpdateResult {
        meshsurvey.core.toolkit.BuildVariant.updatesBlocked?.let { return UpdateResult(it) }
        // The user allows "Install unknown apps" for MeshSurvey once. Ask before downloading anything.
        if (!app.packageManager.canRequestPackageInstalls()) {
            app.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return UpdateResult("Allow MeshSurvey to install apps in the screen that opened, come back, then tap " +
                "Download and install again.", tryAgain = true)
        }
        // the bar: downloading fills 0..90 %, handing the file to Android's installer the last 10 %
        val apk = UpdateDownload.fetch(offer, File(app.cacheDir, "updates")) { progress(it * 0.9f) }
        return SessionInstall.install(app, apk) { progress(0.9f + it * 0.1f) }
    }

    // ---- Background logging (foreground service), audit IND-02 ----
    private var surveyActive = false
    private var phoneGpsSelected = false
    private var lastPlan: BackgroundPlan.Plan? = null
    private var startToken = 0L
    private val bg = MutableStateFlow<BackgroundStatus>(BackgroundStatus.Off)
    override val backgroundStatus: StateFlow<BackgroundStatus> get() = bg

    /** Started on the user's Connect (app visible, so Android allows it) and kept through reconnects until Disconnect. */
    override fun onSurveyActive(active: Boolean) { surveyActive = active; applyBackground() }

    override fun retryBackground() = applyBackground(force = true)

    /** The activity came to the screen: permissions may have changed in Settings, and a failed start can be retried now. */
    fun onForeground() {
        // Phone GPS was chosen while location was denied, and permission has been granted since (dialog or Settings):
        // start the location updates now, instead of only re-planning the service with the location type.
        val cb = phoneGpsCallbacks
        if (phoneGpsSelected && locListener == null && cb != null &&
            (granted(android.Manifest.permission.ACCESS_FINE_LOCATION) || granted(android.Manifest.permission.ACCESS_COARSE_LOCATION)))
            startGps(gpsOptions().first { it.id == PHONE_GPS_ID }, null, cb.first, cb.second)
        applyBackground(force = bg.value is BackgroundStatus.Failed)
    }

    private fun granted(p: String) = app.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun planInputs(): BackgroundPlan.Inputs {
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val sdk = android.os.Build.VERSION.SDK_INT
        return BackgroundPlan.Inputs(
            active = surveyActive,
            phoneGps = phoneGpsSelected,
            locationGranted = granted(android.Manifest.permission.ACCESS_FINE_LOCATION) || granted(android.Manifest.permission.ACCESS_COARSE_LOCATION),
            locationEnabled = if (android.os.Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled else true,
            bluetoothConnectGranted = sdk < 31 || granted(android.Manifest.permission.BLUETOOTH_CONNECT),
            networkStateDeclared = granted(android.Manifest.permission.CHANGE_NETWORK_STATE), // install-time, from the manifest
            sdk = sdk,
        )
    }

    private fun applyBackground(force: Boolean = false) {
        val i = Intent(app, SurveyService::class.java)
        val plan = BackgroundPlan.plan(planInputs())
        if (plan == null) {
            lastPlan = null
            if (bg.value != BackgroundStatus.Off) { runCatching { app.stopService(i) }; bg.value = BackgroundStatus.Off }
            return
        }
        if (!plan.canStart) {
            lastPlan = plan
            runCatching { app.stopService(i) }
            fail(plan.problem ?: "Android does not allow it with the current permissions.")
            return
        }
        val current = bg.value
        if (!force && plan == lastPlan && (current is BackgroundStatus.Running || current == BackgroundStatus.Starting)) return
        lastPlan = plan
        val token = ++startToken
        bg.value = BackgroundStatus.Starting
        i.putExtra(SurveyService.EXTRA_CONNECTED, plan.connectedDevice).putExtra(SurveyService.EXTRA_LOCATION, plan.location)
            .putExtra(SurveyService.EXTRA_TOKEN, token)
        try { app.startForegroundService(i) } catch (e: Exception) {
            fail("Android refused to start it (${e.javaClass.simpleName}: ${e.message})."); return
        }
        // The service confirms; no answer means Android never ran it.
        mainHandler.postDelayed({ if (startToken == token && bg.value == BackgroundStatus.Starting)
            fail("Android did not start it within ${START_TIMEOUT_MS / 1000} s.") }, START_TIMEOUT_MS)
    }

    private fun fail(reason: String) {
        val wasFailed = bg.value is BackgroundStatus.Failed
        bg.value = BackgroundStatus.Failed(reason)
        if (!wasFailed) engine.event("Background logging is not running: $reason")
    }

    /** Called by [SurveyService] on the main thread. */
    internal fun onServiceStarted(token: Long, location: Boolean) {
        if (token != startToken || !surveyActive) return
        bg.value = BackgroundStatus.Running(location, lastPlan?.warnings.orEmpty())
    }
    internal fun onServiceFailed(token: Long, reason: String) { if (token == startToken && surveyActive) fail(reason) }
    /** The service went away. Expected after Disconnect; otherwise Android stopped it and logging can stop with the screen locked. */
    internal fun onServiceStopped() {
        if (surveyActive && bg.value is BackgroundStatus.Running) fail("Android stopped it.")
    }

    override fun openAppSettings(): Boolean = try {
        app.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", app.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: Exception) { false }

    override fun openBatterySettings(): Boolean = try {
        app.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: Exception) { false }

    override fun defaultGps(): GpsOption? = gpsOptions().first()
}

/** A USB serial port read by a passive source (docs/SOURCES.md). Read only: no wake-up burst, no writes at all. */
class UsbSerialReceive(private val usb: UsbManager, private val port: UsbSerialPort, label: String, private val baud: Int) :
    meshsurvey.core.sources.StreamReceiveBase(post) {
    override val transport = meshsurvey.core.sources.SourceTransport.SERIAL
    override val description = "USB $label at $baud"

    override fun openInput(): InputStream {
        val conn = usb.openDevice(port.driver.device) ?: throw IllegalStateException("Cannot open USB device")
        port.open(conn)
        port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        runCatching { port.dtr = true }     // nRF52 native USB sends nothing until DTR is raised; a control line, not data
        return object : InputStream() {
            private val buf = ByteArray(1024)
            override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = port.read(buf, 1000)
                if (n <= 0) return 0
                val c = minOf(n, len); System.arraycopy(buf, 0, b, off, c); return c
            }
        }
    }

    override fun closeTransport() { try { port.close() } catch (_: Exception) {} }
}

/** Meshtastic over USB serial on Android (usb-serial-for-android drivers: CP210x, CH34x, FTDI, CDC-ACM). */
class UsbSerialLink(private val usb: UsbManager, private val port: UsbSerialPort, label: String) : StreamLinkBase(post) {
    override val kind = LinkKind.SERIAL
    override val description = "USB $label"

    override fun openStreams(): Pair<InputStream, OutputStream> {
        val conn = usb.openDevice(port.driver.device) ?: throw IllegalStateException("Cannot open USB device")
        port.open(conn)
        port.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        port.dtr = true; port.rts = true
        val input = object : InputStream() {
            private val buf = ByteArray(1024)
            override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = port.read(buf, 1000)
                if (n <= 0) return 0
                val c = minOf(n, len); System.arraycopy(buf, 0, b, off, c); return c
            }
        }
        val output = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray) = port.write(b, 2000)
            override fun write(b: ByteArray, off: Int, len: Int) = port.write(b.copyOfRange(off, off + len), 2000)
        }
        return input to output
    }

    override fun afterOpen(out: OutputStream) { out.write(ByteArray(32) { 0xC3.toByte() }); Thread.sleep(100) }
    override fun closeTransport() { try { port.close() } catch (_: Exception) {} }
}
