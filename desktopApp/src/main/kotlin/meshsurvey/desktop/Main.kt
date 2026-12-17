package meshsurvey.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import meshsurvey.core.engine.Edition
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.engine.Station
import meshsurvey.core.preset.FileBackupStore
import meshsurvey.core.store.DataDirLock
import meshsurvey.core.store.JdbcSqlDriver
import meshsurvey.core.store.SqlStore
import meshsurvey.ui.JvmClock
import meshsurvey.ui.MeshSurveyApp
import java.io.File
import kotlin.system.exitProcess

val APP_VERSION: String = System.getProperty("meshsurvey.version") ?: MainMarker::class.java.`package`?.implementationVersion ?: "0.1.0"
private object MainMarker

fun main(args: Array<String>) {
    // Pre-alpha toolkit build (set by the launcher from the Gradle property): own data folder, no updates, no community writes.
    if (System.getProperty("meshsurvey.toolkit") == "true") meshsurvey.core.toolkit.BuildVariant.enableToolkitPrealpha()
    // Used by CI on the *installed* app to prove the bundled runtime has everything it needs.
    val st = args.indexOf("--self-test")
    if (st >= 0) exitProcess(SelfTest.run(File(args.getOrNull(st + 1) ?: "meshsurvey-selftest.json")))
    // Used by CI to render the UI with simulated data for layout and contrast review.
    val rs = args.indexOf("--render-screens")
    if (rs >= 0) exitProcess(Screens.run(File(args.getOrNull(rs + 1) ?: "screens")))
    // Bench checks of USB-connected radios for the hardware validation list (see Bench.kt and docs/HARDWARE_SESSION.md)
    if ("--bench" in args) exitProcess(Bench.run(args.toList()))
    // Developer helper: turn SVG pictures into PNG (see Rasterize.kt)
    if ("--rasterize-svg" in args) exitProcess(Rasterize.run(args.toList()))

    val home = File(System.getProperty("meshsurvey.home") ?: (System.getProperty("user.home") + File.separator + defaultHomeName())).apply { mkdirs() }
    // The Windows launcher has no console, so write any crash to a file the user can send us.
    val crashLog = File(home, "crash.log")
    fun logCrash(where: String, e: Throwable) = runCatching {
        crashLog.appendText("=== ${java.time.Instant.now()} MeshSurvey $APP_VERSION ($where) ===\n${e.stackTraceToString()}\n")
    }
    Thread.setDefaultUncaughtExceptionHandler { t, e -> logCrash("thread ${t.name}", e) }
    // One app per data folder, taken before the database is opened: opening it runs startup recovery, which would mark a
    // survey that another running copy is still recording as interrupted (audit IND-01).
    when (val lock = DataDirLock.acquireWaiting(home)) {
        is DataDirLock.Result.Acquired -> HeldLock.lock = lock.lock
        is DataDirLock.Result.Busy -> refuseLaunch(home, "MeshSurvey is already running",
            "MeshSurvey is already open on this computer, using the data folder\n${lock.dir}\n\n" +
                "Only one copy can use that folder at a time, so recordings stay intact. Switch to the open window " +
                "(check the taskbar), or close it first and then start MeshSurvey again.")
        is DataDirLock.Result.Failed -> refuseLaunch(home, "MeshSurvey cannot start",
            "MeshSurvey could not lock its data folder\n${lock.dir}\n(${lock.reason}).\n\n" +
                "To protect your recordings it will not open the database without that lock. Check that the folder " +
                "is on a local drive you can write to.")
    }
    try { runApp(home, observer = "--observer" in args && meshsurvey.core.toolkit.BuildVariant.fieldEdition) } catch (e: Throwable) { logCrash("startup", e); throw e }
}

/** The stable app keeps its data in ~/.meshsurvey; the pre-alpha toolkit in ~/.meshsurvey-toolkit, so it never opens the stable database. */
internal fun defaultHomeName(): String = if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha) ".meshsurvey-toolkit" else ".meshsurvey"

/** Keeps the lock reachable for the life of the process (an unreachable file handle can be closed by the runtime). */
private object HeldLock { @Volatile var lock: DataDirLock? = null }

/** Second launch: record it (the Windows launcher has no console), tell the user, and exit without touching the store. */
private fun refuseLaunch(home: File, title: String, message: String): Nothing {
    runCatching { File(home, "launch.log").appendText("${java.time.Instant.now()} MeshSurvey $APP_VERSION: launch refused: $title\n") }
    System.err.println("$title: $message")
    if (!java.awt.GraphicsEnvironment.isHeadless()) runCatching {
        javax.swing.JOptionPane.showMessageDialog(null, message, title, javax.swing.JOptionPane.WARNING_MESSAGE)
    }
    exitProcess(3)
}

