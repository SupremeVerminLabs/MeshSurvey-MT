package meshsurvey.android

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.io.FileIo
import meshsurvey.core.io.FileIoResult
import meshsurvey.core.engine.Edition
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.engine.Station
import meshsurvey.core.preset.FileBackupStore
import meshsurvey.core.store.AndroidSqlDriver
import meshsurvey.core.store.SqlStore
import meshsurvey.ui.JvmClock
import meshsurvey.ui.MeshSurveyApp

/** Owns the engine for the whole process and runs its 1 Hz tick independent of any activity. */

/** Largest file the terrain import reads into memory (a zip of four 1 arc-second tiles is about 100 MB). */
private const val MAX_PICKED_BYTES = 120_000_000L

class MeshSurveyApplication : Application() {
    lateinit var station: Station; private set
    val engine: SurveyEngine get() = station.primary
    lateinit var platform: AndroidPlatform; private set
    private val scope = MainScope()

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.TOOLKIT_PREALPHA) meshsurvey.core.toolkit.BuildVariant.enableToolkitPrealpha()
        station = Station(SqlStore(AndroidSqlDriver(this)), JvmClock(), Edition.LITE, BuildConfig.VERSION_NAME,
            configBackups = FileBackupStore(java.io.File(filesDir, "preset-backups")),
            simStoreFactory = { SqlStore(AndroidSqlDriver(this, "simulation.db")) })
        platform = AndroidPlatform(this, engine)
        scope.launch { while (true) { delay(1000); station.tick() } }
    }
}

class MainActivity : ComponentActivity() {
    private val app get() = application as MeshSurveyApplication
    private val fileScope = MainScope()
    /** What to write once the user picked where: bytes, or lines written as they are produced. */
    private var pendingSave: Pair<(() -> java.io.OutputStream?) -> FileIoResult<Unit>, (String?) -> Unit>? = null
    private var pendingOpen: ((String?) -> Unit)? = null
    private var pendingOpenLines: ((meshsurvey.ui.LineSource?) -> Unit)? = null
    private var pendingCopy: Pair<java.io.File, (String?) -> Unit>? = null
    private var pendingMany: ((List<meshsurvey.ui.PickedFile>) -> Unit)? = null

    /** A failed file operation is shown to the user (the callback still gets null, so no screen reports success). */
    private fun failed(what: String, reason: String) =
        android.widget.Toast.makeText(this, "$what: $reason", android.widget.Toast.LENGTH_LONG).show()

