package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.radio.RadioState
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.toolkit.Firmware

/** The radio a firmware install is for, as the screen shows it. */
internal data class FwRadio(val name: String, val protocol: MeshProtocol, val hwModel: String?, val board: Firmware.Board?,
                            val current: Firmware.Version?, val port: String?, val engine: SurveyEngine?)

/** A firmware file ready to install, with what the checks found. */
internal class FwFile(val name: String, val bytes: ByteArray, val source: String, val version: Firmware.Version?,
                      val nameCheck: Firmware.FileCheck, val uf2: Firmware.FileCheck?) {
    val ok get() = nameCheck.ok && (uf2?.ok ?: false)
}

internal enum class FwStep(val label: String) {
    IDLE(""), DISCONNECT("Letting go of the radio"), RESET("Restarting it into its USB drive"), WAIT_DRIVE("Waiting for the radio's USB drive"),
    PRESS_RESET("Press the radio's reset button twice, quickly"), COPY("Copying the firmware"), RESTART("Radio is restarting with the new firmware"),
    DONE("Done"), FAILED("Stopped")
}

/** Firmware state lives here so it survives switching tabs. Nothing is written to a radio until [install], after a confirm. */
class FirmwareManager(private val platform: PlatformServices, private val clockMs: () -> Long, private val scope: CoroutineScope) {
    var releases by mutableStateOf<List<Firmware.Release>>(emptyList())
    var checking by mutableStateOf(false)
    var checkedNote by mutableStateOf<String?>(null)
    var includePre by mutableStateOf(false)
    internal var file by mutableStateOf<FwFile?>(null)
    var fileWorking by mutableStateOf<String?>(null)
    var fileProgress by mutableStateOf(0f)
    var fileError by mutableStateOf<String?>(null)
    internal var step by mutableStateOf(FwStep.IDLE)
    var stepProgress by mutableStateOf(0f)
    var stepNote by mutableStateOf<String?>(null)
    var demo by mutableStateOf(false)
    private var installing = false

    fun check() {
        if (checking) return
        checking = true; checkedNote = null
        scope.launch {
            try {
                val json = if (demo) DEMO_RELEASES else withContext(Dispatchers.Default) { platform.httpGet(Firmware.MESHTASTIC_RELEASES) }
                releases = Firmware.parseReleases(json)
                checkedNote = if (releases.isEmpty()) "No releases came back. Try again later." else null
            } catch (e: Exception) {
                checkedNote = "Couldn't reach the release list: ${e.message ?: e::class.simpleName}"
            } finally { checking = false }
        }
    }

    internal fun fetch(release: Firmware.Release, radio: FwRadio) {
        val board = radio.board ?: run { fileError = "This radio's board isn't in the list, so pick the file by hand."; return }
        val asset = Firmware.assetFor(release, board.arch) ?: run { fileError = "This release has no files for the ${board.arch.label} chip."; return }
        if (demo) { useBytes(DEMO_FILE.format(board.target, release.version?.raw ?: "x"), Firmware.makeUf2(48, board.arch.uf2Family), "Release ${release.version?.short}", radio); return }
        val fw = platform.firmware ?: run { fileError = "Downloading firmware works in the computer app."; return }
        fileError = null; fileWorking = "Downloading ${asset.name}"; fileProgress = 0f
        scope.launch {
            try {
                val (name, bytes) = withContext(Dispatchers.Default) {
                    val zip = fw.download(asset) { p -> fileProgress = p }
                    val entry = Firmware.entryFor(zip.names, board) ?: throw IllegalStateException("The release zip has no file named for ${board.target}.")
                    entry.substringAfterLast('/') to zip.read(entry)
                }
                useBytes(name, bytes, "Release ${release.version?.short}" + if (asset.sha256 != null) ", checksum matched" else "", radio)
            } catch (e: Exception) { fileError = e.message ?: e.toString() } finally { fileWorking = null }
        }
    }