private fun runApp(home: File, observer: Boolean) {
    val store = SqlStore(JdbcSqlDriver("jdbc:sqlite:" + File(home, "meshsurvey.db").absolutePath))
    val station = Station(store, JvmClock(), Edition.LITE, APP_VERSION, configBackups = FileBackupStore(File(home, "preset-backups")),
        simStoreFactory = { SqlStore(JdbcSqlDriver("jdbc:sqlite:" + File(home, "simulation.db").absolutePath)) })
    val engine = station.primary
    val platform = DesktopPlatform(home, engine).apply { observerLaunch = observer }

    // app icon (branding/meshsurvey-logo-1024.png, scaled); a missing resource just leaves the default icon
    val appIcon = runCatching {
        Thread.currentThread().contextClassLoader.getResourceAsStream("meshsurvey-icon.png")!!.use { st ->
            BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(st.readBytes()).toComposeImageBitmap())
        }
    }.getOrNull()
    application {
        val windowState = rememberWindowState(size = DpSize(1200.dp, 820.dp))
        // Closing waits briefly while a radio is still being restored to its own preset (review GUI-14/FN-20).
        var closing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        if (closing) LaunchedEffect(Unit) {
            val until = System.currentTimeMillis() + 5_000
            while (station.receivers.value.any { it.isClosing } && System.currentTimeMillis() < until) {
                station.tick(); kotlinx.coroutines.delay(250)
            }
            exitApplication()
        }
        // Field Edition: Vermin's small app logo (green on the Ranger panel colour) for the window, taskbar and tray.
        val icon = if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha) androidx.compose.ui.graphics.vector.rememberVectorPainter(
            meshsurvey.ui.FieldIcons.logoTile(androidx.compose.ui.graphics.Color(0xFF1B2016), androidx.compose.ui.graphics.Color(0xFFB6E36E)))
            else appIcon
        val closeApp = { station.receivers.value.forEach { it.disconnect() }; platform.stopGps(); closing = true }
        // After Settings → Updates starts the Windows installer, close the same way as the window's close button.
        LaunchedEffect(Unit) { platform.closeForUpdate = closeApp }
        // Always-on observer (toolkit build): with "Keep running when closed" on, closing hides the window to the tray
        // and the radio keeps listening; Quit in the tray menu closes it for real. Started with --observer it opens hidden.
        val ao = platform.alwaysOn
        val inTray = ao?.keepInTray == true
        var visible by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(!(observer && inTray)) }
        if (inTray) {
            val trayIcon = icon ?: androidx.compose.ui.graphics.painter.ColorPainter(androidx.compose.ui.graphics.Color(0xFF6B8E23))
            Tray(icon = trayIcon, tooltip = "MeshSurvey Toolkit observer", onAction = { visible = true }, menu = {
                Item("Open MeshSurvey Toolkit", onClick = { visible = true })
                Separator()
                Item("Quit (stop listening)", onClick = closeApp)
            })
        }
        LaunchedEffect(visible) { if (!visible) station.onAppBackground() else station.onAppForeground() }
        Window(onCloseRequest = { if (ao?.keepInTray == true && !closing) visible = false else closeApp() }, visible = visible,
            title = if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha) "${meshsurvey.core.toolkit.BuildVariant.TOOLKIT_LABEL} — experimental build, separate data"
                else "MeshSurvey Lite — Meshtastic RF survey", state = windowState, icon = icon) {
            // Below about 640 × 520 the top bar and the map panel overlap; Windows otherwise lets the window shrink to a sliver.
            LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(640, 520) }
            // No unattended transmission: a minimised window stops any automated test session.
            LaunchedEffect(windowState.isMinimized) { if (windowState.isMinimized) station.onAppBackground() else station.onAppForeground() }
            MeshSurveyApp(station, platform, runTickLoop = true)
        }
    }
    // The window is gone. Let go of every radio now, even one still waiting to restore its preset, then end the process:
    // a leftover background thread must not keep MeshSurvey running unseen with the radio still held (Vermin's RAK stayed
    // connected to the PC after closing, so the phone could not reach it).
    releaseRadiosAndExit(station)
}

private fun releaseRadiosAndExit(station: Station) {
    station.receivers.value.forEach { e -> runCatching { e.radio.disconnect() } }
    meshsurvey.core.radio.BleHelperProcess.closeAll()
    exitProcess(0)
}
