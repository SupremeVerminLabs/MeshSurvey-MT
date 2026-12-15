package meshsurvey.core

import meshsurvey.core.abtest.AbTestController
import meshsurvey.core.abtest.AdaptiveKind
import meshsurvey.core.abtest.TestPayload
import meshsurvey.core.engine.Station
import meshsurvey.core.model.TxStatus
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.LinkState
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.radio.TxPermit
import meshsurvey.core.sim.FromRadioEncoder
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.ManualClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regressions for the transmit-safety audit findings RF-01 to RF-06 (offline fakes only; nothing here touches a radio). */
class TransmitSafetyTest {
    private val peer = 0x0b0b0b0bL
    private val me = 0x0a0a0a0aL

    /** Like a stream or Bluetooth link: radiating sends wait in a queue and are only written by [drain]. */
    class QueueLink : RadioLink {
        override val kind = LinkKind.SERIAL
        override val description = "queue"
        var l: RadioLink.Listener? = null
        val sent = ArrayList<ByteArray>()
        val held = ArrayList<Pair<ByteArray, TxPermit>>()
        override fun start(listener: RadioLink.Listener) { l = listener; listener.onLinkState(LinkState.CONNECTED) }
        override fun send(toRadio: ByteArray): Boolean { sent += toRadio; return true }
        override fun send(toRadio: ByteArray, permit: TxPermit): Boolean {
            if (!permit.allowed()) return false
            held += toRadio to permit; return true
        }
        /** The writer catches up: every held send asks its permit again, as StreamLinkBase and BleLink do. */
        fun drain() { held.forEach { (b, p) -> if (p.allowed()) sent += b else p.cancelled() }; held.clear() }
        override fun close() { l?.onLinkState(LinkState.DISCONNECTED, "closed") }
        fun rx(b: ByteArray) = l!!.onFromRadio(b)
        fun ready(node: Long) {
            val nonce = Wire.parse(sent.first()).f(3)!!.u32
            rx(FromRadioEncoder.myInfo(node)); rx(FromRadioEncoder.loraConfig(0, 1, 20, 3, true)); rx(FromRadioEncoder.configComplete(nonce))
        }
    }

    private fun packets(sent: List<ByteArray>) = sent.mapNotNull { Wire.parse(it).f(1)?.bytes }.map { MeshProto.decodePacket(it) }
    private fun testPackets(link: QueueLink) = packets(link.sent).count { it.portnum == Port.PRIVATE }
    private fun testPackets(h: Harness) = packets(h.link.sent).count { it.portnum == Port.PRIVATE }

    // ---------------- RF-01 ----------------