    internal fun pick(radio: FwRadio) {
        fileError = null
        platform.openFiles { files ->
            val f = files.firstOrNull() ?: return@openFiles
            scope.launch {
                fileWorking = "Reading ${f.name}"
                try {
                    val bytes = withContext(Dispatchers.Default) { f.read() }
                    if (bytes.size > 32 * 1024 * 1024) throw IllegalStateException("That file is too large to be firmware.")
                    useBytes(f.name, bytes, "File you picked", radio)
                } catch (e: Exception) { fileError = e.message ?: e.toString() } finally { fileWorking = null }
            }
        }
    }

    internal fun useBytes(name: String, bytes: ByteArray, source: String, radio: FwRadio) {
        val nameCheck = Firmware.checkName(name, radio.board, radio.current)
        val uf2 = if (name.endsWith(".uf2", ignoreCase = true)) Firmware.checkUf2(bytes, radio.board?.arch) else null
        file = FwFile(name, bytes, source, Firmware.version(name), nameCheck, uf2)
        step = FwStep.IDLE; stepNote = null
    }

    fun clearFile() { file = null; step = FwStep.IDLE; stepNote = null }

    /** Runs the install for one radio. Called only from the confirm dialog. */
    internal fun install(radio: FwRadio) {
        val f = file ?: return
        if (installing || !f.ok) return
        installing = true; stepNote = null; stepProgress = 0f
        scope.launch {
            try {
                if (demo) { for (s in listOf(FwStep.DISCONNECT, FwStep.RESET, FwStep.WAIT_DRIVE, FwStep.COPY, FwStep.RESTART)) { step = s; delay(600) }
                    step = FwStep.DONE; stepNote = "Demo only: nothing was sent to a radio."; return@launch }
                val fw = platform.firmware ?: throw IllegalStateException("Installing works in the computer app.")
                val before = withContext(Dispatchers.Default) { fw.uf2Drives() }.map { it.path }.toSet()
                step = FwStep.DISCONNECT
                radio.engine?.disconnect()
                // A test preset restore keeps the link open a moment longer (SurveyEngine.isClosing): the 1200-baud reset
                // must wait for the port to be free, or it fails and the radio never enters its bootloader (review M1).
                val closeStart = clockMs()
                while (radio.engine?.isClosing == true && clockMs() - closeStart < 10_000) delay(200)
                delay(1500)
                step = FwStep.RESET
                val port = radio.port
                if (port != null) withContext(Dispatchers.Default) { fw.resetToBootloader(port) }?.let { stepNote = it }
                step = FwStep.WAIT_DRIVE
                var drive: Uf2Drive? = null
                val start = clockMs()
                while (drive == null && clockMs() - start < 150_000) {
                    val now = withContext(Dispatchers.Default) { fw.uf2Drives() }
                    // Only a drive that appeared after the reset: a board drive that was already mounted belongs to another
                    // board, and copying to it would install this radio's firmware on that board (review M1).
                    drive = now.firstOrNull { it.path !in before }
                    if (drive == null) {
                        if (clockMs() - start > 20_000) step = FwStep.PRESS_RESET
                        delay(1000)
                    }
                }
                val d = drive ?: throw IllegalStateException("No radio drive showed up. Nothing was installed; the radio is unchanged." +
                    if (before.isNotEmpty()) " Board drives that were already plugged in were ignored: unplug other boards and try again." else "")
                val arch = radio.board?.arch
                val id = d.boardId.orEmpty()
                if (arch == Firmware.Arch.NRF52840 && id.contains("RP2", ignoreCase = true) ||
                    (arch == Firmware.Arch.RP2040 || arch == Firmware.Arch.RP2350) && id.contains("nRF52", ignoreCase = true))
                    throw IllegalStateException("The drive that appeared (${d.label}) belongs to a different kind of board, so nothing was copied.")
                step = FwStep.COPY; stepProgress = 0f
                withContext(Dispatchers.Default) { fw.copyToDrive(d, f.name, f.bytes) { p -> stepProgress = p } }?.let { throw IllegalStateException(it) }
                step = FwStep.RESTART
                val gone = clockMs()
                while (clockMs() - gone < 15_000 && withContext(Dispatchers.Default) { fw.uf2Drives() }.any { it.path == d.path }) delay(500)
                step = FwStep.DONE
                stepNote = "Reconnect the radio in Radios, then come back here to see its new version."
            } catch (e: Exception) {
                step = FwStep.FAILED; stepNote = e.message ?: e.toString()
            } finally { installing = false }
        }
    }

