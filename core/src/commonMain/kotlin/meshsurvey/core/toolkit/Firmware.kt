package meshsurvey.core.toolkit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Firmware updates for the pre-alpha toolkit: which file fits a radio, whether it is newer, and checks on the file itself.
 *
 * Flashing itself happens on the computer, and only after the user confirms each flash in the app. Boards that take a
 * UF2 file (nRF52840 and RP2040) are flashed by copying the file to the board's own USB drive; ESP32 boards need the
 * vendor's flasher for now (see [Method]). Release lists come from the GitHub releases API of the firmware project.
 *
 * Unchecked on hardware so far: the bootloader drive appearing after the 1200-baud reset, and the board names in [BOARDS]
 * matching the release zips. The app shows each file name before anything is copied.
 */
object Firmware {

    enum class Arch(val label: String, val zipTag: String, val uf2Family: Long?) {
        NRF52840("nRF52840", "nrf52840", 0xADA52840L),
        RP2040("RP2040", "rp2040", 0xE48BFF56L),
        RP2350("RP2350", "rp2350", null),
        ESP32("ESP32", "esp32", null),
        ESP32S3("ESP32-S3", "esp32s3", null),
        ESP32C3("ESP32-C3", "esp32c3", null),
        ESP32C6("ESP32-C6", "esp32c6", null),
        UNKNOWN("Unknown chip", "", null);

        val method: Method get() = when (this) {
            NRF52840, RP2040, RP2350 -> Method.UF2_DRIVE
            UNKNOWN -> Method.UNKNOWN
            else -> Method.WEB_FLASHER
        }
    }

    enum class Method(val label: String) {
        UF2_DRIVE("Copy to the radio's own USB drive"),
        WEB_FLASHER("Use the firmware maker's flasher"),
        UNKNOWN("Pick the file by hand"),
    }

    /** One board: Meshtastic's hardware model name, the firmware's file name part, and its chip. */
    data class Board(val hwModel: String, val target: String, val arch: Arch, val label: String)

    /** Common boards. Others are matched by the user picking the file, with a name check. */
    val BOARDS: List<Board> = listOf(
        Board("RAK4631", "rak4631", Arch.NRF52840, "RAK WisBlock 4631"),
        Board("T_ECHO", "t-echo", Arch.NRF52840, "LILYGO T-Echo"),
        Board("HELTEC_MESH_NODE_T114", "heltec-mesh-node-t114", Arch.NRF52840, "Heltec Mesh Node T114"),
        Board("TRACKER_T1000_E", "tracker-t1000-e", Arch.NRF52840, "SenseCAP T1000-E"),
        Board("XIAO_NRF52_KIT", "seeed_xiao_nrf52840_kit", Arch.NRF52840, "Seeed XIAO nRF52840 kit"),
        Board("SEEED_WIO_TRACKER_L1", "seeed_wio_tracker_L1", Arch.NRF52840, "Seeed Wio Tracker L1"),
        Board("WIO_WM1110", "wio-tracker-wm1110", Arch.NRF52840, "Seeed Wio WM1110"),
        Board("NRF52_PROMICRO_DIY", "nrf52_promicro_diy_tcxo", Arch.NRF52840, "Pro Micro nRF52840 DIY"),
        Board("HELTEC_MESH_POCKET", "heltec-mesh-pocket-5000", Arch.NRF52840, "Heltec Mesh Pocket"),
        Board("THINKNODE_M1", "thinknode_m1", Arch.NRF52840, "Elecrow ThinkNode M1"),
        Board("RAK11310", "rak11310", Arch.RP2040, "RAK WisBlock 11310"),
        Board("RPI_PICO", "pico", Arch.RP2040, "Raspberry Pi Pico + LoRa"),
        Board("RPI_PICO2", "pico2", Arch.RP2350, "Raspberry Pi Pico 2 + LoRa"),
        Board("TBEAM", "tbeam", Arch.ESP32, "LILYGO T-Beam"),
        Board("LILYGO_TBEAM_S3_CORE", "tbeam-s3-core", Arch.ESP32S3, "LILYGO T-Beam Supreme"),
        Board("HELTEC_V3", "heltec-v3", Arch.ESP32S3, "Heltec LoRa 32 V3"),
        Board("HELTEC_WSL_V3", "heltec-wsl-v3", Arch.ESP32S3, "Heltec Wireless Stick Lite V3"),
        Board("HELTEC_WIRELESS_TRACKER", "heltec-wireless-tracker", Arch.ESP32S3, "Heltec Wireless Tracker"),
        Board("HELTEC_WIRELESS_PAPER", "heltec-wireless-paper", Arch.ESP32S3, "Heltec Wireless Paper"),
        Board("HELTEC_VISION_MASTER_E290", "heltec-vision-master-e290", Arch.ESP32S3, "Heltec Vision Master E290"),
        Board("T_DECK", "t-deck", Arch.ESP32S3, "LILYGO T-Deck"),
        Board("STATION_G2", "station-g2", Arch.ESP32S3, "B&Q Station G2"),
        Board("SEEED_XIAO_S3", "seeed-xiao-s3", Arch.ESP32S3, "Seeed XIAO ESP32-S3"),
        Board("TLORA_V2_1_1P6", "tlora-v2-1-1_6", Arch.ESP32, "LILYGO T-LoRa V2.1-1.6"),
        Board("HELTEC_V2_1", "heltec-v2_1", Arch.ESP32, "Heltec LoRa 32 V2.1"),
        Board("TLORA_T3_S3", "tlora-t3s3-v1", Arch.ESP32S3, "LILYGO T3-S3"),
    )

