package meshsurvey.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import meshsurvey.core.proto.MeshEnums

/**
 * Pictures the Compare screen can show for a radio. [file] is a bundled PNG from the Meshtastic Web Flasher (GPL-3.0, see
 * docs/credits/DEVICE_PICTURES.md); null is the field radio drawn in code. [concept] is the detailed picture the Field Edition
 * themes use for the three general pictures (cut from the project owner's concept artwork). [hw] lists the Meshtastic hardware model names
 * the picture stands for, so "Auto" can pick it from what the radio reports.
 */
enum class DeviceArt(val label: String, val file: String?, val hw: Set<String> = emptySet(), val generic: Boolean = false, val concept: String? = null) {
    FIELD_RADIO("Field radio", null, generic = true, concept = "concept/field-radio"),
    BARE_PCB("Bare PCB", "heltec-v3", generic = true, concept = "concept/bare-pcb"),
    COMPLETE_UNIT("Complete unit", "rak4631_case", generic = true, concept = "concept/complete-unit"),
    HELTEC_V3("Heltec V3", "heltec-v3", setOf("HELTEC_V3")),
    HELTEC_WSL_V3("Heltec Wireless Stick Lite V3", "heltec-wsl-v3", setOf("HELTEC_WSL_V3")),
    HELTEC_TRACKER("Heltec Wireless Tracker", "heltec-wireless-tracker", setOf("HELTEC_WIRELESS_TRACKER", "HELTEC_WIRELESS_TRACKER_V1_0")),
    HELTEC_T114("Heltec Mesh Node T114", "heltec-mesh-node-t114", setOf("HELTEC_MESH_NODE_T114")),
    HELTEC_HT62("Heltec HT-CT62", "heltec-ht62-esp32c3-sx1262", setOf("HELTEC_HT62")),
    RAK4631("RAK WisBlock 4631", "rak4631", setOf("RAK4631")),
    RAK_CASE("RAK WisBlock in a case", "rak4631_case"),
    RAK11310("RAK WisBlock 11310", "rak11310", setOf("RAK11310")),
    TBEAM("LILYGO T-Beam", "tbeam", setOf("TBEAM", "TBEAM_V0P7", "LILYGO_TBEAM_S3_CORE")),
    T_ECHO("LILYGO T-Echo", "t-echo", setOf("T_ECHO", "T_ECHO_PLUS")),
    T_DECK("LILYGO T-Deck", "t-deck", setOf("T_DECK")),
    STATION_G2("B&Q Station G2", "station-g2", setOf("STATION_G2")),
    NANO_G2("B&Q Nano G2 Ultra", "nano-g2-ultra", setOf("NANO_G2_ULTRA")),
    T1000E("Seeed T1000-E", "tracker-t1000-e", setOf("TRACKER_T1000_E")),
    XIAO_S3("Seeed XIAO ESP32-S3", "seeed-xiao-s3", setOf("SEEED_XIAO_S3"));

    companion object {
        const val AUTO = "AUTO"
        /** The picture for a Meshtastic hardware model number, if there is one. */
        fun forHw(hw: Int?): DeviceArt? = hw?.let { n -> MeshEnums.hwModelName(n).let { name -> entries.firstOrNull { name in it.hw } } }
        /** A stored choice ("AUTO" or a name); Auto uses the radio's model, else the drawn field radio. */
        fun resolve(choice: String?, hw: Int?): DeviceArt =
            entries.firstOrNull { it.name == choice } ?: forHw(hw) ?: FIELD_RADIO
    }
}

private val artCache = HashMap<String, ImageBitmap?>()

/** The decoded picture, or null for the drawn field radio or a missing file. Decoded once per app run. */
@Composable
fun rememberDeviceArt(art: DeviceArt): ImageBitmap? {
    val f = (if (Field.on) art.concept else null) ?: art.file ?: return null
    return remember(f) { artCache.getOrPut(f) { bundledBytes("meshsurvey/devices/$f.png")?.let(::decodeImage) } }
}

/** The user's own photo of a radio (stored as a small PNG in base64), decoded once per photo. */
@OptIn(ExperimentalEncodingApi::class)
@Composable
fun rememberPhoto(stored: String?): ImageBitmap? = remember(stored) {
    stored?.let { runCatching { decodeImage(Base64.decode(it)) }.getOrNull() }
}

/** A picked photo made ready to keep: shrunk to at most [max] pixels on its long side, as a PNG in base64. Null if it can't be read. */
@OptIn(ExperimentalEncodingApi::class)
fun photoToStored(bytes: ByteArray, max: Int = 420, jpeg: Boolean = false): String? {
    val img = decodeImage(bytes) ?: return null
    val s = minOf(1f, max.toFloat() / maxOf(img.width, img.height))
    val small = if (s >= 1f) img else {
        val w = (img.width * s).toInt().coerceAtLeast(1); val h = (img.height * s).toInt().coerceAtLeast(1)
        ImageBitmap(w, h).also { out ->
            Canvas(out).drawImageRect(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset.Zero, IntSize(w, h),
                Paint().apply { filterQuality = FilterQuality.High })
        }
    }
    return (if (jpeg) encodeJpeg(small) else encodePng(small))?.let { Base64.encode(it) }
}

/** A stored site photo as JPEG. Photos kept as PNG by earlier builds are several times bigger; one that can't be read stays as it is. */
@OptIn(ExperimentalEncodingApi::class)
fun photoToJpeg(stored: String): String =
    if (!stored.startsWith("iVBOR")) stored
    else runCatching { decodeImage(Base64.decode(stored))?.let(::encodeJpeg)?.let { Base64.encode(it) } }.getOrNull() ?: stored
