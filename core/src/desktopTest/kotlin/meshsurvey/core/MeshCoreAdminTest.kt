package meshsurvey.core

import meshsurvey.core.admin.McLogin
import meshsurvey.core.admin.MeshCoreAdmin
import meshsurvey.core.chat.ChatStatus
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.radio.MeshCoreAdminProto
import meshsurvey.core.radio.NoiseFloor
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.toolkit.BuildVariant
import meshsurvey.core.util.ManualClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** MeshCore remote admin, synced messages and the noise floor, on a simulated companion radio (Field Edition). */
class MeshCoreAdminTest {
    @AfterTest fun reset() = BuildVariant.resetForTests()

    private class Rig {
        val clock = ManualClock()
        val eng: SurveyEngine
        val link = MeshCoreTest.ProbeLink()
        val repeater = MeshCoreTest.key(0xd4)
        init {
            BuildVariant.enableToolkitPrealpha()
            eng = SurveyEngine(SqlStore(testDriver()), clock)
            eng.connect(link)
            val l = link.l!!
            with(MeshCoreTest) {
                l.onMeshCoreFrame(deviceInfo()); l.onMeshCoreFrame(selfInfo(key(0xa1)))
                l.onMeshCoreFrame(byteArrayOf(2, 2, 0, 0, 0))
                l.onMeshCoreFrame(contact(repeater, 2, "Ridge RPT", 45.4, -75.6))
                l.onMeshCoreFrame(contact(key(0x5c), 1, "Friend phone", null, null))
                l.onMeshCoreFrame(byteArrayOf(4, 0, 0, 0, 0))
            }
        }
        fun rx(f: ByteArray) = link.l!!.onMeshCoreFrame(f)
        val prefix get() = repeater.copyOf(6)
        val keyHex get() = repeater.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun le32(v: Long) = MeshCoreTest.le32(v)

    @Test fun commandsAreSortedIntoReadingChangingAndNotOffered() {
        assertEquals("read", MeshCoreAdmin.kind("get radio"))
        assertEquals("read", MeshCoreAdmin.kind(" neighbors "))
        assertEquals("change", MeshCoreAdmin.kind("set tx 20"))
        assertEquals("change", MeshCoreAdmin.kind("reboot"))
        assertNull(MeshCoreAdmin.kind("password hunter2"))
        assertNull(MeshCoreAdmin.kind("set radio 910.5,62.5,7,5"))
        assertNull(MeshCoreAdmin.kind("erase"))
        assertNull(MeshCoreAdmin.kind("rm -rf"))
    }

    @Test fun listsRepeatersLogsInReadsStatusTelemetryAndRunsCommands() {
        val r = Rig(); val a = r.eng.mcAdmin
        assertEquals(listOf("Ridge RPT"), a.state.nodes.map { it.name }, "chat-only contacts are not offered")
        a.select(r.keyHex)
        r.eng.shared.setExperimentalTx(false)
        assertNotNull(a.login("pw"), "experimental transmit is off")
        r.eng.shared.setExperimentalTx(true)
        assertNull(a.login("pw"))
        val login = r.link.mc.last()
        assertEquals(MeshCoreAdminProto.CMD_SEND_LOGIN, login[0].toInt())
        assertTrue(login.copyOfRange(1, 33).contentEquals(r.repeater)); assertEquals("pw", login.copyOfRange(33, login.size).decodeToString())
        assertNotNull(a.requestStatus(), "one request at a time")
        r.rx(byteArrayOf(0x85.toByte(), 1) + r.prefix + le32(0))
        assertEquals(McLogin.ADMIN, a.state.login)

        assertNull(a.requestStatus())
        val stats = le16(4012) + le16(0) + le16(-117 and 0xffff) + le16(-96 and 0xffff) + le32(5000) + le32(1200) + le32(340) + le32(86_400) +
            le32(800) + le32(400) + le32(3000) + le32(2000) + le16(2) + le16(26) + le16(5) + le16(40) + le32(900)
        r.rx(byteArrayOf(0x87.toByte(), 0) + r.prefix + stats)
        val s = a.state.status!!
        assertEquals(4012, s.batteryMv); assertEquals(-117, s.noiseFloorDbm); assertEquals(86_400, s.uptimeS); assertEquals(6.5, s.lastSnrDb)
        assertEquals(900, s.rxAirtimeS)

        assertNull(a.requestTelemetry())
        r.rx(byteArrayOf(0x8B.toByte(), 0) + r.prefix + byteArrayOf(1, 116, 0x01, 0x9C.toByte(), 2, 103, 0x00, 0xE1.toByte(), 3, 99, 1))
        assertEquals(listOf("Voltage" to 4.12, "Temperature" to 22.5), a.state.telemetry!!.map { it.label to it.value })

        assertNull(a.cli("get radio"))
        val cli = r.link.mc.last()
        assertEquals(MeshCoreAdminProto.CMD_SEND_TXT_MSG, cli[0].toInt()); assertEquals(MeshCoreAdminProto.TXT_CLI, cli[1].toInt())
        assertTrue(cli.copyOfRange(7, 13).contentEquals(r.prefix)); assertEquals("get radio", cli.copyOfRange(13, cli.size).decodeToString())
        // the reply waits in the radio: nothing is read off it until the user turns on reading its inbox (review M2)
        val idle = r.link.mc.size
        r.rx(byteArrayOf(0x83.toByte()))
        assertEquals(idle, r.link.mc.size, "connecting never reads the inbox by itself")
        r.eng.radio.mcSetSyncMessages(true)
        assertEquals(MeshCoreAdminProto.CMD_SYNC_NEXT_MESSAGE, r.link.mc.last()[0].toInt(), "turning it on reads what is waiting")
        // it says so, the app syncs, the radio hands over the CLI answer
        val before = r.link.mc.size
        r.rx(byteArrayOf(0x83.toByte()))
        assertEquals(MeshCoreAdminProto.CMD_SYNC_NEXT_MESSAGE, r.link.mc.last()[0].toInt())
        r.rx(byteArrayOf(16, 24, 0, 0) + r.prefix + byteArrayOf(1, 1) + le32(1_764_000_100) + "> 910.525,62.5,7,5".encodeToByteArray())
        assertEquals(listOf(true to "get radio", false to "> 910.525,62.5,7,5"), a.state.console.map { it.mine to it.text })
        assertEquals(before + 2, r.link.mc.size, "synced again after the message")
        r.rx(byteArrayOf(10))

        assertNotNull(a.cli("set tx 20"), "a change needs the confirmation")
        assertNotNull(a.cli("set tx 20", confirmedKeyHex = "00".repeat(32)))
        assertNull(a.cli("set tx 20", confirmedKeyHex = r.keyHex))
        assertNotNull(a.cli("password x", confirmedKeyHex = r.keyHex))
    }

