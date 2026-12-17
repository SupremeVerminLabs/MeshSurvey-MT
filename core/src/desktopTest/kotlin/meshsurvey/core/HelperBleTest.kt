package meshsurvey.core

import meshsurvey.core.radio.BleHelperScan
import meshsurvey.core.radio.BleScanResult
import meshsurvey.core.radio.HelperBleLink
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioListener
import meshsurvey.core.radio.RadioState
import meshsurvey.core.util.ManualClock
import meshsurvey.core.util.hexToBytes
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Windows Bluetooth helper's line protocol, exercised against tools/fake-ble-helper.py.
 * This tests the app side of the protocol only. It does not test Windows Bluetooth or a radio.
 */
class HelperBleTest {
    private val script = listOf("tools/fake-ble-helper.py", "../tools/fake-ble-helper.py").map(::File).firstOrNull { it.exists() }
    private val python = listOf("python3", "python").firstOrNull { p ->
        // exit code 0 only: the Microsoft Store "python" stub on Windows starts fine but exits 9009 (hardware run 2026-12-09)
        runCatching { ProcessBuilder(p, "--version").start().let { it.waitFor(5, TimeUnit.SECONDS) && it.exitValue() == 0 } }.getOrDefault(false)
    }
    private fun cmd(mode: String) = listOf(python!!, script!!.absolutePath, mode)
    private fun available() = (script != null && python != null).also { if (!it) println("HelperBleTest skipped: python3 or fake helper missing") }

    @Test fun scanListsRadiosAndPairedFlag() {
        if (!available()) return
        val res = BleHelperScan.scan(cmd("normal"), seconds = 1)
        assertTrue(res is BleScanResult.Found, res.toString())
        val r = res as BleScanResult.Found
        assertEquals(2, r.devices.size)
        assertEquals("Meshtastic_ee01", r.devices[0].name); assertEquals(-61, r.devices[0].rssi); assertEquals(false, r.devices[0].paired)
        assertEquals("RAK4631 base", r.devices[1].name); assertEquals(null, r.devices[1].rssi); assertEquals(true, r.devices[1].paired)
    }

    @Test fun adapterOffIsReportedNotHidden() {
        if (!available()) return
        val r = BleHelperScan.scan(cmd("adapter-off"), seconds = 1)
        assertTrue(r is BleScanResult.Unavailable && r.reason.contains("turned off"), r.toString())
    }

