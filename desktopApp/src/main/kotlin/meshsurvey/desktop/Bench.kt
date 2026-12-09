package meshsurvey.desktop

import com.fazecast.jSerialComm.SerialPort
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.analysis.LiveCompare
import meshsurvey.core.analysis.BenchEvidence
import meshsurvey.core.analysis.DualScoring
import meshsurvey.core.model.TxStatus
import meshsurvey.core.model.TestRole
import meshsurvey.core.store.JdbcSqlDriver
import meshsurvey.ui.JvmClock
import meshsurvey.core.engine.Edition
import meshsurvey.core.engine.Station
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.model.PresetChangeStatus
import meshsurvey.core.preset.ConfigEdit
import meshsurvey.core.preset.ConfigEditor
import meshsurvey.core.preset.ConfigWriteStatus
import meshsurvey.core.preset.FileBackupStore
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.Wire
import meshsurvey.core.radio.RadioListener
import meshsurvey.core.radio.RadioState
import meshsurvey.core.sim.SimWorld
import meshsurvey.core.sim.SimulatedLink
import meshsurvey.core.store.SqlStore
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.swing.SwingUtilities

/**
 * Bench checks for radios connected over USB (or one simulated radio with --sim), for the hardware validation list.
 *
 *   MeshSurvey --bench --ports COM3,COM5 [--allow-tx] [--allow-config] [--out report.md]
 *   MeshSurvey --bench --sim --allow-tx --allow-config            (CI: proves the runner itself, says nothing about hardware)
 *
 * Uses its own temporary database; the user's survey data is never touched. Listen-only by default:
 *  --allow-tx      sends ONE test ping from the first radio to the second (or to the simulated peer)
 *  --allow-config  changes settings and restores them: hop limit edit + Restore last save (U-81), and a temporary
 *                  test preset change + restore. Every change is restored before the run ends, and the report says
 *                  if anything could not be confirmed.
 * Writes a Markdown report; exit code 0 = no FAIL.
 */
object Bench {
    private class Check(val id: String, val title: String) { var status = "SKIP"; var detail = "" }