    private val saveLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val (writeTo, done) = pendingSave ?: return@registerForActivityResult
        pendingSave = null
        val uri: Uri? = r.data?.data
        if (uri == null) { done(null); return@registerForActivityResult }
        fileScope.launch {
            val result = withContext(Dispatchers.IO) { writeTo { contentResolver.openOutputStream(uri) } }
            when (result) {
                is FileIoResult.Ok -> done(uri.lastPathSegment ?: uri.toString())
                is FileIoResult.Failed -> { failed("Not saved", result.reason); done(null) }
            }
        }
    }

    private val openLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val done = pendingOpen ?: return@registerForActivityResult
        pendingOpen = null
        if (uri == null) { done(null); return@registerForActivityResult }
        fileScope.launch {
            val result = withContext(Dispatchers.IO) { FileIo.readText { contentResolver.openInputStream(uri) } }
            when (result) {
                is FileIoResult.Ok -> done(result.value)
                is FileIoResult.Failed -> { failed("Could not open the file", result.reason); done(null) }
            }
        }
    }

    private val openLinesLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val done = pendingOpenLines ?: return@registerForActivityResult
        pendingOpenLines = null
        done(uri?.let { u -> meshsurvey.ui.LineSource { read ->
            val input = contentResolver.openInputStream(u) ?: throw java.io.IOException("the app that owns this file did not open it for reading")
            input.bufferedReader(Charsets.UTF_8).useLines(read)
        } })
    }

    private val manyLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val done = pendingMany ?: return@registerForActivityResult
        pendingMany = null
        done(uris.map { uri ->
            val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null } ?: (uri.lastPathSegment ?: "file")
            meshsurvey.ui.PickedFile(name) {
                val size = runCatching { contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null } }.getOrNull()
                // terrain files are at most a few tens of MB each; a larger pick (a big zip) would exhaust the app's memory
                if (size != null && size > MAX_PICKED_BYTES) throw java.io.IOException("file too large (${size / 1_000_000} MB; at most ${MAX_PICKED_BYTES / 1_000_000} MB, import fewer tiles at a time)")
                val input = contentResolver.openInputStream(uri) ?: throw java.io.IOException("could not open the file")
                input.use { s ->
                    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024)
                    while (true) { val k = s.read(buf); if (k < 0) break; out.write(buf, 0, k)
                        if (out.size() > MAX_PICKED_BYTES) throw java.io.IOException("file too large (at most ${MAX_PICKED_BYTES / 1_000_000} MB)") }
                    out.toByteArray()
                }
            }
        })
    }

    private val copyLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val (dest, done) = pendingCopy ?: return@registerForActivityResult
        pendingCopy = null
        if (uri == null) { done(null); return@registerForActivityResult }
        Thread {
            val r = FileIo.copy({ contentResolver.openInputStream(uri) }, dest)
            runOnUiThread {
                if (r is FileIoResult.Failed) failed("Could not copy the map file", r.reason)
                done(if (r is FileIoResult.Ok) dest.absolutePath else null)
            }
        }.start()
    }

    // The answer to the first permission request can make phone GPS and the service's location type possible.
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { app.platform.onForeground() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) { perms += Manifest.permission.BLUETOOTH_SCAN; perms += Manifest.permission.BLUETOOTH_CONNECT }
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        permLauncher.launch(perms.toTypedArray())

        app.platform.fileUi = object : AndroidPlatform.FileUi {
            override fun saveBytes(name: String, mime: String, bytes: ByteArray, done: (String?) -> Unit) =
                save({ open -> FileIo.write(open, bytes) }, name, mime, done)
            override fun saveLines(name: String, mime: String, write: ((String) -> Unit) -> Unit, done: (String?) -> Unit) =
                save({ open -> FileIo.writeLines(open, write) }, name, mime, done)
            private fun save(writeTo: (() -> java.io.OutputStream?) -> FileIoResult<Unit>, name: String, mime: String, done: (String?) -> Unit) {
                pendingSave = writeTo to done
                saveLauncher.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(mime).putExtra(Intent.EXTRA_TITLE, name))
            }
            override fun open(done: (String?) -> Unit) { pendingOpen = done; openLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }
            override fun openLines(done: (meshsurvey.ui.LineSource?) -> Unit) { pendingOpenLines = done; openLinesLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }
            override fun copyIn(dest: java.io.File, done: (String?) -> Unit) { pendingCopy = dest to done; copyLauncher.launch(arrayOf("*/*")) }
            override fun openMany(done: (List<meshsurvey.ui.PickedFile>) -> Unit) { pendingMany = done; manyLauncher.launch(arrayOf("*/*")) }
        }
        // Android 15 draws apps edge to edge; the UI pads itself by the system bars and keyboard (WindowInsets.safeDrawing)
        enableEdgeToEdge()
        app.platform.barsUi = { dark ->
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).run {
                isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
            }
        }
        app.platform.screenOnUi = { on ->
            if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        setContent { MeshSurveyApp(app.station, app.platform, runTickLoop = false) }
    }

    /** No unattended transmission: leaving the screen stops automated tests. Passive logging continues. */
    override fun onStop() { super.onStop(); app.station.onAppBackground() }
    override fun onStart() { super.onStart(); app.station.onAppForeground(); app.platform.onForeground() }

    override fun onDestroy() {
        fileScope.cancel()
        app.platform.screenOnUi = null // the window is going away
        super.onDestroy()
    }
}

/**
 * Keeps the process alive for passive logging while the user has a radio connected, including with the
 * screen locked. Holds a partial wake lock so BLE callbacks, GPS and the 1 Hz engine tick keep running
 * under Doze. Never transmits by itself; automated tests stop when the activity leaves the screen.
 */
class SurveyService : Service() {
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private val platform get() = (application as MeshSurveyApplication).platform
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_CONNECTED = "connectedDevice"
        const val EXTRA_LOCATION = "location"
        const val EXTRA_TOKEN = "token"
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        platform.onServiceStopped()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val token = intent?.getLongExtra(EXTRA_TOKEN, -1L) ?: -1L
        // Only the types whose prerequisites are met (chosen by BackgroundPlan): asking for location without location
        // permission makes Android refuse the whole service (audit IND-02).
        val connected = intent?.getBooleanExtra(EXTRA_CONNECTED, true) ?: true
        val location = intent?.getBooleanExtra(EXTRA_LOCATION, false) ?: false
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("survey", "Passive logging", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "survey")
            .setSmallIcon(if (BuildConfig.TOOLKIT_PREALPHA) R.drawable.ic_stat_meshsurvey else android.R.drawable.ic_menu_mylocation)
            .setContentTitle("MeshSurvey is logging receptions")
            .setContentText(if (location) "Passive logging continues with the screen locked. Disconnect in the app to stop."
                else "Logging continues with the screen locked, without phone positions. Disconnect in the app to stop.")
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                var types = 0
                if (connected) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                if (location) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                startForeground(1, n, types)
            } else startForeground(1, n)
        } catch (e: Exception) {
            platform.onServiceFailed(token, "Android refused it (${e.javaClass.simpleName}: ${e.message}).")
            stopSelf(); return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MeshSurvey:logging").apply { setReferenceCounted(false); acquire() }
        }
        platform.onServiceStarted(token, location)
        return START_NOT_STICKY
    }
}
