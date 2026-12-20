package meshsurvey.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Field Edition screen and tool icons: Vermin's 24 px line set, drawn as vectors so they take the current theme's colour
 * (Ranger, Night, Coyote) like text does. Ids are the Tools list ids; [forTab] maps each screen to its icon.
 */
object FieldIcons {
    private val cache = HashMap<String, ImageVector>()

    val ids: Set<String> = FieldIconData.paths.keys + FieldControlData.paths.keys

    /** The icon as a black vector (tinted where it is drawn), or null for an unknown id. */
    fun vector(id: String): ImageVector? = cache[id] ?: (FieldIconData.paths[id] ?: FieldControlData.paths[id])?.let { (outline, dots) ->
        build(id, outline, dots, background = null, scale = 1f).also { cache[id] = it }
    }

    /** The small app logo on a solid square, for window and tray icons where nothing tints it. */
    fun logoTile(background: Color, ink: Color): ImageVector {
        val (outline, dots) = FieldIconData.paths.getValue(LOGO)
        return build("$LOGO-tile", outline, dots, background = background, scale = 0.78f, ink = ink)
    }

    private fun build(name: String, outline: String, dots: String, background: Color?, scale: Float, ink: Color = Color.Black): ImageVector {
        val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        if (background != null) b.addPath(addPathNodes("M 4 0 h 16 q 4 0 4 4 v 16 q 0 4 -4 4 h -16 q -4 0 -4 -4 v -16 q 0 -4 4 -4 Z"),
            fill = SolidColor(background))
        val shift = 12f * (1f - scale)
        b.addGroup(scaleX = scale, scaleY = scale, translationX = shift, translationY = shift)
        b.addPath(addPathNodes(outline), fill = null, stroke = SolidColor(ink), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        if (dots.isNotEmpty()) b.addPath(addPathNodes(dots), fill = SolidColor(ink))
        b.clearGroup()
        return b.build()
    }

    /** The icon for a screen in the side bar and phone bar. */
    internal fun forTab(t: Tab): String? = when (t) {
        Tab.HOME -> "dashboard"
        Tab.SETUP -> "radios"
        Tab.MAP -> "survey-map"
        Tab.MONITOR -> "live"
        Tab.HISTORY -> "history"
        Tab.TEST -> "link-test"
        Tab.PINGS -> "pings"
        Tab.DUAL -> "compare"
        Tab.LAB -> "lab"
        Tab.CHAT -> "chat"
        Tab.ADMIN -> "meshcore-admin"
        Tab.RF -> "rf-calc"
        Tab.FLEET -> "fleet"
        Tab.OBSERVER -> "observer-rover"
        Tab.ROUTES -> "routes"
        Tab.TOPOLOGY -> "topology"
        Tab.ACTIVE_PREVIEW -> "active-preview"
        Tab.SOLAR -> "solar"
        Tab.DEPLOYMENTS -> "deployments"
        Tab.DIAGNOSTICS -> "diagnostics"
        Tab.OFFLINE_MAPS -> "offline-maps"
        Tab.NETSIM -> "netsim"
        Tab.FIRMWARE -> "firmware"
        Tab.PROJECTS -> "projects"
    }

    const val LOGO = "app-logo-small"
}

/** One Field Edition icon, tinted with [tint] (the surrounding text colour by default). Draws nothing for an unknown id. */
@Composable
fun FieldIcon(id: String, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = LocalContentColor.current,
              contentDescription: String? = null) {
    val v = FieldIcons.vector(id) ?: return
    Icon(v, contentDescription, modifier.size(size), tint = tint)
}