    @Test fun readingTheInboxIsOffByDefaultAndGoesOffOnDisconnect() {
        val r = Rig()
        assertTrue(!r.eng.radio.mcSyncMessages, "off when the radio connects")
        r.eng.radio.mcSetSyncMessages(true)
        assertTrue(r.eng.radio.mcSyncFlow.value)
        r.eng.disconnect()
        assertTrue(!r.eng.radio.mcSyncMessages && !r.eng.radio.mcSyncFlow.value, "off again once the radio disconnects")
    }

    @Test fun refusedLoginAndSilenceAreReported() {
        val r = Rig(); val a = r.eng.mcAdmin
        r.eng.shared.setExperimentalTx(true)
        a.select(r.keyHex)
        a.login("bad")
        r.rx(byteArrayOf(0x86.toByte(), 0) + r.prefix)
        assertEquals(McLogin.FAILED, a.state.login)
        a.requestStatus()
        r.clock.advance(MeshCoreAdmin.TIMEOUT_MS + 1)
        r.eng.tick()
        assertNull(a.state.waiting); assertTrue(a.state.message!!.startsWith("No answer"))
        val n = r.link.mc.size
        r.eng.shared.setRxOnly(true)
        assertNotNull(a.requestStatus())
        assertEquals(n, r.link.mc.size)
    }

    @Test fun syncedChannelAndDirectMessagesReachTheChatOnce() {
        val r = Rig(); val chat = r.eng.chat
        r.rx(byteArrayOf(17, 12, 0, 0, 1, 2, 0) + le32(1_764_000_200) + "Ridge: anyone on?".encodeToByteArray())
        r.rx(byteArrayOf(17, 12, 0, 0, 1, 2, 0) + le32(1_764_000_200) + "Ridge: anyone on?".encodeToByteArray())
        r.rx(byteArrayOf(16, 8, 0, 0) + MeshCoreTest.key(0x5c).copyOf(6) + byteArrayOf(0, 0) + le32(1_764_000_300) + "hello you".encodeToByteArray())
        val m = chat.state.value.messages
        assertEquals(listOf("anyone on?", "hello you"), m.map { it.text })
        assertEquals("Ridge", m[0].fromName); assertEquals(3.0, m[0].snr)
        assertEquals("Friend phone", m[1].fromName); assertNotNull(m[1].peer)
        assertTrue(m.none { it.status == ChatStatus.FAILED })
    }

    @Test fun noiseFloorIsReadWhileConnectedAndBuildsABaseline() {
        val r = Rig(); val n = r.eng.noise
        n.intervalMs = 1000
        r.eng.tick()
        assertTrue(r.link.mc.any { it[0].toInt() == NoiseFloor.CMD_GET_STATS })
        assertEquals(0, r.eng.radio.appTransmissions, "a local question, nothing over the air")
        for (i in 0 until 30) {
            r.rx(byteArrayOf(24, 1) + le16((-118 + i % 3) and 0xffff) + byteArrayOf(-90, 20) + le32(10) + le32(20))
            r.clock.advance(1000); r.eng.tick()
        }
        assertEquals(true, n.state.supported)
        assertEquals(30, n.state.samples.count { it.valid })
        val b = n.state.baseline as NoiseFloor.BaselineState.Ready
        assertEquals(-118.0, b.b.dbm)
    }

    @Test fun firmwareWithoutRadioStatsStopsBeingAsked() {
        val r = Rig(); val n = r.eng.noise
        r.eng.tick()
        r.rx(byteArrayOf(1, 2))
        assertEquals(false, n.state.supported)
        val k = r.link.mc.count { it[0].toInt() == NoiseFloor.CMD_GET_STATS }
        r.clock.advance(60_000); r.eng.tick()
        assertEquals(k, r.link.mc.count { it[0].toInt() == NoiseFloor.CMD_GET_STATS })
    }
}
