package meshsurvey.ui.builder

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import meshsurvey.core.hardware.HwCategory
import meshsurvey.core.hardware.StepImport
import meshsurvey.ui.Pal
import meshsurvey.ui.PickedFile

/**
 * Packs tab, computers only: pick manufacturers' STEP files and get a hardware pack with a real-size model for each.
 * Nothing is uploaded; the pack is marked device only.
 */
@Composable
fun StepImportSection(support: StepImportSupport, store: HardwarePackStore, pickFiles: ((List<PickedFile>) -> Unit) -> Unit,
                      todayText: () -> String, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var packName by remember { mutableStateOf("My STEP parts") }
    var maker by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(HwCategory.MODULE) }
    var ownCommand by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf("") }
    var units by remember { mutableStateOf(StepImport.Units.AUTO) }
    var zUp by remember { mutableStateOf(true) }
    var check by remember { mutableStateOf<StepImportSupport.Check?>(null) }
    var checking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<List<String>>(emptyList()) }
    val command = custom.takeIf { ownCommand && it.isNotBlank() }

    fun recheck() { checking = true; scope.launch { check = runCatching { support.check(command) }.getOrElse { StepImportSupport.Check(false, "Couldn't check: ${it.message}") }; checking = false } }
    LaunchedEffect(Unit) { recheck() }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Make a pack from STEP files", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text("Turns makers' 3D CAD files (.step or .stp) into real-size models for the builder, on this computer. Each file becomes a " +
            "part with its size measured from the model. The pack is kept on this computer only: makers' CAD files usually come with " +
            "terms about sharing, so check those before passing the models on.", fontSize = 12.sp)
        val c = check
        Text(when { checking -> "Looking for a converter…"; c == null -> ""; else -> c.description }, fontSize = 12.sp,
            color = if (c?.ready == true) Pal.muted else Pal.bad)
        TextButton(onClick = { recheck() }, enabled = !checking) { Text("Check again") }
        OutlinedTextField(packName, { packName = it.take(60) }, label = { Text("Pack name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(maker, { maker = it.take(60) }, label = { Text("Maker (for example RAKwireless)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Kind of part", fontSize = 12.sp, color = Pal.muted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HwCategory.entries.forEach { k -> FilterChip(selected = category == k, onClick = { category = k }, label = { Text(k.label) }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ownCommand, { ownCommand = it; recheck() })
            Text("Use my own converter command", fontSize = 12.sp)
        }
        if (ownCommand) {
            Text("Any program that reads a STEP file and writes a .glb, .obj or .stl. Put {in} where the STEP file goes and {out} where " +
                "the model goes, with its ending, for example: converter {in} -o {out}.stl. It runs directly, not through a command prompt.",
                fontSize = 12.sp, color = Pal.muted)
            OutlinedTextField(custom, { custom = it.take(400) }, label = { Text("Converter command") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { recheck() }) { Text("Check the command") }
            Text("Units in the converter's file", fontSize = 12.sp, color = Pal.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StepImport.Units.entries.forEach { u -> FilterChip(selected = units == u, onClick = { units = u }, label = { Text(u.label) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(zUp, { zUp = it })
                Text("Up is Z in the file (most CAD programs)", fontSize = 12.sp)
            }
        }
        OutlinedButton(enabled = busy == null && check?.ready == true, onClick = {
            pickFiles { files ->
                if (files.isEmpty()) return@pickFiles
                busy = "Starting…"; report = emptyList()
                scope.launch {
                    val lines = mutableListOf<String>()
                    runCatching {
                        val r = StepPackMaker.make(support, files, packName, maker, category,
                            StepImport.Options(units = if (command == null) StepImport.Units.AUTO else units, zUp = zUp), command, todayText()) { busy = it }
                        lines += r.report
                        val made = r.files
                        if (made != null) {
                            busy = "Checking the pack…"
                            val installed = store.install(made.map { (n, b) -> PickedFile(n) { b } })
                            lines.add(0, if (installed.unchanged) "${installed.pack.name} is already kept here with these models; nothing changed."
                                else "Kept ${installed.pack.name} with ${r.parts} part${if (r.parts == 1) "" else "s"}. They're in the Catalog under ${category.label}.")
                        } else lines.add(0, "No pack was made.")
                    }.onFailure { lines += "Stopped: ${it.message ?: it}" }
                    report = lines; busy = null; onChanged()
                }
            }
        }) { Text(busy ?: "Pick STEP files and make the pack") }
        report.forEach { Text(it, fontSize = 12.sp) }
    }
}
