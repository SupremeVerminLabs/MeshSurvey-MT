package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.update.UpdateChannel
import meshsurvey.core.update.UpdateOffer

/** One-line summary for the collapsed Settings group. */
fun updatesSummary(model: UiModel): String = when (val s = model.updater.state) {
    is AppUpdater.State.Available -> "update available: ${s.offer.manifest.channel.label} ${s.offer.manifest.version}"
    is AppUpdater.State.Downloading -> "downloading ${(s.progress * 100).toInt()}%"
    else -> when (model.platform.updateSupport) {
        is UpdateSupport.Available -> "${model.updater.channel.label} channel · check when you choose"
        is UpdateSupport.Unavailable -> "not available for this build"
    }
}

@Composable
fun UpdatesSection(model: UiModel) {
    val updater = model.updater
    val support = model.platform.updateSupport
    Text("This build: ${model.engine.appVersion}" + ((support as? UpdateSupport.Available)?.let { " (build ${it.build})" } ?: ""), fontSize = 12.sp)
    if (support is UpdateSupport.Unavailable) {
        Text(support.reason, fontSize = 12.sp, color = Pal.muted)
        return
    }
    support as UpdateSupport.Available
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        UpdateChannel.entries.forEach { c ->
            FilterChip(updater.channel == c, { updater.selectChannel(c) }, { Text(c.label) }, enabled = !updater.busy,
                modifier = Modifier.heightIn(min = 48.dp))
        }
    }
    Text(when (updater.channel) {
        UpdateChannel.BETA -> "Beta: builds the developer has tagged as beta."
        UpdateChannel.ALPHA -> "Alpha: the newest build, not tested. Also offers a beta when it is newer."
    }, fontSize = 12.sp, color = Pal.muted)

    OutlinedButton(onClick = { updater.check() }, enabled = !updater.busy && !model.offlineMode, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(if (updater.state is AppUpdater.State.Checking) "Checking…" else "Check for updates")
    }
    if (model.offlineMode) Text("Offline mode is on: turn it off (Map tiles) to check for updates.", fontSize = 12.sp, color = Pal.warn)

    when (val s = updater.state) {
        AppUpdater.State.Idle, AppUpdater.State.Checking -> {}
        is AppUpdater.State.UpToDate -> Text(s.message, fontSize = 12.sp)
        is AppUpdater.State.Available -> {
            Text("Update available: ${offerLabel(s.offer)}", fontSize = 13.sp)
            s.note?.let { Text(it, fontSize = 12.sp, color = Pal.warn) }
            Button(onClick = { updater.install() }, enabled = !model.offlineMode, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Download and install (${mb(s.offer.file.size)})")
            }
        }
        is AppUpdater.State.Downloading -> {
            Text("Downloading ${offerLabel(s.offer)}: ${(s.progress * 100).toInt()}%", fontSize = 12.sp)
            LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
        }
        is AppUpdater.State.Done -> Text(s.message, fontSize = 12.sp)
        is AppUpdater.State.Failed -> Text(s.message, fontSize = 12.sp, color = Pal.warn)
    }

    Text("Checking contacts github.com, which sees your IP address; nothing about you or your data is sent. " +
        "Nothing is downloaded until you tap Download and install. The file's size and SHA-256 are checked before installing. " +
        when (support.platform) {
            "android" -> "Android then asks you to confirm the install. Your data is kept."
            "windows" -> "MeshSurvey closes while the Windows installer runs; start it again afterwards. Your data is kept."
            else -> ""
        }, fontSize = 11.sp, color = Pal.muted)
}

private fun offerLabel(o: UpdateOffer) = "${o.manifest.channel.label} ${o.manifest.version} (build ${o.manifest.build})"

private fun mb(bytes: Long): String {
    val tenths = (bytes * 10 + 512 * 1024) / (1024 * 1024)
    return "${tenths / 10}.${tenths % 10} MB"
}