    @Test fun queuedTestsOnTwoRadiosAreDroppedWhenRxOnlyTurnsOn() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val a = st.primary; val b = st.addReceiver()
        val la = QueueLink(); val lb = QueueLink()
        a.connect(la); b.connect(lb); la.ready(0x111); lb.ready(0x222)
        a.ab.setPeer(peer, confirmed = true); b.ab.setPeer(peer, confirmed = true)
        assertNull(a.ab.sendSingle()); assertNull(b.ab.sendSingle())
        assertEquals(1, la.held.size); assertEquals(1, lb.held.size)
        st.setRxOnly(true)
        st.setRxOnly(false)                       // turning it off again must not revive the queued sends
        la.drain(); lb.drain()
        assertEquals(0, testPackets(la)); assertEquals(0, testPackets(lb))
        val rows = st.store.testTx()
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.status == TxStatus.NOT_TRANSMITTED && it.routingError == AbTestController.CANCELLED_BEFORE_RADIO }, rows.toString())
        assertEquals(0, a.radio.appTransmissions); assertEquals(0, b.radio.appTransmissions)
    }

    @Test fun stopDropsQueuedSendsButLeavesReceiveSideRequestsAndLaterTestsAlone() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val a = st.primary; val la = QueueLink(); a.connect(la); la.ready(me)
        a.ab.setPeer(peer, confirmed = true)
        assertNull(a.ab.sendSingle())
        st.stopAllTransmissions()
        val before = la.sent.size
        assertTrue(a.radio.requestOwnInfo())      // local, receive-side request: not radiating, not blocked
        assertTrue(la.sent.size > before)
        la.drain()
        assertEquals(0, testPackets(la))
        // a new, deliberate test after STOP gets a new permit and goes out
        clock.advance(300_000)
        assertNull(a.ab.sendSingle())
        la.drain()
        assertEquals(1, testPackets(la))
        assertEquals(TxStatus.NOT_TRANSMITTED, st.store.testTx().first().status)
    }

    /** Codex follow-up to RF-01: the Test tab's STOP NOW (and the Map's Hybrid stop) call [AbTestController.stop] directly. */
    @Test fun stopNowOnOneRadioDropsItsQueuedSessionPingButNotTheOtherRadios() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val a = st.primary; val b = st.addReceiver()
        val la = QueueLink(); val lb = QueueLink()
        a.connect(la); b.connect(lb); la.ready(0x111); lb.ready(0x222)
        a.ab.setPeer(peer, confirmed = true); b.ab.setPeer(peer, confirmed = true)
        assertNull(a.ab.startAuto(60, 1800))
        repeat(3) { clock.advance(1000); st.tick() }            // the session's first ping is queued, not yet written
        assertEquals(1, la.held.size)
        assertNull(b.ab.sendSingle()); assertEquals(1, lb.held.size)
        a.ab.stop()                                              // what STOP NOW calls
        la.drain(); lb.drain()
        assertEquals(0, testPackets(la))
        assertEquals(1, testPackets(lb))                         // another radio's deliberate test is not this STOP's business
        val aRow = st.store.testTx().single { it.fromNode == 0x111L }
        assertEquals(TxStatus.NOT_TRANSMITTED, aRow.status); assertEquals(AbTestController.CANCELLED_BEFORE_RADIO, aRow.routingError)
    }

    /** The Dual page's Stop for one pair: drops both of that pair's queued test sends, not the other pair's (fake links only). */
    @Test fun dualStopForOnePairStopsThatPairsTestsButNotTheOtherPairs() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val a = st.primary; val b = st.addReceiver(); val c = st.addReceiver(); val d = st.addReceiver()
        val links = List(4) { QueueLink() }
        listOf(a, b, c, d).forEachIndexed { i, e -> e.connect(links[i]); links[i].ready(0x111L * (i + 1)) }
        listOf(a, b, c, d).forEach { it.ab.setPeer(peer, confirmed = true) }
        assertNull(a.ab.startAuto(60, 1800))
        repeat(3) { clock.advance(1000); st.tick() }            // a's session ping is queued, not yet written
        assertNull(b.ab.sendSingle()); assertNull(c.ab.sendSingle())
        assertEquals(1, links[0].held.size); assertEquals(1, links[1].held.size); assertEquals(1, links[2].held.size)
        st.stopPair(a, b)
        links.forEach { it.drain() }
        assertEquals(0, testPackets(links[0])); assertEquals(0, testPackets(links[1]))
        assertEquals(1, testPackets(links[2]))                   // the other pair's deliberate test still goes out
        assertFalse(a.abState.value.autoRunning)
        assertTrue(a.radio.isReady && b.radio.isReady)           // radios stay connected and keep logging
    }

    // ---------------- RF-02 ----------------

    @Test fun timedSessionPausesWhileTheChannelIsBusyAndResumesAfter() {
        val h = Harness(); h.engine.ab.setPeer(peer, confirmed = true)
        fun telemetry(ch: Float) = h.rx(FromRadioEncoder.packet(me, BROADCAST, h.clock.wallMs() % 100000 + 5, Port.TELEMETRY,
            FromRadioEncoder.deviceTelemetry(h.liveTime(), 90, 4.0f, ch, 1.0f)))
        telemetry(30f)                            // 30 %: allowed to start (refusal is above 40 %), but over the 25 % pause
        assertNull(h.engine.ab.startAuto(60, 1800))
        assertEquals(0, h.store.testTx().size)    // the first test is held too
        assertTrue(h.engine.abState.value.message!!.contains("Paused"), h.engine.abState.value.message)
        repeat(300) { h.clock.advance(1000); h.engine.tick() }
        assertEquals(0, h.store.testTx().size)
        telemetry(10f)
        h.clock.advance(1000); h.engine.tick()
        assertEquals(1, h.store.testTx().size)
        val interval = h.engine.ab.state.effectiveIntervalS!!
        telemetry(28f)
        repeat(interval * 3) { h.clock.advance(1000); h.engine.tick() }
        assertEquals(1, h.store.testTx().size)
        assertTrue(h.engine.ab.state.autoRunning)
    }

    // ---------------- RF-03 ----------------

    private fun mobile(h: Harness) = h.engine.ab.startAdaptive(AdaptiveKind.MOBILE, 15, 60, 3600)
    private fun step(h: Harness, s: Int) = repeat(s) { h.clock.advance(1000); h.fix(); h.engine.tick() }

    @Test fun restartingAnAdaptiveSessionKeepsTheMinimumSpacing() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        h.engine.ab.setPeer(peer, confirmed = true); h.fix()
        assertNull(mobile(h)); step(h, 3)
        assertEquals(1, h.store.testTx().size)
        h.engine.ab.stop(); assertNull(mobile(h)); step(h, 40)
        val gaps = h.store.testTx().zipWithNext { x, y -> y.sentMs - x.sentMs }
        assertTrue(gaps.isNotEmpty() && gaps.all { it >= 15_000 }, gaps.toString())
    }

    @Test fun adaptiveLimitsSurviveAnAppRestart() {
        val db = SqlStore(testDriver()); val clock = ManualClock()
        val h1 = Harness(db, clock, me).also { it.engine.shared.setExperimentalTx(true) }
        h1.engine.ab.setPeer(peer, confirmed = true); h1.fix()
        assertNull(mobile(h1)); step(h1, 3)
        assertEquals(1, db.testTx().size)
        val h2 = Harness(db, clock, me).also { it.engine.shared.setExperimentalTx(true) }   // same database, new process
        h2.engine.ab.setPeer(peer, confirmed = true); h2.fix()
        assertNull(mobile(h2)); step(h2, 10)
        assertEquals(1, db.testTx().size)          // still inside the 15 s floor from the send before the restart
        step(h2, 60)                               // … and then it carries on normally
        val tx = db.testTx()
        assertTrue(tx.size >= 2 && tx.zipWithNext { x, y -> y.sentMs - x.sentMs }.all { it >= 15_000 }, tx.map { it.sentMs }.toString())
    }

    // ---------------- a send whose row cannot be saved ----------------

    /** A database that refuses to save sent tests once [full] is set, as SQLite does when the disk is full. */
    private class FullDiskDriver(private val inner: meshsurvey.core.store.SqlDriver) : meshsurvey.core.store.SqlDriver by inner {
        var full = false
        override fun insert(sql: String, args: List<Any?>): Long {
            if (full && sql.contains("INTO test_tx")) throw IllegalStateException("database or disk is full")
            return inner.insert(sql, args)
        }
    }

    /** Station.guarded catches a tick that throws; the next tick comes a second later. */
    private fun guardedSteps(h: Harness, s: Int, fix: Boolean = false) =
        repeat(s) { h.clock.advance(1000); if (fix) h.fix(); runCatching { h.engine.tick() } }

    @Test fun aTimedSessionKeepsItsIntervalWhenSavingASendFails() {
        val driver = FullDiskDriver(testDriver())
        val h = Harness(SqlStore(driver), myNode = me); h.engine.ab.setPeer(peer, confirmed = true)
        assertNull(h.engine.ab.startAuto(60, 1800))
        val interval = h.engine.ab.state.effectiveIntervalS!!
        guardedSteps(h, 2)
        val before = testPackets(h)
        driver.full = true
        guardedSteps(h, interval + 5)               // the next test is due once in this time; its row cannot be saved
        assertTrue(testPackets(h) - before <= 1, "sent ${testPackets(h) - before} tests in ${interval + 5} s")
    }

    @Test fun adaptivePingsKeepTheirSpacingWhenSavingASendFails() {
        val driver = FullDiskDriver(testDriver())
        val h = Harness(SqlStore(driver), myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        h.engine.ab.setPeer(peer, confirmed = true); h.fix()
        assertNull(mobile(h)); guardedSteps(h, 3, fix = true)
        val before = testPackets(h)
        driver.full = true
        guardedSteps(h, 30, fix = true)             // the 15 s floor allows at most 2 pings in 30 s
        assertTrue(testPackets(h) - before <= 2, "sent ${testPackets(h) - before} pings in 30 s")
    }

    // ---------------- RF-04 ----------------

    private fun dm(h: Harness, from: Long, id: Long, t: String) =
        h.rx(FromRadioEncoder.packet(from, h.engine.radio.info.myNodeNum!!, id, Port.TEXT, t.encodeToByteArray(), snr = 3f, rssi = -100, rxTime = h.liveTime(), pki = true))
    private fun answers(h: Harness) = packets(h.link.sent).count { it.portnum == Port.TEXT }

    @Test fun stoppingAReferenceSessionTurnsDmAnswersOffAndAutoStartedSessionsNeverAnswer() {
        val b = Harness(myNode = peer).also { it.engine.shared.setExperimentalTx(true) }
        assertNull(b.engine.reference.start(600))
        b.engine.reference.setAckDms(true)
        b.engine.reference.stop()
        assertFalse(b.engine.reference.state.ackDms)
        b.engine.reference.setAckDms(true)        // armed with no session running …
        val test = TestPayload("0011223344556677", 1, b.liveTime()).encode()
        b.rx(FromRadioEncoder.packet(0x123, peer, 50, Port.PRIVATE, test, snr = 3f, rssi = -100, rxTime = b.liveTime()))
        val s = b.engine.reference.state
        assertTrue(s.session != null && s.received == 1)   // … an incoming test starts a logging session
        assertFalse(s.ackDms)                              // … that does not answer
        dm(b, 0x123, 51, "ping test 42")
        assertEquals(0, answers(b))
    }

    @Test fun aDifferentRadioOnTheSameSlotEndsTheReferenceSession() {
        val b = Harness(myNode = peer).also { it.engine.shared.setExperimentalTx(true) }
        assertNull(b.engine.reference.start(600)); b.engine.reference.setAckDms(true)
        b.rx(FromRadioEncoder.myInfo(0x999))
        b.clock.advance(1000); b.engine.tick()
        assertNull(b.engine.reference.state.session)
        assertFalse(b.engine.reference.state.ackDms)
    }

    /** Codex review of b3c1952: a DM answer still waiting in the link must not go out after its reference session ends. */
    private fun dmAnswerQueued(): Triple<Station, QueueLink, meshsurvey.core.engine.SurveyEngine> {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock); st.shared.setExperimentalTx(true)
        val b = st.primary; val lb = QueueLink(); b.connect(lb); lb.ready(peer)
        assertNull(b.reference.start(600)); b.reference.setAckDms(true)
        lb.rx(FromRadioEncoder.packet(0x123, peer, 51, Port.TEXT, "ping test 42".encodeToByteArray(), snr = 3f, rssi = -100,
            rxTime = clock.wallMs() / 1000, pki = true))
        assertEquals(1, lb.held.size, "the answer waits in the link")
        return Triple(st, lb, b)
    }
    private fun textPackets(link: QueueLink) = packets(link.sent).count { it.portnum == Port.TEXT }

    @Test fun aQueuedDmAnswerIsWrittenWhileTheSessionRuns() {
        val (_, lb, _) = dmAnswerQueued()
        lb.drain()
        assertEquals(1, textPackets(lb))
    }

    @Test fun endingTheReferenceSessionDropsItsQueuedDmAnswer() {
        val (_, lb, b) = dmAnswerQueued()
        b.reference.stop()
        lb.drain()
        assertEquals(0, textPackets(lb))
        assertEquals(0, b.radio.appTransmissions)
    }

    @Test fun turningDmAnswersOffDropsAQueuedAnswer() {
        val (_, lb, b) = dmAnswerQueued()
        b.reference.setAckDms(false)
        lb.drain()
        assertEquals(0, textPackets(lb))
    }

    /** Holds radiating sends like a stream or Bluetooth queue, in front of the simulated radio (which answers synchronously). */
    class HoldingLink(private val inner: meshsurvey.core.sim.SimulatedLink) : RadioLink by inner {
        val held = ArrayList<Pair<ByteArray, TxPermit>>()
        var written = 0
        override fun send(toRadio: ByteArray, permit: TxPermit): Boolean { if (!permit.allowed()) return false; held += toRadio to permit; return true }
        fun drain() { held.forEach { (b, p) -> if (p.allowed()) { inner.send(b); written++ } else p.cancelled() }; held.clear() }
    }

    /** Codex review of b3c1952: a receiver removed while its preset restore finishes is still connected; STOP must reach it. */
    @Test fun stationStopReachesAReceiverWhoseDisconnectIsDeferred() {
        val clock = ManualClock(); val world = meshsurvey.core.sim.SimWorld(seed = 5)
        val st = Station(SqlStore(testDriver()), clock)
        val e = st.addReceiver()
        val link = HoldingLink(meshsurvey.core.sim.SimulatedLink(world, clock, { world.centerLat to world.centerLon }))
        e.connect(link)
        repeat(3) { clock.advance(1000); st.tick() }
        assertNull(e.presets.apply(e.presets.plan(8), autoRestore = true))
        repeat(5) { clock.advance(1000); st.tick() }
        assertTrue(e.radio.sendData(world.peerNodeNum, Port.PRIVATE, byteArrayOf(1, 2, 3), wantAck = true) != null)
        assertEquals(1, link.held.size)
        st.removeReceiver(e)
        assertTrue(e.isClosing, "the disconnect waits for the preset restore")
        st.stopAllTransmissions()
        link.drain()
        assertEquals(0, link.written, "the queued test packet was written after STOP")
        assertEquals(0, e.radio.appTransmissions)
    }

    // ---------------- RF-05 ----------------

    @Test fun rxOnlyDisarmsBeaconRestartAndDmAnswersSoTurningItOffRevivesNothing() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        st.shared.setExperimentalTx(true)
        val a = st.primary; val b = st.addReceiver()
        val la = QueueLink(); val lb = QueueLink()
        a.connect(la); b.connect(lb); la.ready(me); lb.ready(peer)
        a.ab.setPeer(peer, confirmed = true)
        assertNull(a.ab.startAdaptive(AdaptiveKind.BEACON, 60, 60, 60))
        repeat(62) { clock.advance(1000); st.tick(); la.drain() }
        val pin = a.ab.state.restartPin
        assertTrue(pin != null && !a.ab.state.autoRunning)          // expired by time: restartable by DM
        assertNull(b.reference.start(600)); b.reference.setAckDms(true)
        st.setRxOnly(true); st.setRxOnly(false)
        assertNull(a.ab.state.restartPin); assertFalse(b.reference.state.ackDms)
        val sentBefore = testPackets(la)
        la.rx(FromRadioEncoder.packet(peer, me, 77, Port.TEXT, "restart $pin".encodeToByteArray(), snr = 3f, rssi = -100, rxTime = clock.wallMs() / 1000, pki = true))
        repeat(5) { clock.advance(1000); st.tick(); la.drain() }
        assertFalse(a.ab.state.autoRunning); assertEquals(sentBefore, testPackets(la))
        lb.rx(FromRadioEncoder.packet(0x123, peer, 78, Port.TEXT, "ping test 9".encodeToByteArray(), snr = 3f, rssi = -100, rxTime = clock.wallMs() / 1000, pki = true))
        lb.drain()
        assertEquals(0, packets(lb.sent).count { it.portnum == Port.TEXT })
    }
}
