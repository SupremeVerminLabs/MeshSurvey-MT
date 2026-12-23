package meshsurvey.ui.network

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.topology.TraceReplay
import meshsurvey.ui.ThemeCheck.renderInThemes
import meshsurvey.ui.ThemeCheck.sameInEveryTheme
import kotlin.test.Test

/**
 * Repeater web is a fixed design (the supplied network kit): tonight's additions in it (Living, packet journey, dependency
 * what-if, evolution replay) must look the same whatever theme the rest of the app uses. Demo data, no radio.
 */
@OptIn(ExperimentalTestApi::class)
class NetworkThemeTest {
    private val demo = NetData.demo().let { d ->
        val l = d.network.links.first()
        val legs = listOf(TraceReplay.Leg(d.anchor, l.id.from, 4.5), TraceReplay.Leg(l.id.from, l.id.to, -2.0), TraceReplay.Leg(l.id.to, null, null))
        d.copy(replays = listOf(TraceReplay.Replay("probe-1", 1_000_000L, l.id.to, legs, true)), nowMs = 1_240_000L)
    }
    private val other = demo.network.nodes.first { it.id != NetworkDemo.PINE_RIDGE }.id
    // Flow and orbit off, and a fixed clock, so nothing moves between the pictures.
    private fun ui(view: View) = NetUi(settings = Settings(view = view, selected = NetworkDemo.PINE_RIDGE, evolve = 600, removed = setOf(other)),
        flow = false, orbit = false)

    @Test fun webAndDetailsLookTheSameInEveryTheme() = runDesktopComposeUiTest(1280, 2600) {
        val shots = renderInThemes("net-web-details", null) { NetworkView(demo, ui(View.WEB), {}, phone = false, Modifier.fillMaxSize(), clock = 0f) }
        sameInEveryTheme("Repeater web with details", shots)
    }

    @Test fun galaxyLooksTheSameInEveryTheme() = runDesktopComposeUiTest(1280, 900) {
        val shots = renderInThemes("net-galaxy", null) { NetworkView(demo, ui(View.GALAXY), {}, phone = false, Modifier.fillMaxSize(), clock = 0f) }
        sameInEveryTheme("Galaxy", shots)
    }

    @Test fun phoneLooksTheSameInEveryTheme() = runDesktopComposeUiTest(412, 892) {
        val shots = renderInThemes("net-phone", null) { NetworkView(demo, ui(View.WEB), {}, phone = true, Modifier.fillMaxSize(), clock = 0f) }
        sameInEveryTheme("Repeater web on a phone", shots)
    }
}
