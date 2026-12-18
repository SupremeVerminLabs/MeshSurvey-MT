package meshsurvey.ui.network

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The reference design's line icons: SVG paths on a 24-unit grid, stroked 1.8 with round caps and joins. */
enum class NetIcon(val d: String) {
    PLUS("M5 12h14M12 5v14"),
    AIM("M4 12a8 8 0 1 0 16 0 8 8 0 0 0-16 0M12 1v6m0 10v6M1 12h6m10 0h6"),
    TERRAIN("M1 20 10 4l5 9 3-5 5 12ZM7 10l3 2 3-2"),
    SEARCH("M2 10a8 8 0 1 0 16 0 8 8 0 0 0-16 0M16 16l6 6"),
    CLOSE("M5 5l14 14M5 19 19 5"),
    SAVE("M12 2v14m-6-6 6 6 6-6M3 15v6h18v-6"),
    CLIP("M2 12a10 10 0 1 0 20 0 10 10 0 1 0-20 0M10 8v8l6-4z"),
    MINUS("M5 12h14"),
    PAUSE("M7 5v14m10-14v14"),
    PLAY("M6 3v18l14-9z"),
    LOGO("M1 20 9 6l4 7 3-5 7 12H1Zm6 0 4-7 4 7m3-16h.1M14 4a6 6 0 0 1 8 0"),
    CHEV("M9 5l7 7-7 7"),
    NEXT("M3 12h18m-7-7 7 7-7 7"),
    RADIOS("M2 5h5m4 0h11M2 12h12m4 0h4M2 19h7m4 0h9M7 3h4v4H7zM14 10h4v4h-4zM9 17h4v4H9z"),
    BACK("M21 12H3m7-7-7 7 7 7"),
    WEB("M3 6a3 3 0 1 0 6 0 3 3 0 1 0-6 0M15 5a3 3 0 1 0 6 0 3 3 0 1 0-6 0M9 18a3 3 0 1 0 6 0 3 3 0 1 0-6 0M9 6l6-1M7 9l4 6M17 8l-4 7"),
    GALAXY("M9 12a3 3 0 1 0 6 0 3 3 0 1 0-6 0M3 20C-4 13 15-3 21 4S9 26 3 20ZM4 4C11-1 26 16 20 20S-3 10 4 4Z");

    val path: Path by lazy { PathParser().parsePathString(d).toPath() }
}

@Composable
fun NetGlyph(icon: NetIcon, color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    val path = remember(icon) { icon.path }
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / 24f
        scale(k, k, Offset.Zero) {
            drawPath(path, color, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