    private fun <T> edt(block: () -> T): T {
        var r: Result<T>? = null
        SwingUtilities.invokeAndWait { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    fun run(args: List<String>): Int {
        fun value(flag: String) = args.indexOf(flag).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        val sim = "--sim" in args
        val allowTx = "--allow-tx" in args
        val allowConfig = "--allow-config" in args
        val ports = value("--ports")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val out = File(value("--out") ?: "meshsurvey-bench-$stamp.md")
        if (!sim && ports.isEmpty()) {
            println("Usage: --bench --ports COM3[,COM5] [--allow-tx] [--allow-config] [--out report.md]   (or --bench --sim)")
            println("Serial ports now: " + SerialPort.getCommPorts().joinToString { "${it.systemPortName} (${it.descriptivePortName})" }.ifEmpty { "none" })
            return 2
        }

        val dir = Files.createTempDirectory("meshsurvey-bench").toFile()
        val clock = JvmClock()
        val store = SqlStore(JdbcSqlDriver("jdbc:sqlite:" + File(dir, "bench.db").absolutePath))
        val station = edt { Station(store, clock, Edition.LITE, APP_VERSION, configBackups = FileBackupStore(File(dir, "backups"))) }
        val world = SimWorld(seed = 3)
        val names = if (sim) listOf("SIM") else ports
        // Radio state changes per port, with seconds since start, for the report: a failure shows where the radio went.
        val t0 = System.currentTimeMillis()
        val stateLog = ArrayList<String>()
        fun watch(e: SurveyEngine, name: String) = e.radio.addListener(object : RadioListener {
            override fun onRadioState(state: RadioState, detail: String) {
                stateLog += "${(System.currentTimeMillis() - t0) / 1000} s · $name · $state · $detail"
            }
        })
        val engines = edt {
            // Reconnecting connections, as in the app: a radio restarts after every settings commit (firmware reboots 7 s
            // later) and a USB port can close while it does. A single-use connection never came back (bench B6, 2026-11-29).
            if (sim) listOf(station.primary.also { watch(it, "SIM"); it.connect(SimulatedLink(world, clock, { world.centerLat to world.centerLon })) })
            else ports.mapIndexed { i, p -> (if (i == 0) station.primary else station.addReceiver()).also { watch(it, p); it.connect { SerialLink(p) } } }
        }
        // The bench never writes a MeshCore channel by itself: the app's add-#wardriving-on-connect is off here (temporary database).
        edt { engines.forEach { it.probes.setAutoChannel(false) } }
        /** Set when a settings restore was not confirmed: no further settings changes in this run. */
        var restoreUnconfirmed: String? = null
        val checks = ArrayList<Check>()
        fun check(id: String, title: String, block: (Check) -> Unit) {
            val c = Check(id, title); checks += c
            print("$id $title … "); System.out.flush()
            try { block(c) } catch (t: Throwable) { c.status = "FAIL"; c.detail = "${t::class.simpleName}: ${t.message}" }
            println("${c.status}${if (c.detail.isNotEmpty()) " — ${c.detail}" else ""}")
        }
        /** Ticks the station once a second (on the UI thread, like the app) until [done] or [seconds] pass. */
        fun runFor(seconds: Int, done: () -> Boolean = { false }): Boolean {
            repeat(seconds) {
                edt { station.tick() }
                if (edt(done)) return true
                Thread.sleep(1000)
            }
            return edt(done)
        }

        try {
            // B1: each radio connects and finishes its config download
            engines.forEachIndexed { i, e ->
                check("B1.${i + 1}", "${names[i]}: connect and read configuration") { c ->
                    if (!runFor(45) { e.radio.state == RadioState.READY }) {
                        c.status = "FAIL"; c.detail = "state ${e.radio.state}" +
                            " (no reply to the MeshCore or Meshtastic request: a Bluetooth-only MeshCore companion has no USB interface, or another program holds the port)"
                        return@check
                    }
                    val inf = e.radio.info
                    c.status = "PASS"
                    c.detail = "${inf.myNodeNum?.let(MeshEnums::nodeId)} · ${inf.hwModel?.let(MeshEnums::hwModelName) ?: "model ?"} · " +
                        "firmware ${inf.firmware ?: "?"} · ${inf.preset ?: "?"} · ${inf.region ?: "?"} · ${inf.linkKind}"
                }
            }
            val ready = engines.filter { edt { it.radio.state == RadioState.READY } }
            // Mixed radios: Meshtastic-only checks run on Meshtastic radios; MeshCore radios get their own read-only checks (B9).
            val mt = ready.filter { edt { it.radio.protocol } == MeshProtocol.MESHTASTIC }
            val mcs = ready.filter { edt { it.radio.protocol } == MeshProtocol.MESHCORE }

            // B2: the settings editor's three sections arrive (exact bytes)
            mt.forEachIndexed { i, e ->
                check("B2.${i + 1}", "${names[engines.indexOf(e)]}: LoRa, device and position sections received") { c ->
                    val inf = edt { e.radio.info }
                    val missing = listOfNotNull("LoRa".takeIf { inf.loraRaw == null }, "device".takeIf { inf.deviceRaw == null },
                        "position".takeIf { inf.positionRaw == null })
                    c.status = if (missing.isEmpty()) "PASS" else "FAIL"
                    c.detail = if (missing.isEmpty()) "role ${ConfigEditor.roleName(ConfigEditor.field(inf.deviceRaw, ConfigEditor.DEVICE_ROLE).toInt())}"
                        else "missing: ${missing.joinToString()}"
                }
            }

            // B3 (U-80, VER-01): the radio answers the link-watch probes (heartbeat, then own-info request; local only, no RF).
            // Only a frame that can be a reply to the probe counts (RadioClient.heartbeatReplies / ownInfoReplies); other traffic does not.
            mt.forEachIndexed { i, e ->
                check("B3.${i + 1}", "${names[engines.indexOf(e)]}: answers a heartbeat (link check) within 10 s") { c ->
                    runFor(3)    // let any config traffic settle
                    val hb0 = edt { e.radio.heartbeatReplies }
                    edt { e.radio.sendHeartbeat() }
                    val t0 = System.currentTimeMillis()
                    val hb = runFor(10) { e.radio.heartbeatReplies > hb0 }
                    val secs = (System.currentTimeMillis() - t0) / 1000
                    var own = false
                    if (!hb) {
                        // fallback used by the link watch: the own-info request
                        val own0 = edt { e.radio.ownInfoReplies }
                        edt { e.radio.requestOwnInfo() }
                        own = runFor(10) { e.radio.ownInfoReplies > own0 }
                    }
                    val v = BenchEvidence.linkProbe(hb, own)
                    c.status = v.result.name
                    c.detail = v.detail + if (hb) " in about $secs s" else ""
                }
            }

            // B4 (U-80): two radios idle for 2 minutes: no false "link silent" on healthy USB links
            if (ready.size >= 2) check("B4", "two radios, 2 minutes: no false link stalls") { c ->
                runFor(120)
                val h = ready.map { edt { it.linkHealth.value } }
                c.status = if (h.all { it.stalls == 0 && it.drops == 0 }) "PASS" else "FAIL"
                c.detail = h.mapIndexed { i, x -> "${names[engines.indexOf(ready[i])]}: ${x.stalls} stall(s), ${x.drops} drop(s)" }.joinToString("; ")
            }

            // B5 (VER-02): one test ping A → B (needs --allow-tx). B is armed with a reference session first, and only a
            // reception with this test's session, sequence and packet id counts; refusal, ACK and reception at B are reported apart.
            check("B5", "one test ping from the first radio to the second") { c ->
                if (!allowTx) { c.detail = "needs --allow-tx"; return@check }
                val a = mt.firstOrNull() ?: run { c.detail = "no Meshtastic radio"; return@check }
                val b = mt.getOrNull(1)
                val peer = if (sim) world.peerNodeNum else b?.radio?.info?.myNodeNum ?: run { c.detail = "needs two radios"; return@check }
                val aNode = edt { a.radio.info.myNodeNum }
                val bNode = b?.let { edt { it.radio.info.myNodeNum } }
                if (b != null) edt { b.reference.start() }?.let { c.status = "FAIL"; c.detail = "could not arm the second radio's logging: $it"; return@check }
                val firstNew = (store.testTx().maxOfOrNull { it.id } ?: 0L) + 1
                val err = edt {
                    a.ab.setRole(TestRole.A_SURVEY)
                    a.ab.setPeer(peer, confirmed = true)
                    a.ab.sendSingle()
                }
                if (err != null) { c.status = "FAIL"; c.detail = "not sent: $err"; return@check }
                fun verdict() = BenchEvidence.ping(store.testTx().lastOrNull { it.id >= firstNew }, if (b != null) store.testRx(null) else emptyList(), aNode, bNode)
                runFor(60) {
                    val t = store.testTx().lastOrNull { it.id >= firstNew }
                    t != null && (t.status == TxStatus.NOT_TRANSMITTED || (t.status != TxStatus.SENT && verdict().result == BenchEvidence.Result.PASS))
                }
                val v = verdict()
                c.status = v.result.name
                val tx = store.testTx().lastOrNull { it.id >= firstNew }
                c.detail = v.detail + (if (tx?.routingError?.endsWith("39") == true || tx?.routingError == "PKI_SEND_FAIL_PUBLIC_KEY")
                    "; the first radio has no public key for the second: they have not heard each other's node info (same preset and channel needed)" else "")
            }

            // B6 (U-81): settings editor round trip on the first radio (needs --allow-config)
            check("B6", "settings editor: change hop limit, confirm, Restore last save, confirm") { c ->
                if (!allowConfig) { c.detail = "needs --allow-config"; return@check }
                val e = mt.firstOrNull() ?: run { c.detail = "no Meshtastic radio"; return@check }
                val ed = e.configEditor
                edt { ed.save() }?.let { c.status = "FAIL"; c.detail = "save: $it"; return@check }
                val saved = edt { ed.savedFor(e.radio.info.myNodeNum)!! }
                val hops = edt { e.radio.info.hopLimit ?: 3 }
                val target = if (hops == 3) 4 else 3
                edt { ed.apply(ed.plan(ConfigEdit(hopLimit = target))) }?.let { c.status = "FAIL"; c.detail = "edit refused: $it"; return@check }
                runFor(200) { ed.write.value?.status != ConfigWriteStatus.WRITING }
                val w1 = edt { ed.write.value }
                edt { ed.apply(ed.planRestore()) }?.let {
                    if (!it.contains("already matches")) restoreUnconfirmed = "${names[engines.indexOf(e)]}: hop limit was $hops before the test and may now be $target; " +
                        "the restore was refused ($it). Check it by hand (official app or the radio's screen)"
                    c.status = "FAIL"; c.detail = "edit ${w1?.status}; restore refused: $it"; return@check
                }
                runFor(200) { ed.write.value?.status != ConfigWriteStatus.WRITING }
                val w2 = edt { ed.write.value }
                val back = edt { e.radio.info.loraRaw?.let { Wire.sameFields(it, saved.lora) } == true }
                c.status = if (w1?.status == ConfigWriteStatus.CONFIRMED && w2?.status == ConfigWriteStatus.CONFIRMED && back) "PASS" else "FAIL"
                c.detail = "hops $hops → $target: ${w1?.status}${w1?.note?.let { " ($it)" } ?: ""}; restore: ${w2?.status}${w2?.note?.let { " ($it)" } ?: ""}; " +
                    "LoRa matches saved copy: $back"
                if (w2?.status != ConfigWriteStatus.CONFIRMED || !back) {
                    restoreUnconfirmed = "${names[engines.indexOf(e)]}: hop limit was $hops before the test and may now be $target; " +
                        "radio state ${edt { e.radio.state }}. Check it by hand (official app or the radio's screen)"
                    c.detail += ". RESTORE NOT CONFIRMED — $restoreUnconfirmed"
                }
            }

            // B7 (U-79): temporary test preset and restore on the first radio (needs --allow-config)
            check("B7", "temporary test preset, then restore") { c ->
                if (!allowConfig) { c.detail = "needs --allow-config"; return@check }
                restoreUnconfirmed?.let { c.detail = "not run: B6's restore was not confirmed, so no further settings changes"; return@check }
                val e = mt.firstOrNull() ?: run { c.detail = "no Meshtastic radio"; return@check }
                val cur = edt { e.radio.info.modemPreset ?: 0 }
                val target = if (cur == 8) 6 else 8      // SHORT_TURBO ↔ SHORT_FAST: different from the current preset
                val plan = edt { e.presets.plan(target) }
                if (plan.blockers.isNotEmpty()) { c.detail = "not possible on this radio: ${plan.blockers.first()}"; return@check }
                edt { e.presets.apply(plan, autoRestore = false) }?.let { c.status = "FAIL"; c.detail = "apply refused: $it"; return@check }
                val active = runFor(120) { e.presetChange.value?.status == PresetChangeStatus.ACTIVE }
                edt { e.presets.restore() }?.let { c.status = "FAIL"; c.detail = "restore refused: $it (RESTORE BY HAND)"; return@check }
                val restored = runFor(120) { e.presetChange.value == null }
                c.status = if (active && restored) "PASS" else "FAIL"
                c.detail = "changed to ${MeshEnums.preset(target)}: ${if (active) "confirmed" else "NOT confirmed"}; restore: " +
                    if (restored) "confirmed" else "NOT confirmed — check the radio's preset by hand"
            }

            // B8: two radios side by side for 5 minutes: packets heard by both are matched (Dual tab scoring)
            if (mt.size >= 2) check("B8", "two Meshtastic radios, 5 minutes of listening: Dual tab score") { c ->
                val start = clock.wallMs()
                runFor(300)
                val (a, b) = mt[0] to mt[1]
                val s = edt {
                    val now = clock.wallMs()
                    DualScoring.score(LiveCompare.compare(store, "A" to a.radio.info.myNodeNum!!, "B" to b.radio.info.myNodeNum!!, start, now,
                        a.openWindow(now), b.openWindow(now)))
                }
                // Scoring needs both radios' preset and frequency known and equal (MET-02): say so rather than "quiet mesh".
                c.status = if (s.comparable > 0) "PASS" else "INFO"
                c.detail = "${s.both} heard by both, ${s.aOnly} only A, ${s.bOnly} only B, ${s.excludedLinkGaps} left out for link gaps, " +
                    "${s.excludedOther} for different settings or ambiguous ids, ${s.excludedUnknownSettings} for settings not known" + when {
                        s.comparable > 0 -> " (counts only: the bench does not confirm the radios are side by side, so no leader is named)"
                        s.excludedOther + s.excludedUnknownSettings > 0 -> " (nothing comparable: check both radios report the same preset and frequency)"
                        else -> " (no traffic heard; a quiet mesh is not a failure)"
                    }
            }
            // B9: MeshCore radios on USB: read the channel table (read-only) and say where #wardriving is or would go
            mcs.forEach { e ->
                check("B9.${mcs.indexOf(e) + 1}", "${names[engines.indexOf(e)]} (MeshCore): read the channel list") { c ->
                    edt { e.probes.checkChannel() }
                    runFor(8) { e.probes.state.value.channelNote?.let { !it.endsWith("…") } == true }
                    val st = edt { e.probes.state.value }
                    c.status = if (st.channelNote == null || st.channelNote!!.contains("did not list") || st.channelNote!!.endsWith("…")) "FAIL" else "PASS"
                    c.detail = (st.channelNote ?: "no answer") + " · firmware ${edt { e.radio.info.firmware } ?: "?"}"
                }
            }
        } finally {
            edt { engines.forEach { runCatching { it.disconnect() } } }
        }

        val fails = checks.count { it.status == "FAIL" }
        out.writeText(buildString {
            appendLine("# MeshSurvey bench report")
            appendLine()
            appendLine("${LocalDateTime.now()} · MeshSurvey $APP_VERSION · ${if (sim) "SIMULATED radio (proves the runner, not hardware)" else "ports ${ports.joinToString()}"}")
            appendLine("Options: ${listOfNotNull("--allow-tx".takeIf { allowTx }, "--allow-config".takeIf { allowConfig }).ifEmpty { listOf("listen-only") }.joinToString()}")
            appendLine()
            appendLine("| Check | Result | Detail |")
            appendLine("|---|---|---|")
            checks.forEach { appendLine("| ${it.id} ${it.title} | ${it.status} | ${it.detail.replace("|", "/")} |") }
            appendLine()
            appendLine(if (fails == 0) "No failures." else "$fails failure(s).")
            restoreUnconfirmed?.let { appendLine(); appendLine("**Settings restore not confirmed:** $it.") }
            appendLine()
            appendLine("## Radio states")
            appendLine()
            stateLog.forEach { appendLine("- $it") }
        })
        restoreUnconfirmed?.let { println("SETTINGS RESTORE NOT CONFIRMED: $it") }
        println("Report: ${out.absolutePath}")
        return if (fails == 0) 0 else 1
    }
}
