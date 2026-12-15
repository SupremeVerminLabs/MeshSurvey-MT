package meshsurvey.core

import meshsurvey.core.toolkit.Firmware
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirmwareTest {
    @Test fun versionsCompare() {
        val a = Firmware.version("2.5.20.4c97351")!!
        val b = Firmware.version("v2.6.1")!!
        assertTrue(b > a); assertEquals("4c97351", a.hash); assertEquals("2.5.20", a.short)
        assertEquals(0, Firmware.version("2.6.1.abcdef0")!!.compareTo(b))
        assertNull(Firmware.version("nightly"))
    }

    private val releasesJson = """[
      {"tag_name":"v2.7.1.aaaaaaa","name":"Meshtastic Firmware 2.7.1 Alpha","prerelease":true,"draft":false,"body":"alpha",
       "assets":[{"name":"firmware-nrf52840-2.7.1.aaaaaaa.zip","browser_download_url":"https://example.invalid/a.zip","size":10}]},
      {"tag_name":"v2.6.11.bbbbbbb","name":"Meshtastic Firmware 2.6.11 Beta","prerelease":false,"draft":false,"body":"beta notes",
       "assets":[{"name":"firmware-nrf52840-2.6.11.bbbbbbb.zip","browser_download_url":"https://example.invalid/n.zip","size":20,"digest":"sha256:ABCD"},
                 {"name":"firmware-esp32s3-2.6.11.bbbbbbb.zip","browser_download_url":"https://example.invalid/s3.zip","size":30},
                 {"name":"debug.elf","browser_download_url":"http://insecure.invalid/x","size":1}]},
      {"tag_name":"v9.9.9","draft":true,"assets":[]},
      "junk"
    ]"""

    @Test fun releasesParseAndPick() {
        val rs = Firmware.parseReleases(releasesJson)
        assertEquals(2, rs.size)
        assertEquals("2.6.11", Firmware.latest(rs, includePre = false)!!.version!!.short)
        assertEquals("2.7.1", Firmware.latest(rs, includePre = true)!!.version!!.short)
        val stable = Firmware.latest(rs, false)!!
        assertEquals(2, stable.assets.size)                                   // the http asset is dropped
        assertEquals("abcd", stable.assets[0].sha256)
        assertEquals("firmware-esp32s3-2.6.11.bbbbbbb.zip", Firmware.assetFor(stable, Firmware.Arch.ESP32S3)!!.name)
        assertNull(Firmware.assetFor(stable, Firmware.Arch.RP2040))
        assertTrue(Firmware.parseReleases("not json").isEmpty())
    }

    @Test fun entryInZipMatchesTheExactBoard() {
        val names = listOf("firmware-rak4631_eink-2.6.11.bbbbbbb.uf2", "firmware-rak4631-2.6.11.bbbbbbb.uf2",
            "firmware-rak4631-2.6.11.bbbbbbb-ota.zip", "firmware-heltec-v3-2.6.11.bbbbbbb.bin", "firmware-heltec-v3-2.6.11.bbbbbbb.factory.bin")
        assertEquals("firmware-rak4631-2.6.11.bbbbbbb.uf2", Firmware.entryFor(names, Firmware.boardFor("RAK4631")!!))
        assertEquals("firmware-heltec-v3-2.6.11.bbbbbbb.factory.bin", Firmware.entryFor(names, Firmware.boardFor("heltec_v3")!!))
        assertNull(Firmware.entryFor(names, Firmware.boardFor("T_ECHO")!!))
    }

    @Test fun uf2Checks() {
        val good = Firmware.makeUf2(8, Firmware.Arch.NRF52840.uf2Family)
        assertTrue(Firmware.checkUf2(good, Firmware.Arch.NRF52840).ok)
        assertFalse(Firmware.checkUf2(good, Firmware.Arch.RP2040).ok)          // wrong chip
        assertFalse(Firmware.checkUf2(good.copyOf(512 * 7), Firmware.Arch.NRF52840).ok)   // cut short
        val bad = good.copyOf(); bad[512 * 3] = 0
        assertFalse(Firmware.checkUf2(bad, null).ok)
        assertFalse(Firmware.checkUf2(ByteArray(100), null).ok)
        assertTrue(Firmware.checkUf2(Firmware.makeUf2(2, null), Firmware.Arch.NRF52840).ok)  // no family: shape only
    }

    @Test fun pickedFileNames() {
        val rak = Firmware.boardFor("RAK4631")
        val cur = Firmware.version("2.6.11")
        assertTrue(Firmware.checkName("firmware-rak4631-2.7.1.aaaaaaa.uf2", rak, cur).ok)
        assertFalse(Firmware.checkName("firmware-rak4631-2.7.1.bin", rak, cur).ok)
        val older = Firmware.checkName("firmware-rak4631-2.5.0.uf2", rak, cur)
        assertTrue(older.ok); assertTrue(older.notes.any { "older" in it })
        assertNotNull(Firmware.checkName("other.uf2", rak, cur).notes.firstOrNull { "doesn't mention" in it })
        assertEquals("Update 2.6.11 → 2.7.1", Firmware.stepText(cur, Firmware.version("2.7.1")))
    }
}
