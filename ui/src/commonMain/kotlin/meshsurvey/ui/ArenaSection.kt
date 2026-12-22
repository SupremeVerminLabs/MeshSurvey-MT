package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioState
import meshsurvey.ui.instruments.Arena
import meshsurvey.ui.instruments.ArenaGroupView
import meshsurvey.ui.instruments.ArenaKey
import meshsurvey.ui.instruments.Instrument

/** Whether Compare shows the arena (its switch is on, Visual detail is not Minimal, and at least two radios are ready). */
internal fun arenaOffered(model: UiModel, ready: Int) = ready >= 2 && model.instruments.shown(Instrument.ARENA, model.visual.level)

/**
 * The four-radio arena on the Compare tab: every ready radio (up to four) as a lane, grouped by protocol, over the last ten minutes
 * that every radio in the group was connected for. Reads each radio's recent packets; sends nothing.
 */
@Composable
internal fun ArenaSection(model: UiModel, live: List<SurveyEngine>) {
    val clock = model.engine.clock
    var now by remember { mutableStateOf(clock.wallMs()) }
    LaunchedEffect(clock) { while (true) { delay(2_000); now = clock.wallMs() } }
    val lanes = live.take(4).mapIndexed { i, e -> key(e) {
        val st by e.radioStatus.collectAsState()
        val recent by e.recent.collectAsState()
        // when this radio last became ready: the matched window never reaches back past it
        val since = remember(e, st.state) { if (st.state == RadioState.READY) clock.wallMs() else Long.MAX_VALUE }
        Arena.Lane("${i + 1}", e.radioLabel(), if (st.info.protocol == MeshProtocol.MESHCORE) "MESHCORE" else "MESHTASTIC", since, recent)
    } }
    val groups = remember(lanes, now) { Arena.build(lanes, now) }
    GearPanel("A4", "ARENA · ${lanes.size} RECEIVERS", foldedSummary = groups.joinToString(" · ") { g ->
        "${g.protocol.lowercase()}: ${g.packets.size} packets" }) {
        Column(Modifier.testTag("arena"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            groups.forEach { g ->
                val minutes = ((g.nowMs - g.windowStartMs) / 60_000).toInt()
                ArenaGroupView(g, model.instruments, if (minutes < 1) "UNDER 1 MIN" else "$minutes MIN")
            }
            ArenaKey()
            if (live.size > 4) androidx.compose.material3.Text("The arena shows the first four ready radios.", fontSize = 12.sp, color = Pal.muted)
        }
    }
}
