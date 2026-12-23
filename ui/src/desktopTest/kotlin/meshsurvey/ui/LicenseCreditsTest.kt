package meshsurvey.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** The licence named in Settings → About is the one in the repository's LICENSE, and NOTICE lists every credited part. */
class LicenseCreditsTest {
    private fun root(): File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "LICENSE").isFile }

    @Test fun aboutNamesTheLicenceInLicenseFile() {
        val license = File(root(), "LICENSE").readText()
        assertTrue(license.startsWith("Supreme Vermin Labs Community License, version 1.0"), "LICENSE heading changed")
        assertTrue(LicenseCredits.LICENSE_NAME == "Supreme Vermin Labs Community License 1.0")
        assertTrue(LicenseCredits.summary.contains("written permission"))
    }

    @Test fun noticeCoversTheCreditedParts() {
        val notice = File(root(), "NOTICE").readText()
        listOf("GeoNames", "OpenStreetMap", "USGS", "Terrain Tiles", "jSerialComm", "usb-serial-for-android", "sqlite-jdbc",
            "Meshtastic Web Flasher", "Barlow Condensed", "IBM Plex Mono", "JCodec", "RAKwireless", "Adafruit", "Attribution-ShareAlike",
            "Three.js").forEach {
            assertTrue(notice.contains(it), "NOTICE is missing $it")
        }
    }
}
