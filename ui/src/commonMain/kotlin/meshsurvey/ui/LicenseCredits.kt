package meshsurvey.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The licence summary and third-party credits shown under Settings → About. Keep in step with LICENSE and NOTICE at the
 * root of the repository (LicenseCreditsTest checks the licence name against LICENSE).
 */
object LicenseCredits {
    const val LICENSE_NAME = "Supreme Vermin Labs Community License 1.0"
    const val REPO = "github.com/SupremeVerminLabs/MeshSurvey-MT"

    val summary: String =
        "$LICENSE_NAME. Free to download, use, study, change and share, with credit to Supreme Vermin Labs. " +
            "Selling this app or a changed version needs written permission. The MeshSurvey name, logo and artwork " +
            "belong to Supreme Vermin Labs. Versions released before this licence keep their MIT licence. " +
            "Full terms: LICENSE and NOTICE at $REPO."

    /** One line per third-party part that ships in the app or that the app shows. */
    val credits: List<String> = listOf(
        "Board and radio pictures: Meshtastic Web Flasher, the Meshtastic contributors, GPL-3.0 (their own licence, not the one above).",
        "Fonts (Field Edition): Barlow Condensed by Jeremy Tribby and IBM Plex Mono by IBM, SIL Open Font License 1.1.",
        "Place names: GeoNames, CC BY 4.0.",
        "Coverage predictions: a Kotlin translation of NTIA's Irregular Terrain Model (github.com/NTIA/itm), by NTIA.",
        "Street maps: © OpenStreetMap contributors (ODbL). Satellite, topo and relief: USGS The National Map.",
        "Elevation: Terrain Tiles on AWS Open Data (Tilezen / Mapzen, includes SRTM from NASA and USGS).",
        "Libraries: Kotlin, kotlinx, Compose and AndroidX (Apache 2.0), sqlite-jdbc (Apache 2.0), jSerialComm (Apache 2.0), " +
            "usb-serial-for-android (MIT), JCodec (BSD 2-Clause).",
        "Node builder parts (MeshSurvey 13 hardware pack): RAKwireless part models and pictures made from RAKwireless's published STEP " +
            "files, not reviewed or approved by RAKwireless; product names belong to their makers.",
        "Sensor breakout drawings and models adapted from Adafruit Industries' EAGLE designs and the designers named in the pack's " +
            "credits, Creative Commons Attribution-ShareAlike 3.0 (https://creativecommons.org/licenses/by-sa/3.0/); the adapted files are " +
            "shared under the same licence (not the one above).",
        "Three.js, MIT License: used by the hardware pack's reference web pages in the repository, not by the app.",
        "\"Meshtastic\" is a trademark of Meshtastic LLC; this app is not affiliated with it. Radio maker names and logos " +
            "belong to their makers.",
    )
}

/** Licence and credits block for the About section of Settings. Text only. */
@Composable
fun LicenseCreditsBlock() {
    Column(Modifier.padding(top = 8.dp)) {
        Text("Licence", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(LicenseCredits.summary, fontSize = 12.sp, color = Pal.muted)
        Text("Credits", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
        LicenseCredits.credits.forEach { Text("• $it", fontSize = 12.sp, color = Pal.muted) }
    }
}
