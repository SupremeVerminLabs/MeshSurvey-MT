package meshsurvey.core

import meshsurvey.core.community.Contribution
import meshsurvey.core.community.ContributionStatus
import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.TestMode
import meshsurvey.core.model.TestRole
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionDeleteTest {
    private fun session(id: String, status: SessionStatus) = SurveySession(id, 1_000, if (status == SessionStatus.ACTIVE) null else 2_000, status,
        1, "SERIAL", "2.7", "LONG_FAST", "US", Source.LOCAL_RF)

    @Test fun deletesOneSessionWithItsDataAndRefusesTheActiveOne() {
        val st = SqlStore(testDriver())
        st.insertSession(session("old", SessionStatus.ENDED)); st.insertSession(session("live", SessionStatus.ACTIVE))
        st.insertObservation(PredictionTest.obs(45.0, -75.0, -90).copy(sessionId = "old"))
        st.insertObservation(PredictionTest.obs(45.0, -75.0, -91).copy(sessionId = "live", rxMs = 5_000))
        st.insertTrack(TrackPoint(sessionId = "old", ms = 1_500, lat = 45.0, lon = -75.0, accuracyM = 5.0, radioReady = true, source = Source.LOCAL_RF))
        assertEquals(mapOf("old" to 1, "live" to 1), st.observationCountsBySession())
        assertFalse(st.deleteSession("live"))                                 // logging now: refused, nothing removed
        assertTrue(st.deleteSession("old"))
        assertEquals(listOf("live"), st.sessions().map { it.id })
        assertEquals(1, st.observations(ObsFilter()).size)
        assertTrue(st.track().isEmpty())
        assertFalse(st.deleteSession("old"))
    }

    private fun tts(id: String, t: Long) = TestSession(id, TestRole.A_SURVEY, TestMode.AUTO, 0xB, 0xA, t, t + 10, 60, 600, null, Source.LOCAL_RF)
    private fun ttx(sid: String, t: Long) = TestTx(testSessionId = sid, seq = 0, sentMs = t, packetId = 1, toNode = 0xB, fromNode = 0xA,
        lat = 45.0, lon = -75.0, accuracyM = 5.0, fixAgeMs = 0, wantAck = true, status = TxStatus.DELIVERED, statusMs = t, routingError = null, source = Source.LOCAL_RF)
    private fun trx(sid: String, t: Long) = TestRx(testSessionId = sid, seq = 0, fromNode = 0xB, toNode = 0xA, packetId = 2, rxMs = t, senderTimeS = null,
        rssi = -80, snr = 5.0, hopStart = null, hopLimit = null, relayByte = null, lat = 45.0, lon = -75.0, accuracyM = 5.0, source = Source.LOCAL_RF)
    private fun contrib(sid: String, token: String?) = Contribution(sid, "server", ContributionStatus.UPLOADED, "k".repeat(32), "[\"part\"]",
        setOf(0), 10, 10, "{}", token, 1, null, null, 1)

    @Test fun deletingASessionAlsoRemovesItsTestPingsAndKeepsOnlyWhatAWithdrawalNeeds() {
        val st = SqlStore(testDriver())
        st.insertSession(session("old", SessionStatus.ENDED).copy(receiverNode = 0xA))   // 1000..2000, radio 0xA
        st.insertTestSession(tts("in", 1_200)); st.insertTestTx(ttx("in", 1_300)); st.insertTestRx(trx("in", 1_400))
        st.insertTestSession(tts("out", 9_000)); st.insertTestTx(ttx("out", 9_100)); st.insertTestRx(trx("out", 9_200))
        st.saveContribution(contrib("old", "secret"))
        assertTrue(st.deleteSession("old"))
        assertEquals(listOf("out"), st.testTx(null).map { it.testSessionId })   // positions sent during the session are gone
        assertEquals(listOf("out"), st.testRx(null).map { it.testSessionId })
        val kept = assertNotNull(st.contribution("old", "server"))
        assertEquals("secret", kept.deleteToken); assertEquals(ContributionStatus.UPLOADED, kept.status)
        assertNull(kept.partsJson)                                            // the squares that were sent are not kept
        assertEquals(listOf("old"), st.orphanContributions("server").map { it.sessionId })
    }

    @Test fun reImportingANewerBundleClosesSessionsImportedWhileRunning() {
        val st = SqlStore(testDriver())
        st.insertSession(session("b", SessionStatus.ACTIVE).copy(originDevice = "devB"))           // first import, mid-test
        st.insertTestSession(tts("tb", 1_200).copy(endedMs = null, originDevice = "devB"))
        st.insertSession(session("b", SessionStatus.ENDED).copy(originDevice = "devB"))            // second import, after
        st.insertTestSession(tts("tb", 1_200).copy(endedMs = 1_800, endReason = "stopped", originDevice = "devB"))
        assertEquals(SessionStatus.ENDED, st.sessions().single().status)
        assertEquals(2_000L, st.sessions().single().endedMs)
        assertEquals(1_800L, st.testSessions().single().endedMs)
        assertEquals("stopped", st.testSessions().single().endReason)
        st.insertTestSession(tts("tb", 1_200).copy(endedMs = 9_999, originDevice = "devB"))     // an end already known stays
        assertEquals(1_800L, st.testSessions().single().endedMs)
    }

    @Test fun deletingOneRadiosSessionKeepsTheOtherRadiosTestsFromTheSameHours() {
        val st = SqlStore(testDriver())
        st.insertSession(session("a", SessionStatus.ENDED).copy(receiverNode = 0xA))   // both radios logged 1000..2000
        st.insertSession(session("c", SessionStatus.ENDED).copy(receiverNode = 0xC))
        st.insertTestSession(tts("fromA", 1_200)); st.insertTestTx(ttx("fromA", 1_300)); st.insertTestRx(trx("fromA", 1_400))
        st.insertTestSession(tts("fromC", 1_200).copy(localNode = 0xC))
        st.insertTestTx(ttx("fromC", 1_300).copy(fromNode = 0xC)); st.insertTestRx(trx("fromC", 1_400).copy(toNode = 0xC))
        assertTrue(st.deleteSession("c"))
        assertEquals(listOf("fromA"), st.testTx(null).map { it.testSessionId })
        assertEquals(listOf("fromA"), st.testRx(null).map { it.testSessionId })
        assertEquals(listOf("fromA"), st.testSessions().map { it.id })
    }

    @Test fun anUploadRecordWithoutATokenGoesWithTheSession() {
        val st = SqlStore(testDriver())
        st.insertSession(session("old", SessionStatus.ENDED)); st.saveContribution(contrib("old", null))
        assertTrue(st.deleteSession("old"))
        assertNull(st.contribution("old", "server"))
    }

    @Test fun deleteAllRemovesEveryPositionButKeepsWithdrawalRecords() {
        val st = SqlStore(testDriver())
        st.insertSession(session("old", SessionStatus.ENDED))
        st.insertTestSession(tts("x", 50_000)); st.insertTestTx(ttx("x", 50_100)); st.insertTestRx(trx("x", 50_200))
        st.upsertKnownNode(KnownNode("meshcore", "ab", "Hill", "repeater", 45.0, -75.0, 1, "heard"))
        st.upsertNodeName(7, "Home node", "HOME", null, 1)
        st.insertPrediction("p", null, "{}", 1)
        st.saveContribution(contrib("old", "secret"))
        st.clearAll()
        assertTrue(st.sessions().isEmpty() && st.testTx(null).isEmpty() && st.testRx(null).isEmpty())
        assertTrue(st.knownNodes().isEmpty()); assertTrue(st.predictions().isEmpty())
        val kept = assertNotNull(st.contribution("old", "server"))
        assertEquals("secret", kept.deleteToken); assertNull(kept.partsJson)
    }

    @Test fun anUploadInterruptedMidWayStaysWithdrawableAfterItsSessionIsDeleted() {
        val st = SqlStore(testDriver())
        st.insertSession(session("a", SessionStatus.ENDED)); st.insertSession(session("b", SessionStatus.ENDED))
        fun rec(sid: String, acked: Set<Int>) = contrib(sid, "t-$sid").copy(destination = "default", sessionKey = "a".repeat(24),
            status = ContributionStatus.UPLOADING, acked = acked)
        st.saveContribution(rec("a", setOf(0)))       // part 1 accepted, then the app died
        st.saveContribution(rec("b", emptySet()))     // died before any reply came back
        assertTrue(st.deleteSession("a")); assertTrue(st.deleteSession("b"))
        assertEquals(ContributionStatus.PARTIAL, st.contribution("a", "default")!!.status)   // no upload can run for a deleted session
        assertEquals(ContributionStatus.FAILED, st.contribution("b", "default")!!.status)    // the server may still hold a part
        val c = meshsurvey.core.community.Contributions(st, "t")
        assertEquals(2, st.orphanContributions("default").count { c.canWithdraw(it) })
    }

    @Test fun deleteAllIsRefusedWhileASessionOrATestIsRecording() {
        val st = SqlStore(testDriver())
        st.insertSession(session("live", SessionStatus.ACTIVE))
        assertFalse(st.clearAll())
        assertEquals(listOf("live"), st.sessions().map { it.id })                          // nothing removed
        st.endSession("live", 3_000, SessionStatus.ENDED)
        st.insertTestSession(tts("running", 5_000).copy(endedMs = null))
        assertFalse(st.clearAll())
        st.endTestSession("running", 6_000, "done")
        assertTrue(st.clearAll())
        assertTrue(st.sessions().isEmpty())
    }
}