    /** Runs a RadioClient on one thread, as the app does, with the link posting into it. */
    private class Harness {
        val ex = Executors.newSingleThreadExecutor()
        val rc = ex.submit(Callable { RadioClient(ManualClock()) }).get()
        val states = java.util.Collections.synchronizedList(ArrayList<Pair<RadioState, String>>())
        init { ex.submit { rc.addListener(object : RadioListener { override fun onRadioState(state: RadioState, detail: String) { states += state to detail } }) }.get() }
        val post: (Runnable) -> Unit = { runCatching { ex.execute(it) } }  // late helper output after shutdown is ignored
        fun waitFor(timeoutMs: Long = 10_000, cond: () -> Boolean): Boolean {
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) { if (ex.submit(Callable { cond() }).get()) return true; Thread.sleep(50) }
            return false
        }
        fun close() { ex.submit { rc.disconnect() }.get(); ex.shutdown() }
    }

    @Test fun pairsConnectsAndCompletesHandshake() {
        if (!available()) return
        val h = Harness()
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("normal"), "AA:BB:CC:DD:EE:02", "RAK4631 base", "123456", h.post)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.READY }, "states: ${h.states}")
        assertEquals(0x1234ABCDL, h.ex.submit(Callable { h.rc.info.myNodeNum }).get())
        assertTrue(h.states.any { it.second.contains("pairing") })
        h.close()
    }

    @Test fun oldWindowsPairingIsRemovedAndTheRadioPairedAgainOnce() {
        if (!available()) return
        val h = Harness()
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("stalebond"), "AA:BB:CC:DD:EE:02", "RAK4631 base", "123456", h.post)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.READY }, "states: ${h.states}")
        assertTrue(h.states.any { it.second.contains("old pairing") }, "states: ${h.states}")
        h.close()
    }

    @Test fun wrongPinFailsWithAUsefulMessage() {
        if (!available()) return
        val h = Harness()
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("bad-pin"), "AA:BB:CC:DD:EE:02", "x", "000000", h.post)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.FAILED }, "states: ${h.states}")
        assertTrue(h.states.last().second.contains("PIN"))
        h.close()
    }

    @Test fun noPinEnteredAsksForTheOneOnTheScreenDuringThePairing() {
        if (!available()) return
        val h = Harness()
        val asked = java.util.concurrent.atomic.AtomicInteger(0)
        val closed = java.util.concurrent.atomic.AtomicInteger(0)
        val ask: ((String?) -> Unit) -> (() -> Unit) = { answer -> asked.incrementAndGet(); answer("482913"); { closed.incrementAndGet(); Unit } }
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("random-pin"), "AA:BB:CC:DD:EE:01", "T-Beam", null, h.post, askPin = ask)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.READY }, "states: ${h.states}")
        assertEquals(1, asked.get())
        assertEquals(1, closed.get())                    // prompt closed once pairing succeeded
        assertTrue(h.states.any { it.second.contains("PIN shown on the radio") })
        h.close()
    }

    @Test fun cancelledPinPromptFailsWithAUsefulMessage() {
        if (!available()) return
        val h = Harness()
        val ask: ((String?) -> Unit) -> (() -> Unit) = { answer -> answer(null); { } }
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("random-pin"), "AA:BB:CC:DD:EE:01", "T-Beam", null, h.post, askPin = ask)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.FAILED }, "states: ${h.states}")
        assertTrue(h.states.last().second.contains("PIN"))
        h.close()
    }

    @Test fun pinTypedInAdvanceIsUsedWithoutAsking() {
        if (!available()) return
        val h = Harness()
        val ask: ((String?) -> Unit) -> (() -> Unit) = { _ -> throw AssertionError("must not ask") }
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("random-pin"), "AA:BB:CC:DD:EE:01", "T-Beam", "482913", h.post, askPin = ask)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.READY }, "states: ${h.states}")
        h.close()
    }

    @Test fun lostLinkIsReportedAsDisconnected() {
        if (!available()) return
        val h = Harness()
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("drop-after-config"), "AA:BB:CC:DD:EE:01", "x", null, h.post)) }.get()
        assertTrue(h.waitFor { h.states.any { it.first == RadioState.DISCONNECTED && it.second.contains("lost") } }, "states: ${h.states}")
        h.close()
    }

    @Test fun helperCrashIsAFailureNotASilentHang() {
        if (!available()) return
        val h = Harness()
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("crash"), "AA:BB:CC:DD:EE:01", "x", null, h.post)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.FAILED && h.states.last().second.contains("helper stopped") }, "states: ${h.states}")
        h.close()
    }

    /** Test packets the fake helper actually received ("log got-tx <hex>", slow-tx mode). */
    private fun privateTxSeen(debug: List<String>) = debug.filter { it.startsWith("Bluetooth: got-tx ") }
        .mapNotNull { it.removePrefix("Bluetooth: got-tx ").trim().hexToBytes() }
        .mapNotNull { meshsurvey.core.proto.Wire.parse(it).let { f -> f.firstOrNull { x -> x.num == 1 }?.bytes } }
        .count { meshsurvey.core.proto.MeshProto.decodePacket(it).portnum == meshsurvey.core.proto.Port.PRIVATE }

    private class Watch(h: Harness) {
        val debug = java.util.Collections.synchronizedList(ArrayList<String>())
        val cancelled = java.util.concurrent.atomic.AtomicInteger(0)
        init { h.ex.submit { h.rc.addListener(object : RadioListener {
            override fun onDebugText(text: String) { debug += text }
            override fun onTransmitCancelled(packetId: Long) { cancelled.incrementAndGet() }
        }) }.get() }
    }

    private fun connectReady(h: Harness, mode: String) {
        h.ex.submit { h.rc.connect(HelperBleLink(cmd(mode), "AA:BB:CC:DD:EE:02", "RAK4631 base", "123456", h.post)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.READY }, "states: ${h.states}")
    }

    private fun threePingsThenStop(h: Harness): List<Long?> = h.ex.submit(Callable {
        val r = (0 until 3).map { h.rc.sendData(0x0b0b0b0bL, meshsurvey.core.proto.Port.PRIVATE, byteArrayOf(1, 2, 3), wantAck = true) }
        h.rc.revokeTransmissions()                         // STOP right after: the first ping is still waiting inside the helper
        r
    }).get()

    /**
     * Codex reviews of 2b519bd and b3c1952: the helper handles one command at a time, so a "tx" already handed to it can wait
     * there (helper busy) and be written after STOP. Protocol 3 cancels it through the helper's own reader thread.
     */
    @Test fun revokedTestPacketsNeverReachTheRadioThroughTheHelper() {
        if (!available()) return
        val h = Harness(); val w = Watch(h)
        connectReady(h, "slow-tx")
        assertTrue(threePingsThenStop(h).all { it != null })
        assertTrue(h.waitFor { w.cancelled.get() == 3 }, "cancelled ${w.cancelled.get()}, debug ${w.debug}")
        Thread.sleep(1500)                                 // anything still queued in the helper would be written by now
        assertEquals(0, privateTxSeen(w.debug), "debug: ${w.debug}")
        assertEquals(0, h.ex.submit(Callable { h.rc.appTransmissions }).get())
        h.close()
    }

    @Test fun aProtocol2HelperStillDropsAllButTheOneItHolds() {
        if (!available()) return
        val h = Harness(); val w = Watch(h)
        connectReady(h, "slow-tx-v2")
        assertTrue(threePingsThenStop(h).all { it != null })
        assertTrue(h.waitFor { w.cancelled.get() == 2 }, "cancelled ${w.cancelled.get()}, debug ${w.debug}")
        Thread.sleep(1500)
        assertEquals(1, privateTxSeen(w.debug), "debug: ${w.debug}")   // the known protocol 2 limit: one can still go out
        h.close()
    }

    @Test fun aDmAnswerWhoseSessionEndedIsCancelledInsideTheHelper() {
        if (!available()) return
        val h = Harness(); val w = Watch(h)
        connectReady(h, "slow-tx")
        val wanted = java.util.concurrent.atomic.AtomicBoolean(true)
        val id = h.ex.submit(Callable {
            val r = h.rc.sendAckText(0x0b0b0b0bL, "st 42") { wanted.get() }
            wanted.set(false)                              // the reference session ended; nobody revoked the radio
            h.rc.tick()                                    // the link's once-a-second check notices
            r
        }).get()
        assertTrue(id != null)
        assertTrue(h.waitFor { w.cancelled.get() == 1 }, "cancelled ${w.cancelled.get()}, debug ${w.debug}")
        Thread.sleep(1000)
        val texts = w.debug.filter { it.startsWith("Bluetooth: got-tx ") }.mapNotNull { it.removePrefix("Bluetooth: got-tx ").trim().hexToBytes() }
            .mapNotNull { meshsurvey.core.proto.Wire.parse(it).firstOrNull { x -> x.num == 1 }?.bytes }
            .count { meshsurvey.core.proto.MeshProto.decodePacket(it).portnum == meshsurvey.core.proto.Port.TEXT }
        assertEquals(0, texts, "debug: ${w.debug}")
        h.close()
    }

    @Test fun anOlderHelperWithoutTxdoneStillWorks() {
        if (!available()) return
        val h = Harness()
        h.ex.submit { h.rc.connect(HelperBleLink(cmd("legacy"), "AA:BB:CC:DD:EE:02", "RAK4631 base", "123456", h.post)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.READY }, "states: ${h.states}")
        assertTrue(h.ex.submit(Callable { h.rc.requestOwnInfo() && h.rc.requestOwnInfo() }).get())
        assertTrue(h.waitFor { h.rc.ownInfoReplies == 2 }, "both requests reached the helper: not stuck waiting for a txdone")
        h.close()
    }

    @Test fun missingHelperFailsCleanly() {
        val h = Harness()
        h.ex.submit { h.rc.connect(HelperBleLink(listOf("/nonexistent/meshsurvey-ble.exe"), "AA:BB:CC:DD:EE:01", "x", null, h.post)) }.get()
        assertTrue(h.waitFor { h.rc.state == RadioState.FAILED }, "states: ${h.states}")
        h.close()
    }
}