    fun boardFor(hwModel: String?): Board? = hwModel?.let { m -> BOARDS.firstOrNull { it.hwModel.equals(m, ignoreCase = true) } }

    // ---- versions ----

    /** "2.5.20.4c97351", "v2.6.11", "2.7.4.0b5a1c2-alpha" → comparable numbers, plus the build hash if any. */
    data class Version(val parts: List<Int>, val hash: String?, val raw: String) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            for (i in 0 until maxOf(parts.size, other.parts.size)) {
                val c = (parts.getOrElse(i) { 0 }).compareTo(other.parts.getOrElse(i) { 0 })
                if (c != 0) return c
            }
            return 0
        }
        val short: String get() = parts.joinToString(".")
        override fun toString() = raw
    }

    private val versionRe = Regex("""(\d+)\.(\d+)(?:\.(\d+))?(?:\.([0-9a-fA-F]{6,}))?""")

    fun version(s: String?): Version? {
        val m = s?.let { versionRe.find(it) } ?: return null
        val nums = listOfNotNull(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { null }).map { it.toInt() }
        return Version(nums, m.groupValues[4].ifEmpty { null }, s.trim().removePrefix("v"))
    }

    // ---- releases (GitHub releases API) ----

    data class Asset(val name: String, val url: String, val size: Long, val sha256: String?)
    data class Release(val tag: String, val title: String, val version: Version?, val prerelease: Boolean, val notes: String,
                       val publishedAt: String?, val assets: List<Asset>)

    /** Parses GitHub's /releases list. Drafts and unreadable entries are skipped. */
    fun parseReleases(json: String): List<Release> {
        val arr = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            runCatching {
                val o = el.jsonObject
                if (o.bool("draft") == true) return@runCatching null
                val tag = o.str("tag_name") ?: return@runCatching null
                val assets = (o["assets"] as? JsonArray)?.mapNotNull { a ->
                    val ao = a as? JsonObject ?: return@mapNotNull null
                    val name = ao.str("name") ?: return@mapNotNull null
                    val url = ao.str("browser_download_url") ?: return@mapNotNull null
                    if (!url.startsWith("https://")) return@mapNotNull null
                    Asset(name, url, (ao["size"] as? JsonPrimitive)?.longOrNull ?: 0L,
                        ao.str("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase())
                }.orEmpty()
                Release(tag, o.str("name") ?: tag, version(tag), o.bool("prerelease") == true, o.str("body").orEmpty().take(4000),
                    o.str("published_at"), assets)
            }.getOrNull()
        }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    /** Newest release of the wanted kind (stable only unless [includePre]). */
    fun latest(releases: List<Release>, includePre: Boolean): Release? =
        releases.filter { it.version != null && (includePre || !it.prerelease) }.maxByOrNull { it.version!! }

    /** The release zip that holds this chip's files: per-chip zips first, then an all-in-one zip (older releases). */
    fun assetFor(release: Release, arch: Arch): Asset? {
        if (arch == Arch.UNKNOWN) return null
        val zips = release.assets.filter { it.name.endsWith(".zip", ignoreCase = true) && it.name.startsWith("firmware-", ignoreCase = true) }
        return zips.firstOrNull { it.name.startsWith("firmware-${arch.zipTag}-", ignoreCase = true) }
            ?: zips.firstOrNull { z -> Arch.entries.none { a -> a != Arch.UNKNOWN && z.name.startsWith("firmware-${a.zipTag}-", ignoreCase = true) } }
    }

    /** Inside a release zip: the one file for this board. UF2 for UF2 chips; the "factory" image (full flash) for ESP32. */
    fun entryFor(names: List<String>, board: Board): String? {
        fun base(n: String) = n.substringAfterLast('/')
        val mine = names.filter { base(it).startsWith("firmware-${board.target}-", ignoreCase = true) }
            // "rak4631" must not pick "rak4631_eink": the next character after the target has to start the version
            .filter { base(it).removePrefix("firmware-").substring(board.target.length + 1).firstOrNull()?.isDigit() == true }
        return when (board.arch.method) {
            Method.UF2_DRIVE -> mine.firstOrNull { it.endsWith(".uf2", ignoreCase = true) }
            else -> mine.firstOrNull { it.endsWith(".factory.bin", ignoreCase = true) } ?: mine.firstOrNull { it.endsWith(".bin", ignoreCase = true) }
        }
    }

    // ---- the file itself ----

    data class FileCheck(val ok: Boolean, val problems: List<String>, val notes: List<String>, val blocks: Int = 0)

    /**
     * Checks a UF2 file block by block: both magic numbers, the end marker, block numbering, and (when the chip is known)
     * the family ID, so a file for another chip is refused before anything is copied.
     */
    fun checkUf2(bytes: ByteArray, arch: Arch?): FileCheck {
        val problems = mutableListOf<String>(); val notes = mutableListOf<String>()
        if (bytes.isEmpty() || bytes.size % 512 != 0) return FileCheck(false, listOf("This isn't a UF2 file (its size isn't a whole number of 512-byte blocks)."), notes)
        val n = bytes.size / 512
        val families = mutableSetOf<Long>()
        var total = -1L
        for (i in 0 until n) {
            val o = i * 512
            if (u32(bytes, o) != 0x0A324655L || u32(bytes, o + 4) != 0x9E5D5157L || u32(bytes, o + 508) != 0x0AB16F30L) {
                problems += "Block ${i + 1} of $n is damaged, so the file was cut short or isn't UF2."; break
            }
            val flags = u32(bytes, o + 8)
            if (u32(bytes, o + 20) != i.toLong()) { problems += "The blocks are out of order."; break }
            val t = u32(bytes, o + 24)
            if (total < 0) total = t else if (t != total) { problems += "The blocks disagree about how many there are."; break }
            if (flags and 0x2000L != 0L) families += u32(bytes, o + 28)
        }
        if (problems.isEmpty() && total != n.toLong()) problems += "The file says it has $total blocks but holds $n, so it was cut short."
        val want = arch?.uf2Family
        if (problems.isEmpty() && want != null && families.isNotEmpty() && want !in families)
            problems += "This file is for a different chip than the ${arch.label} in this radio."
        if (families.isEmpty()) notes += "The file doesn't name its chip, so only its shape could be checked."
        notes += "${n} blocks, ${(n * 256) / 1024} KB of firmware."
        return FileCheck(problems.isEmpty(), problems, notes, n)
    }

    /** Name and version checks for a file the user picked by hand. */
    fun checkName(fileName: String, board: Board?, current: Version?): FileCheck {
        val problems = mutableListOf<String>(); val notes = mutableListOf<String>()
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val uf2 = base.endsWith(".uf2", ignoreCase = true)
        if (board != null) {
            if (board.arch.method == Method.UF2_DRIVE && !uf2) problems += "This radio takes a .uf2 file."
            if (!base.contains(board.target, ignoreCase = true))
                notes += "The file name doesn't mention ${board.target}. Check it is the build for the ${board.label}."
        } else if (!uf2) problems += "Only .uf2 files can be copied from this app."
        val v = version(base)
        if (v == null) notes += "No version number in the file name."
        else if (current != null) {
            val c = v.compareTo(current)
            when {
                c < 0 -> notes += "This is older than the radio's ${current.short}. Going back a version can reset some settings."
                c == 0 -> notes += "This is the version the radio already runs."
            }
        }
        return FileCheck(problems.isEmpty(), problems, notes)
    }

    /** What changes between two versions, in plain words, for the confirm step. */
    fun stepText(current: Version?, next: Version?): String = when {
        current == null || next == null -> "Install ${next?.short ?: "the chosen file"}"
        next > current -> "Update ${current.short} → ${next.short}"
        next < current -> "Go back ${current.short} → ${next.short}"
        else -> "Reinstall ${current.short}"
    }

    private fun u32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xff) or ((b[o + 1].toLong() and 0xff) shl 8) or ((b[o + 2].toLong() and 0xff) shl 16) or ((b[o + 3].toLong() and 0xff) shl 24)

    /** Builds a valid UF2 file (tests and the demo). */
    fun makeUf2(payloadBlocks: Int, family: Long?): ByteArray {
        val out = ByteArray(payloadBlocks * 512)
        fun put(o: Int, v: Long) { for (k in 0 until 4) out[o + k] = ((v shr (8 * k)) and 0xff).toByte() }
        for (i in 0 until payloadBlocks) {
            val o = i * 512
            put(o, 0x0A324655L); put(o + 4, 0x9E5D5157L); put(o + 8, if (family != null) 0x2000L else 0L)
            put(o + 12, 0x26000L + i * 256L); put(o + 16, 256); put(o + 20, i.toLong()); put(o + 24, payloadBlocks.toLong())
            put(o + 28, family ?: 0L); put(o + 508, 0x0AB16F30L)
        }
        return out
    }

    /** GitHub releases list for the firmware project of a protocol (Meshtastic only for now). */
    const val MESHTASTIC_RELEASES = "https://api.github.com/repos/meshtastic/firmware/releases?per_page=30"
    const val MESHTASTIC_FLASHER = "https://flasher.meshtastic.org"
    const val MESHCORE_FLASHER = "https://flasher.meshcore.co.uk"
}
