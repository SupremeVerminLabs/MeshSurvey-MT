package meshsurvey.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import meshsurvey.core.engine.Edition
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.engine.Station
import meshsurvey.core.preset.FileBackupStore
import meshsurvey.core.store.JdbcSqlDriver
import meshsurvey.core.store.SqlStore
import meshsurvey.ui.JvmClock
import meshsurvey.ui.MeshSurveyApp
import java.io.File
import kotlin.system.exitProcess

val APP_VERSION: String = System.getProperty("meshsurvey.version") ?: MainMarker::class.java.`package`?.implementationVersion ?: "0.1.0"
private object MainMarker

fun main(args: Array<String>) {
    // Used by CI on the *installed* app to prove the bundled runtime has everything it needs.
    val st = args.indexOf("--self-test")
    if (st >= 0) exitProcess(SelfTest.run(File(args.getOrNull(st + 1) ?: "meshsurvey-selftest.json")))
    // Used by CI to render the UI with simulated data for layout and contrast review.
    val rs = args.indexOf("--render-screens")
    if (rs >= 0) exitProcess(Screens.run(File(args.getOrNull(rs + 1) ?: "screens")))
    // Bench checks of USB-connected radios for the hardware validation list (see Bench.kt and docs/HARDWARE_SESSION.md)
    if ("--bench" in args) exitProcess(Bench.run(args.toList()))

    val home = File(System.getProperty("meshsurvey.home") ?: (System.getProperty("user.home") + File.separator + ".meshsurvey")).apply { mkdirs() }
    // The Windows launcher has no console, so write any crash to a file the user can send us.
    val crashLog = File(home, "crash.log")
    fun logCrash(where: String, e: Throwable) = runCatching {
        crashLog.appendText("=== ${java.time.Instant.now()} MeshSurvey $APP_VERSION ($where) ===\n${e.stackTraceToString()}\n")
    }
    Thread.setDefaultUncaughtExceptionHandler { t, e -> logCrash("thread ${t.name}", e) }
    try { runApp(home) } catch (e: Throwable) { logCrash("startup", e); throw e }
}

private fun runApp(home: File) {
    val store = SqlStore(JdbcSqlDriver("jdbc:sqlite:" + File(home, "meshsurvey.db").absolutePath))
    val station = Station(store, JvmClock(), Edition.LITE, APP_VERSION, configBackups = FileBackupStore(File(home, "preset-backups")),
        simStoreFactory = { SqlStore(JdbcSqlDriver("jdbc:sqlite:" + File(home, "simulation.db").absolutePath)) })
    val engine = station.primary
    val platform = DesktopPlatform(home, engine)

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
        Window(onCloseRequest = { station.receivers.value.forEach { it.disconnect() }; platform.stopGps(); closing = true },
            title = "MeshSurvey Lite — Meshtastic RF survey", state = windowState, icon = appIcon) {
            // No unattended transmission: a minimised window stops any automated test session.
            LaunchedEffect(windowState.isMinimized) { if (windowState.isMinimized) station.onAppBackground() else station.onAppForeground() }
            MeshSurveyApp(station, platform, runTickLoop = true)
        }
    }
}