class OsLocationTest {
    @Test fun parsesFreshWifiFixAndRejectsCoarseOrStale() {
        val now = 1_800_000_000_000L
        val ok = meshsurvey.core.radio.OsLocation.parse("pos 37.9779 -122.0311 35.0 12.0 ${now - 2000} 2", now, 500_000)
        assertTrue(ok is meshsurvey.core.radio.OsLocation.Result.Ok, ok.toString())
        val f = (ok as meshsurvey.core.radio.OsLocation.Result.Ok).fix
        assertEquals(37.9779, f.lat); assertEquals(35.0, f.accuracyM); assertEquals(null, f.altitudeM)   // altitude only from satellite
        assertEquals(now - 2000, f.wallMs); assertEquals(498_000L, f.monotonicMs)
        assertEquals(meshsurvey.core.model.FixSource.OS_LOCATION, f.source)
        assertTrue(meshsurvey.core.radio.OsLocation.parse("pos 1 2 3000 0 $now 3", now, 0) is meshsurvey.core.radio.OsLocation.Result.Rejected)
        assertTrue(meshsurvey.core.radio.OsLocation.parse("pos 1 2 5 0 ${now - 60_000} 1", now, 0) is meshsurvey.core.radio.OsLocation.Result.Rejected)
        assertEquals(null, meshsurvey.core.radio.OsLocation.parse("rx 0a0b", now, 0))
    }

