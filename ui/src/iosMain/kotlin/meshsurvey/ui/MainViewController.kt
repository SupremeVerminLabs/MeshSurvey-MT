@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package meshsurvey.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import meshsurvey.core.engine.Station
import meshsurvey.core.engine.Edition
import meshsurvey.core.store.IosSqlDriver
import meshsurvey.core.store.SqlStore
import platform.Foundation.NSBundle
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIViewController
import kotlin.native.ref.WeakReference

fun makeMainViewController(): UIViewController {
    val opened = runCatching {
        val path = checkNotNull(appSupportDirectory().URLByAppendingPathComponent("meshsurvey.db")?.path)
        val driver = IosSqlDriver(path)
        try {
            val store = SqlStore(driver)
            if (store.getMeta("theme") == null) store.setMeta("theme", ThemeMode.SYSTEM.name)
            val version = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "0.1.0"
            Station(store, IosClock, Edition.LITE, version).apply { setRxOnly(true) } to driver
        } catch (e: Throwable) {
            driver.close()
            throw e
        }
    }
    val (station, driver) = opened.getOrElse { error ->
        return ComposeUIViewController {
            MaterialTheme {
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp)) {
                    Text("MeshSurvey could not open its session database.\n${error.message.orEmpty()}")
                }
            }
        }
    }
    val platform = IosPlatform(station)
    val controller = ComposeUIViewController {
        var foreground by remember { mutableStateOf(true) }
        DisposableEffect(platform) {
            val center = NSNotificationCenter.defaultCenter
            val background = center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) {
                foreground = false
                platform.setForeground(false)
            }
            val active = center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) {
                platform.setForeground(true)
                foreground = true
            }
            onDispose {
                center.removeObserver(background)
                center.removeObserver(active)
                platform.stopGps()
                station.receivers.value.forEach { it.disconnect() }
                driver.close()
            }
        }
        MeshSurveyApp(station, platform, runTickLoop = foreground, allowAutoUpload = false)
    }
    platform.files.host = WeakReference(controller)
    return controller
}