    /** The example on screen: a made-up RAK4631 on 2.5.20 with two made-up releases and a checked file. Nothing is sent. */
    fun showExample() {
        demo = true; releases = Firmware.parseReleases(DEMO_RELEASES)
        val b = DEMO_RADIO.board!!
        useBytes("firmware-rak4631-2.6.11.60ec05e.uf2", Firmware.makeUf2(48, b.arch.uf2Family), "Release 2.6.11", DEMO_RADIO)
    }

    companion object {
        internal val DEMO_RADIO = FwRadio("Demo radio", MeshProtocol.MESHTASTIC, "RAK4631", Firmware.boardFor("RAK4631"), Firmware.version("2.5.20.4c97351"), "COM7", null)
        private const val DEMO_FILE = "firmware-%s-%s.uf2"
        internal val DEMO_RELEASES = """[
          {"tag_name":"v2.7.3.f2a91c4","name":"Meshtastic Firmware 2.7.3 Alpha","prerelease":true,"published_at":"2026-12-09T18:00:00Z",
           "body":"Made-up example release for the demo.","assets":[{"name":"firmware-nrf52840-2.7.3.f2a91c4.zip","browser_download_url":"https://example.invalid/a.zip","size":1}]},
          {"tag_name":"v2.6.11.60ec05e","name":"Meshtastic Firmware 2.6.11 Beta","prerelease":false,"published_at":"2026-11-20T18:00:00Z",
           "body":"Made-up example release for the demo. Better battery reporting, steadier USB connection, smaller fixes.",
           "assets":[{"name":"firmware-nrf52840-2.6.11.60ec05e.zip","browser_download_url":"https://example.invalid/n.zip","size":1}]}
        ]"""
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FirmwareScreen(model: UiModel) {
    val fm = model.firmwareUpdates
    val all by model.station.receivers.collectAsState()
    val radios = all.mapNotNull { e ->
        val st = e.radioStatus.collectAsState().value
        if (st.state != RadioState.READY) return@mapNotNull null
        val i = st.info
        val hw = i.hwModel?.let { MeshEnums.hwModelName(it) }
        val opt = model.connectedOption[e]
        FwRadio(radioName(i.protocol, i.myNodeNum ?: 0, null), i.protocol, hw, Firmware.boardFor(hw), Firmware.version(i.firmware),
            opt?.takeIf { it.startsWith("serial:") }?.removePrefix("serial:"), e)
    }
    var pick by remember { mutableStateOf(0) }
    val radio = if (fm.demo) FirmwareManager.DEMO_RADIO else radios.getOrNull(pick) ?: radios.firstOrNull()
    var confirm by remember { mutableStateOf(false) }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!LocalCompact.current) Text("17 / KEEP RADIOS CURRENT", fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted)
        Text("FIRMWARE UPDATES", style = Condensed, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("See what your radio runs, check for newer firmware, and install it over USB. Nothing is installed until you confirm, " +
            "and each install asks again.", fontSize = 14.sp)

        if (radio == null) {
            GearPanel("F1", "THIS RADIO") {
                Text("Connect a radio in Radios first. A USB cable is needed to install; Bluetooth is fine for checking versions.", fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GearPill("Go to Radios", false) { model.tabRequest = Tab.SETUP }
                    GearPill("Show an example", false) { fm.showExample() }
                }
            }
            return@Column
        }

        GearPanel("F1", "THIS RADIO", right = { if (fm.demo) GearLamp("DEMO", Pal.warn) else GearLamp("CONNECTED", StageInk.rx) }) {
            if (!fm.demo && radios.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                radios.forEachIndexed { i, r -> GearPill(r.name, r == radio) { pick = i; fm.clearFile() } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GearReadout("RADIO", radio.name, width = 170.dp)
                GearReadout("FIRMWARE", radio.current?.short ?: "unknown", width = 120.dp)
                GearReadout("BOARD", radio.board?.label ?: radio.hwModel ?: "unknown", width = 230.dp)
                GearReadout("CHIP", radio.board?.arch?.label ?: "unknown", width = 120.dp)
                GearReadout("CABLE", if (radio.port != null) "USB ${radio.port}" else "not USB", width = 140.dp)
            }
            val method = radio.board?.arch?.method ?: Firmware.Method.UNKNOWN
            Text(when {
                radio.protocol == MeshProtocol.MESHCORE -> "MeshCore radios are updated with MeshCore's own flasher. If you have a .uf2 file for this board, you can install it here."
                method == Firmware.Method.UF2_DRIVE -> "This board installs by copying one file to its own USB drive. The app does the restart and the copy."
                method == Firmware.Method.WEB_FLASHER -> "ESP32 boards need the maker's flasher for now. You can still check what's new here."
                else -> "This board isn't in the app's list yet. Pick a .uf2 file by hand and the app checks it before installing."
            }, fontSize = 13.sp, color = Pal.muted)
            if (radio.protocol == MeshProtocol.MESHCORE || method == Firmware.Method.WEB_FLASHER)
                GearPill(if (radio.protocol == MeshProtocol.MESHCORE) "Open MeshCore flasher" else "Open Meshtastic web flasher", false) {
                    runCatching { uri.openUri(if (radio.protocol == MeshProtocol.MESHCORE) Firmware.MESHCORE_FLASHER else Firmware.MESHTASTIC_FLASHER) }
                }
            if (fm.demo) GearPill("Leave example", false) { fm.demo = false; fm.releases = emptyList(); fm.clearFile() }
        }

        if (radio.protocol == MeshProtocol.MESHTASTIC) GearPanel("F2", "WHAT'S AVAILABLE", right = { if (fm.checking) GearLamp("CHECKING", Pal.warn) }) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill(if (fm.releases.isEmpty()) "Check for updates" else "Check again", false) { fm.check() }
                GearPill("Include alpha builds", fm.includePre) { fm.includePre = !fm.includePre }
            }
            fm.checkedNote?.let { Text(it, fontSize = 12.sp, color = Pal.warn) }
            val stable = Firmware.latest(fm.releases, false)
            val alpha = Firmware.latest(fm.releases, true)?.takeIf { fm.includePre && it != stable }
            listOfNotNull(stable, alpha).forEach { r -> ReleaseRow(r, radio, fm) }
            if (fm.releases.isNotEmpty() && stable == null) Text("No stable release in the list.", fontSize = 12.sp, color = Pal.muted)
        }

        GearPanel("F3", "INSTALL") {
            val f = fm.file
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GearPill(if (f == null) "Use a file I downloaded" else "Pick a different file", false) { fm.pick(radio) }
                if (f != null) GearPill("Clear", false) { fm.clearFile() }
            }
            fm.fileWorking?.let { w ->
                Text(w, fontSize = 12.sp, color = Pal.muted)
                Meter(fm.fileProgress)
            }
            fm.fileError?.let { Text(it, fontSize = 12.sp, color = Pal.bad) }
            if (f == null) Text("Get a version above, or pick a .uf2 file you downloaded from the firmware's release page.", fontSize = 12.sp, color = Pal.muted)
            else {
                Text(f.name, fontFamily = MonoFamily, fontSize = 13.sp)
                Text("${f.source} · ${f.bytes.size / 1024} KB · ${Firmware.stepText(radio.current, f.version)}", fontSize = 12.sp, color = Pal.muted)
                (f.nameCheck.problems + (f.uf2?.problems ?: listOf("Only .uf2 files can be installed from this app."))).forEach { CheckLine(it, Pal.bad) }
                (f.nameCheck.notes + (f.uf2?.notes ?: emptyList())).forEach { CheckLine(it, Pal.warn) }
                if (f.ok) CheckLine("The file passed every check.", Pal.ok)
                val canInstall = f.ok && (fm.demo || (radio.port != null && model.platform.firmware != null))
                if (f.ok && !canInstall) Text(if (model.platform.firmware == null) "Installing works from the Windows app (or the maker's flasher)."
                    else "Connect this radio by USB cable to install.", fontSize = 12.sp, color = Pal.warn)
                if (fm.step == FwStep.IDLE || fm.step == FwStep.FAILED || fm.step == FwStep.DONE)
                    GearPill("Install on ${radio.name}", canInstall) { if (canInstall) confirm = true }
            }
            if (fm.step != FwStep.IDLE) {
                val c = when (fm.step) { FwStep.DONE -> Pal.ok; FwStep.FAILED -> Pal.bad; FwStep.PRESS_RESET -> Pal.warn; else -> StageInk.rx }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Led(c, 10.dp); Text(fm.step.label.uppercase(), style = Condensed, fontSize = 16.sp, color = c)
                }
                if (fm.step == FwStep.COPY) Meter(fm.stepProgress)
                fm.stepNote?.let { Text(it, fontSize = 13.sp) }
            }
        }

        GearPanel("F4", "GOOD TO KNOW") {
            listOf(
                "Keep the cable plugged in until the radio restarts. If it's pulled mid-copy, plug it back in and install again.",
                "Settings and keys normally stay. To be safe, save a settings backup in Fleet health first.",
                "Going back to an older version can reset some settings.",
                "If the radio's drive doesn't appear, press its reset button twice quickly. The app keeps watching for about two minutes.",
            ).forEach { CheckLine(it, Pal.muted) }
            GearPill("Open Fleet health", false) { model.tabRequest = Tab.FLEET }
        }
    }

    val f = fm.file
    if (confirm && f != null && radio != null) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Install firmware on ${radio.name}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${Firmware.stepText(radio.current, f.version)} on the ${radio.board?.label ?: radio.hwModel ?: "radio"}" +
                    (radio.port?.let { " (USB $it)" } ?: "") + ".")
                Text("File: ${f.name}", fontFamily = MonoFamily, fontSize = 12.sp)
                Text("The app lets go of the radio, restarts it into its USB drive and copies the file. Keep the cable in until it restarts.", fontSize = 13.sp)
                Text("Board drives that are already plugged in are ignored; the app only copies to the drive that appears after this radio restarts.", fontSize = 13.sp, color = Pal.muted)
                if (fm.demo) Text("This is the example: nothing is sent to a radio.", fontSize = 13.sp, color = Pal.warn)
            }
        },
        confirmButton = { TextButton(onClick = { confirm = false; fm.install(radio) }) { Text("Install now") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}

@Composable
private fun ReleaseRow(r: Firmware.Release, radio: FwRadio, fm: FirmwareManager) {
    val v = r.version
    val newer = v != null && radio.current != null && v > radio.current
    val same = v != null && radio.current != null && v.compareTo(radio.current) == 0
    Column(Modifier.fillMaxWidth().fieldWell().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(v?.short ?: r.tag, style = Condensed, fontSize = 22.sp)
            GearLamp(if (r.prerelease) "ALPHA" else "STABLE", if (r.prerelease) Pal.warn else Pal.ok)
            if (newer) GearLamp("NEWER", StageInk.rx) else if (same) GearLamp("INSTALLED", Pal.muted)
            Box(Modifier.weight(1f))
            r.publishedAt?.take(10)?.let { Text(it, fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted) }
        }
        if (r.notes.isNotBlank()) Text(r.notes.lineSequence().map { it.trim().trimStart('#', '*', '-', ' ') }.filter { it.isNotBlank() }
            .take(4).joinToString(" · ").take(280), fontSize = 12.sp, color = Pal.muted)
        val fits = radio.board?.let { Firmware.assetFor(r, it.arch) } != null
        if (radio.board?.arch?.method == Firmware.Method.UF2_DRIVE)
            GearPill(if (fits) "Get this version" else "No file for this chip", false) { if (fits) fm.fetch(r, radio) }
    }
}

@Composable
private fun CheckLine(text: String, color: androidx.compose.ui.graphics.Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(6.dp).background(color))
        Text(text, fontSize = 13.sp)
    }
}

@Composable
private fun Meter(p: Float) {
    val c = StageInk.rx
    Box(Modifier.fillMaxWidth().height(8.dp).fieldWell()) {
        Box(Modifier.fillMaxWidth(p.coerceIn(0f, 1f)).height(8.dp).background(c))
    }
}

