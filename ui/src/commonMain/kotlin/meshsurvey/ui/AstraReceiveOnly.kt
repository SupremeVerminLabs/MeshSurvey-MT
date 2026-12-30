package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.radio.RadioState

/**
 * Frame 09, Receive only: the transmission lock and what it allows, from the app's real state. The list follows what RX only
 * actually blocks in the code: every send through the radio link (messages, tests, pings, answers) and changes to a radio's
 * settings or temporary presets. Listening and saved surveys are never affected.
 *
 * The page body only (it scrolls and has its action at the foot). The Radios tab opens it under its own back row; the shell can
 * open it the same way from the status strip's RX ONLY key. [onDone] closes it (the Keep RX only on action); without it that
 * action is left out.
 *
 * This page only ever switches RX only on. Switching it off stays where it was: the RX ONLY key in the status strip and Settings,
 * both behind their confirmation.
 */
@Composable
fun AxReceiveOnlyPage(model: UiModel, onDone: (() -> Unit)? = null) {
    val t = Ax.tk
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val radios = activeReceivers(model)
    val states = radios.map { e -> key(e) { e.radioStatus.collectAsState().value.state } }
    val ready = states.count { it == RadioState.READY }
    val sending = stoppableRunning(model)
    AxPageBody(footer = {
        if (!rxOnly) AxPrimaryButton("Turn RX only on", Modifier.fillMaxWidth(), icon = "lock") { model.station.setRxOnly(true) }
        else if (onDone != null) AxPrimaryButton("Keep RX only on", Modifier.fillMaxWidth(), icon = "shield", onClick = onDone)
    }) {
        AxPanel(highlight = rxOnly, warn = !rxOnly) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("TRANSMISSION LOCK", style = axLabel(15.sp), color = if (rxOnly) t.accent else t.warning, modifier = Modifier.weight(1f))
                    AxIcon(if (rxOnly) "lock" else "send", size = 26.dp, tint = if (rxOnly) t.accent else t.warning)
                }
                Text(if (rxOnly) "RX only is on" else "RX only is off", style = Condensed.copy(fontSize = 34.sp), color = t.text, maxLines = 1)
                Text(when {
                    !rxOnly -> "Tests you start may transmit. Passive logging never does."
                    radios.isEmpty() -> "No radio connected. Listening starts when one connects."
                    ready == 0 -> "Listening starts once a radio is ready."
                    ready == 1 && radios.size == 1 -> "Listening is available on the connected radio."
                    ready == 2 && radios.size == 2 -> "Listening is available on both radios."
                    ready == radios.size -> "Listening is available on all $ready radios."
                    else -> "Listening is available on $ready of ${radios.size} radios."
                }, fontSize = 15.sp, color = t.secondary)
            }
        }
        if (!rxOnly && sending) AxNotice("This app is sending now", "Use STOP NOW at the top to end it at once.", icon = "send")
        AxSection(if (rxOnly) "While locked" else "Right now")
        AxPanel {
            val listen = if (ready > 0) "Available" else if (radios.isEmpty()) "No radio" else "Waiting"
            AxValueRow("Passive signal logging", listen, valueColor = if (ready > 0) t.accent else t.secondary)
            AxValueRow("Open saved surveys", "Available", valueColor = t.accent)
            AxValueRow("Send messages", if (rxOnly) "Blocked" else "Allowed", valueColor = if (rxOnly) t.warning else t.text)
            AxValueRow("Active tests", if (rxOnly) "Blocked" else "Allowed", valueColor = if (rxOnly) t.warning else t.text)
            AxValueRow("Radio changes", if (rxOnly) "Blocked" else "You confirm each", valueColor = if (rxOnly) t.warning else t.text, divider = false)
        }
        Text("Active tests cover link tests, pings and automatic answers. Radio changes cover settings and temporary test presets; " +
            "restoring a radio's saved settings stays possible.", fontSize = 13.sp, color = t.secondary)
        Text("This describes what this app does. It can't silence the radio's own firmware: radios still send node info, telemetry " +
            "and position and relay others' packets as they are set up.", fontSize = 14.sp, color = t.secondary)
        if (rxOnly) Text("To let tests you start transmit, tap RX ONLY at the top.", fontSize = 14.sp, color = t.secondary)
    }
}
