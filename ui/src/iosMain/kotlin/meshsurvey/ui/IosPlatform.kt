@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package meshsurvey.ui

import kotlinx.coroutines.suspendCancellableCoroutine
import meshsurvey.core.engine.Station
import meshsurvey.core.map.MbTiles
import meshsurvey.core.model.Fix
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.util.Clock
import platform.Foundation.*
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIDevice
import kotlin.coroutines.resume

internal object IosClock : Clock {
    override fun wallMs(): Long = (NSDate().timeIntervalSince1970 * 1_000).toLong()
    override fun monotonicMs(): Long = (NSProcessInfo.processInfo.systemUptime * 1_000).toLong()
}

internal class IosPlatform(private val station: Station) : PlatformServices {
    override val platformName = "iOS ${UIDevice.currentDevice.systemVersion}"
    override val passiveSurveyOnly = true
    override val supportsLocalTileFiles = false
    private val ble = IosBle(station.clock)
    private val location = IosLocation(station.clock, station::clearFix)
    val files = IosFiles()
    private val gps = GpsOption("iphone", "iPhone location", note = "Allow While Using the App and Precise Location in iOS Settings for coverage attribution.")

    override suspend fun discoverConnections() = ble.discover()
    override fun openLink(option: ConnectionOption, host: String?): RadioLink = ble.link(option.id)
    override fun gpsOptions() = listOf(gps)
    override fun defaultGps() = gps
    override fun startGps(option: GpsOption, manual: Triple<Double, Double, Double?>?,
                          onFix: (Fix) -> Unit, onStatus: (String) -> Unit) = location.start(onFix, onStatus)
    override fun stopGps() = location.stop()

    private var foreground = true

    fun setForeground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        if (active) station.onAppForeground() else {
            station.onAppBackground()
            station.clearFix()
        }
        ble.setForeground(active)
        location.setForeground(active)
    }

    override fun openAppSettings(): Boolean {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return false
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
        return true
    }

    override fun saveText(suggestedName: String, mime: String, text: String, done: (String?) -> Unit) =
        saveBytes(suggestedName, mime, text.encodeToByteArray(), done)
    override fun saveBytes(suggestedName: String, mime: String, bytes: ByteArray, done: (String?) -> Unit) =
        files.share(suggestedName, bytes, done)
    override fun openText(done: (String?) -> Unit) = files.openText(done)
    override fun pickMbtiles(done: (String?) -> Unit) = done(null)
    override fun openMbtiles(path: String): MbTiles? = null

    /** Use the HTTP cache and its server-supplied freshness rules. Offline requests use cached responses only. */
    override suspend fun tileBytes(url: String, offlineOnly: Boolean): ByteArray? {
        val target = NSURL.URLWithString(url)?.takeIf { it.scheme == "https" } ?: return null
        val policy = if (offlineOnly) NSURLRequestReturnCacheDataDontLoad else NSURLRequestUseProtocolCachePolicy
        val request = NSMutableURLRequest(target, cachePolicy = policy, timeoutInterval = 15.0).apply {
            setValue("MeshSurvey-iOS/${station.primary.appVersion} (https://github.com/SupremeVerminLabs/MeshSurvey-MT)",
                forHTTPHeaderField = "User-Agent")
        }
        return suspendCancellableCoroutine { continuation ->
            val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
                val status = (response as? NSHTTPURLResponse)?.statusCode
                continuation.resume(data?.takeIf { error == null && status == 200L }?.toByteArray())
            }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        }
    }

    override fun formatTime(ms: Long) = format(ms, "HH:mm:ss")
    override fun formatDateTime(ms: Long) = format(ms, "yyyy-MM-dd HH:mm:ss")
    override fun formatDay(ms: Long) = format(ms, "EEE d MMM yyyy")

    private fun format(ms: Long, pattern: String): String = NSDateFormatter().apply {
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
        timeZone = NSTimeZone.localTimeZone
        dateFormat = pattern
    }.stringFromDate(date(ms))

    override fun utcOffsetMs(ms: Long) = NSTimeZone.localTimeZone.secondsFromGMTForDate(date(ms)) * 1_000
    override fun localDayStart(ms: Long, daysBack: Long): Long {
        val calendar = NSCalendar.currentCalendar
        val day = calendar.startOfDayForDate(date(ms))
        val start = calendar.dateByAddingUnit(NSCalendarUnitDay, value = -daysBack, toDate = day, options = 0uL) ?: day
        return (start.timeIntervalSince1970 * 1_000).toLong()
    }

    private fun date(ms: Long) = NSDate.dateWithTimeIntervalSince1970(ms / 1_000.0)
}