    @Test fun scanLinesCarryTheProtocol() {
        val mc = meshsurvey.core.radio.BleHelperScan.parseDevice("devmc AA:BB:CC:DD:EE:03 -70 0 MeshCore-Base")!!
        kotlin.test.assertEquals(meshsurvey.core.radio.MeshProtocol.MESHCORE, mc.protocol)
        kotlin.test.assertEquals("MeshCore-Base", mc.name)
        val mt = meshsurvey.core.radio.BleHelperScan.parseDevice("dev AA:BB:CC:DD:EE:01 -61 0 Meshtastic_ee01")!!
        kotlin.test.assertEquals(meshsurvey.core.radio.MeshProtocol.MESHTASTIC, mt.protocol)
        kotlin.test.assertNull(meshsurvey.core.radio.BleHelperScan.parseDevice("dev AA:BB:CC:DD:EE:02 - 1 RAK4631 base")!!.protocol)
    }

    @Test fun aMeshCoreRadioWithNoNameIsStillListedAsMeshCore() {
        val blank = meshsurvey.core.radio.BleHelperScan.parseDevice("devmc AA:BB:CC:DD:EE:04 -66 0 ")!!
        kotlin.test.assertEquals(meshsurvey.core.radio.MeshProtocol.MESHCORE, blank.protocol)
        kotlin.test.assertEquals("MeshCore radio (no name)", blank.name)
        val pairedQuiet = meshsurvey.core.radio.BleHelperScan.parseDevice("dev AA:BB:CC:DD:EE:05 - 1 MeshCore-RAK")!!
        kotlin.test.assertEquals(meshsurvey.core.radio.MeshProtocol.MESHCORE, pairedQuiet.protocol)
    }
}
