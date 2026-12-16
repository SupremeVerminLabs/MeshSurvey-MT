package meshsurvey.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import meshsurvey.core.community.Community
import meshsurvey.core.community.ContributionStatus
import meshsurvey.core.community.Contributions
import meshsurvey.core.community.Destination
import meshsurvey.core.community.PrivacyZone
import meshsurvey.core.util.Geo
import meshsurvey.core.community.ShareSettings
import meshsurvey.core.export.Bundle
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.newUuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A stand-in for the community server with the script's rules (tools/community/Code.gs): parts recognised by batch id only,
 * completed session keys, the withdrawal hash kept from the first accepted part, withdrawal by token, and no re-adding of a
 * withdrawn session. Not Google, not Cloudflare: nothing here leaves the test.
 */
class FakeSheet {
    val batches = HashMap<String, Int>(); val complete = HashSet<String>(); val bodies = ArrayList<String>(); val urls = ArrayList<String>()
    val deleteHash = HashMap<String, String>(); val withdrawn = HashSet<String>()
    var failAfter = Int.MAX_VALUE; var calls = 0
    /** Calls (1-based) the server processes in full but whose reply is lost on the way back (a timeout after acceptance). */
    val lostReplies = HashSet<Int>()
    fun post(url: String, body: String): String {
        calls++; urls += url
        if (calls > failAfter) throw RuntimeException("offline")
        bodies += body
        val reply = handle(body)
        if (calls in lostReplies) throw RuntimeException("timeout: reply lost")
        return reply
    }
    fun rowsHeld(sessionKey: String) = batches.filterKeys { it.startsWith(sessionKey) }.values.sum()
    private fun handle(body: String): String {
        val o = Json.parseToJsonElement(body).jsonObject
        fun s(k: String) = (o[k] as JsonPrimitive).content
        if (s("type") == "withdraw") {
            val key = s("session_key")
            if (key in withdrawn) return """{"ok":true,"message":"already withdrawn"}"""
            val h = deleteHash[key] ?: return """{"ok":false,"message":"unknown session"}"""
            if (Community.sha(s("token")) != h) return """{"ok":false,"message":"token does not match"}"""
            val removed = rowsHeld(key)
            batches.keys.removeAll { it.startsWith(key) }; complete -= key; withdrawn += key
            return """{"ok":true,"message":"$removed rows removed"}"""
        }
        if (s("provenance") != "local_rf") return """{"ok":false,"message":"only real"}"""
        val key = s("session_key"); val id = s("batch_id")
        if (key in withdrawn) return """{"ok":false,"message":"this session was withdrawn"}"""
        if (key in complete) return """{"ok":true,"message":"already accepted","receipt":{"batch_id":"$id","accepted":0,"already":true,"complete":true}}"""
        batches[id]?.let { n -> return """{"ok":true,"message":"already accepted","receipt":{"batch_id":"$id","accepted":$n,"already":true}}""" }
        val n = o["rows"]!!.jsonArray.size
        batches[id] = n
        deleteHash.getOrPut(key) { s("delete_hash") }
        if (batches.keys.count { it.startsWith(key) } == s("parts").toInt()) complete += key
        return """{"ok":true,"message":"$n rows added","receipt":{"batch_id":"$id","accepted":$n}}"""
    }
}

class CommunityTest {
    private val day = { _: Long -> "2026-11-27" }
    private val zone = PrivacyZone(37.95, -122.0)
    private fun obs(lat: Double?, lon: Double?, session: String, snr: Double = -3.0, src: Source = Source.LOCAL_RF, fix: String? = "GPS", acc: Double? = 5.0,
                    heard: String = "mt:!0000abcd", ms: Long = 1_000) =
        PredictionTest.obs(lat ?: 0.0, lon ?: 0.0, -100, snr, heard).copy(lat = lat, lon = lon, source = src, fixSource = fix, accuracyM = acc, sessionId = session, rxMs = ms)
    private fun session(id: String = newUuid(), src: Source = Source.LOCAL_RF, status: SessionStatus = SessionStatus.ENDED, start: Long = 1_000) =
        SurveySession(id, start, start + 600_000, status, 0x111, "SERIAL", "2.7", "LONG_FAST", "US", src, hwModel = 4, txPowerDbm = 0)
    private fun ready(st: SqlStore) = Contributions(st, "t").also { it.update(ShareSettings(zones = listOf(zone), zonesConfirmed = true)) }

    @Test fun rowsDoNotKeepTheOrderOfTravel() {
        val s = ShareSettings(zones = listOf(zone))
        val north = listOf(38.10, 38.20, 38.30).map { obs(it, -122.03, "x") }
        val (a, _) = Community.build(north, s, day)
        val (b, _) = Community.build(north.reversed(), s, day)
        assertEquals(a, b)                                            // driving north or south gives the same upload
        assertEquals(a.map { it.cellId }.sorted(), a.map { it.cellId })
    }

    @Test fun aRadioThatRecordedHereBeforeIsMaskedEvenWhenUnplugged() {
        val st = SqlStore(testDriver())
        val old = session(); st.insertSession(old.copy(receiverNode = 0x222))        // radio B recorded a session earlier
        val ses = session(); st.insertSession(ses)
        for (i in 0 until 3) st.insertObservation(obs(37.97 + i * 0.001, -122.03, ses.id, heard = "mt:!00000222", ms = 1_000L + i))
        val sum = ready(st).summary(ses.id, day, ownNodes = emptySet(), nowMs = 5)!!     // B not connected now
        assertTrue(sum.rows.all { it.heardFrom == "own_radio" })
    }

    @Test fun ownMeshCoreRadiosAreMaskedToo() {
        // one of my MeshCore radios (node id from its 4 key bytes) heard directly by another of mine
        val mine = meshsurvey.core.radio.MeshCoreIds.fromPrefix(byteArrayOf(0xa3.toByte(), 0xf1.toByte(), 0x9c.toByte(), 0x07))
        val list = listOf(obs(37.99, -122.06, "x", heard = "mc:a3f19c07d2e4b5a6"), obs(37.99, -122.07, "x", heard = "mc:b4000000aa"))
        val (rows, _) = Community.build(list, ShareSettings(), day, ownNodes = setOf(mine))
        assertEquals(setOf("own_radio", "mc:b4000000"), rows.map { it.heardFrom }.toSet())
    }

    @Test fun privacyFiltersRunBeforeThePayloadIsBuilt() {
        val s = ShareSettings(zones = listOf(zone, PrivacyZone(38.5, -121.5, 500.0, "Work")))
        val list = listOf(obs(37.97, -122.03, "x"), obs(37.97001, -122.03001, "x", snr = -9.0), obs(37.9501, -122.0001, "x"), obs(38.5, -121.5, "x"),
            obs(null, null, "x"), obs(37.98, -122.04, "x", src = Source.SIMULATED), obs(37.98, -122.04, "x", src = Source.IMPORTED), obs(37.98, -122.04, "x", fix = "MOCK"),
            obs(37.99, -122.05, "x", snr = 60.0, acc = 80.0), obs(37.99, -122.06, "x", heard = "mt:!00000111"))
        val (rows, ex) = Community.build(list, s, day, ownNodes = setOf(0x111L))
        assertEquals(2, ex.homeZone); assertEquals(1, ex.noPosition); assertEquals(2, ex.simulatedOrImported); assertEquals(1, ex.mock)
        assertEquals(3, rows.size)
        assertEquals(2, rows[0].n); assertEquals(-6.0, rows[0].snrMedian)
        assertTrue(rows[1].flags.containsAll(listOf("gps_poor", "snr_implausible")))
        assertEquals("own_radio", rows[2].heardFrom)
        // the serialiser refuses simulated sessions outright
        assertFailsWith<IllegalArgumentException> { Community.sessionPart(session(src = Source.SIMULATED), rows, 0, 1, emptyMap(), "tok12345", "t", "0".repeat(64)) }
        val json = Community.sessionPart(session("11111111-2222-4333-8444-555555555555"), rows, 0, 1, mapOf("radio_model" to "TBEAM"), "tok12345", "t", "0".repeat(64))
        assertFalse(json.contains("11111111-2222")); assertFalse(json.contains("\"device")); assertTrue(json.contains("\"provenance\":\"local_rf\""))
    }

    @Test fun freshInstallNeverUploadsAndDecliningKeepsLocalData() {
        val st = SqlStore(testDriver())
        val c = Contributions(st, "t")
        assertFalse(c.settings.autoUpload); assertTrue(c.settings.promptAfterSession); assertEquals(Destination.COMMUNITY, c.settings.destination)
        val ses = session(); st.insertSession(ses); st.insertObservation(obs(37.97, -122.03, ses.id))
        assertTrue(c.autoCandidates(10_000_000).isEmpty())
        val sheet = FakeSheet()
        assertTrue(c.upload(ses.id, day, emptySet(), 5, sheet::post).contains("privacy zones"))     // no zones confirmed yet: nothing sent
        assertEquals(0, sheet.calls)
        c.keepLocal(ses.id, 5)
        assertEquals(ContributionStatus.EXCLUDED, c.status(ses.id)!!.status)
        assertEquals(1, st.observations().size); assertEquals(1, st.sessions().size)
        c.update(c.settings.copy(zones = listOf(zone), zonesConfirmed = true))
        assertTrue(c.autoCandidates(10_000_000).isEmpty())                                            // auto-upload still off
    }

    @Test fun historicalSessionUploadsOnceResumesWithoutDuplicatesAndWithdraws() {
        val st = SqlStore(testDriver())
        val ses = session(id = "0123456789abcdef")                                                      // an older (pre-UUID) session id still works
        st.insertSession(ses)
        for (i in 0 until 700) st.insertObservation(obs(37.97 + i * 0.001, -122.03, ses.id, ms = 1_000L + i))
        val c = ready(st)
        val sum = c.summary(ses.id, day, emptySet(), 5)!!
        assertNull(sum.ineligible); assertEquals(700, sum.cells); assertEquals("MeshSurvey community server", sum.destination)
        val sheet = FakeSheet().apply { failAfter = 1 }                                                // network drops after the first part
        assertTrue(c.upload(ses.id, day, emptySet(), 5, sheet::post).contains("Partly uploaded"))
        assertEquals(ContributionStatus.PARTIAL, c.status(ses.id)!!.status)
        assertTrue(c.status(ses.id)!!.nextRetryMs!! >= 5 + Contributions.FIRST_RETRY_MS)               // backoff, no tight loop
        sheet.failAfter = Int.MAX_VALUE
        assertTrue(c.upload(ses.id, day, emptySet(), 6, sheet::post).startsWith("Uploaded: 700 of 700"))
        assertEquals(3, sheet.batches.size); assertEquals(700, sheet.batches.values.sum())             // 3 parts, each sent once
        assertEquals(ContributionStatus.UPLOADED, c.status(ses.id)!!.status)
        assertEquals("Already uploaded", c.upload(ses.id, day, emptySet(), 7, sheet::post))
        // the same session imported on another device is someone else's data: it is never offered for upload from there
        val other = SqlStore(testDriver())
        Bundle.import(Bundle.export(st, "devA", "t", 10), other, "devB", 11)
        assertEquals(ses.id, other.sessions().single().id)                                             // UUID preserved through export/import
        val c2 = ready(other)
        assertNotNull(c2.summary(ses.id, day, emptySet(), 12)!!.ineligible)
        assertTrue(c2.upload(ses.id, day, emptySet(), 12, sheet::post).startsWith("Not uploaded"))
        assertEquals(700, sheet.batches.values.sum())
        // withdrawal uses the private token; local data unchanged
        assertTrue(c.withdraw(ses.id, 13, sheet::post).startsWith("Withdrawn"))
        assertEquals(ContributionStatus.WITHDRAWN, c.status(ses.id)!!.status)
        assertTrue(sheet.bodies.last().contains(c.status(ses.id)!!.deleteToken!!))
        assertFalse(sheet.bodies.first().contains(c.status(ses.id)!!.deleteToken!!))                   // only its hash went with the data
        assertEquals(700, st.observations().size)
    }

    @Test fun simultaneousSessionsStayDistinctAndSimulatedOnesAreExcluded() {
        val st = SqlStore(testDriver())
        val a = session(start = 5_000); val b = session(start = 5_000); val sim = session(src = Source.SIMULATED)
        listOf(a, b, sim).forEach { st.insertSession(it); st.insertObservation(obs(37.97, -122.03, it.id)) }
        assertNotEquals(Community.sessionKey(a.id), Community.sessionKey(b.id))
        val c = ready(st); val sheet = FakeSheet()
        c.upload(a.id, day, emptySet(), 9, sheet::post); c.upload(b.id, day, emptySet(), 9, sheet::post)
        assertEquals(2, sheet.complete.size)
        assertTrue(c.upload(sim.id, day, emptySet(), 9, sheet::post).contains("simulated"))
        assertEquals(ContributionStatus.EXCLUDED, c.status(sim.id)!!.status)
        assertEquals(2, sheet.calls)
        // auto-upload, once permitted, picks up only real finished sessions not yet decided
        c.update(c.settings.copy(autoUpload = true))
        assertTrue(c.autoCandidates(10).isEmpty())
    }

    @Test fun equipmentIsOptInAndCoarse() {
        val st = SqlStore(testDriver())
        st.upsertProfile(meshsurvey.core.model.EquipmentProfile("p", "My callsign K1ABC rig", radioMake = "LilyGO", antennaGainDbi = 5.8,
            antennaType = meshsurvey.core.model.AntennaType.EXTERNAL, placement = meshsurvey.core.model.Placement.OUTDOOR, mounting = meshsurvey.core.model.Mounting.STATIONARY, notes = "roof"))
        val ses = session().copy(profileId = "p")
        val c = ready(st)
        assertTrue(c.equipmentFor(ses).isEmpty())
        c.update(c.settings.copy(shareRadioModel = true, shareAntennaCategory = true, shareAntennaInternalExternal = true, shareInstallation = true, shareTxPower = true))
        val e = c.equipmentFor(ses)
        assertEquals("gain_3_to_6dbi", e["antenna_category"]); assertEquals("external", e["antenna"]); assertEquals("outdoor_stationary", e["installation"])
        assertEquals("firmware_default", e["tx_power_dbm"])
        assertFalse(e.values.any { it.contains("K1ABC") || it.contains("roof") || it.contains("LilyGO") })
    }

    @Test fun settingsPersistAndTheFirstVersionMigratesWithoutGrantingUploads() {
        val st = SqlStore(testDriver())
        st.setMeta(Contributions.KEY_SETTINGS_V1, """{"enabled":true,"endpoint":"https://example.org/exec","home_lat":1.0,"home_lon":2.0,"auto":true}""")
        val c = Contributions(st, "t")
        assertEquals(Destination.CUSTOM, c.settings.destination); assertEquals(1, c.settings.zones.size); assertFalse(c.settings.autoUpload)
        c.update(c.settings.copy(shareTxPower = true))
        assertEquals(c.settings, Contributions(st, "t").settings)
    }

    // ---------------- community default: Cloudflare D1 Worker (Part 1 of the hardware-candidate run) ----------------

    private val worker = Community.COMMUNITY_ENDPOINT

    @Test fun freshInstallUsesTheCommunityWorkerWithoutAnyUploadPermission() {
        val c = Contributions(SqlStore(testDriver()), "t")
        val s = c.settings
        assertEquals(Destination.COMMUNITY, s.destination); assertEquals(worker, s.endpoint)
        assertEquals("https://meshsurvey-community.grz259p9jg.workers.dev", worker)
        assertTrue(s.downloadMap); assertFalse(s.autoUpload); assertFalse(s.autoUploadActive); assertFalse(s.zonesConfirmed)
        assertTrue(s.promptAfterSession); assertFalse(s.supportsOddityReports)
        assertEquals("Cloudflare", s.provider)
    }

    @Test fun savedOffAndCustomChoicesSurviveTheUpgrade() {
        val off = SqlStore(testDriver()); off.setMeta(Contributions.KEY_SETTINGS, """{"destination":"OFF","download_map":false,"zones_confirmed":true}""")
        val o = Contributions(off, "t").settings
        assertEquals(Destination.OFF, o.destination); assertEquals("", o.endpoint); assertFalse(o.downloadMap)
        val cu = SqlStore(testDriver()); cu.setMeta(Contributions.KEY_SETTINGS, """{"destination":"CUSTOM","custom_endpoint":"https://example.org/exec","auto":true,"auto_dest":"custom:https://example.org/exec"}""")
        val c = Contributions(cu, "t").settings
        assertEquals(Destination.CUSTOM, c.destination); assertEquals("https://example.org/exec", c.endpoint)
        assertTrue(c.autoUploadGranted); assertFalse(c.autoUploadActive)                               // kept for its destination, not used (manual-only)
        assertTrue(c.supportsOddityReports)                                                           // an unknown custom address may offer it
    }

    @Test fun legacySheetUsersKeepTheirReceiptsAndRetriesOnTheSheet() {
        val st = SqlStore(testDriver())
        st.setMeta(Contributions.KEY_SETTINGS, """{"destination":"DEFAULT","zones_confirmed":true,"auto":true}""")
        val ses = session(); st.insertSession(ses)
        st.saveContribution(meshsurvey.core.community.Contribution(ses.id, "default", ContributionStatus.PARTIAL, Community.sessionKey(ses.id), "[\"p\"]",
            emptySet(), 0, 3, null, "tok", null, "network", 5L, 1L))
        val c = Contributions(st, "t")
        assertEquals(Destination.DEFAULT, c.settings.destination); assertEquals(Community.DEFAULT_ENDPOINT, c.settings.endpoint)
        assertEquals("default", c.settings.destinationKey); assertEquals(ContributionStatus.PARTIAL, c.status(ses.id)!!.status)
        assertEquals("tok", c.status(ses.id)!!.deleteToken)                                           // withdrawal token still reachable
        assertTrue(c.settings.autoUploadGranted)                                                       // the old permission is kept, for the old sheet only…
        assertFalse(c.settings.autoUploadActive); assertTrue(c.autoCandidates(10).isEmpty())           // …but this version sends nothing unattended
        // switching to the community server does not carry that permission over, and the old record is not shown there
        c.update(c.settings.copy(destination = Destination.COMMUNITY))
        assertFalse(c.settings.autoUploadGranted); assertTrue(c.autoCandidates(10).isEmpty()); assertNull(c.status(ses.id))
        c.update(c.settings.copy(destination = Destination.DEFAULT))
        assertEquals(ContributionStatus.PARTIAL, c.status(ses.id)!!.status)
    }

    @Test fun savedDefaultWithNothingEverSentMovesToTheCommunityServer() {
        val st = SqlStore(testDriver())
        st.setMeta(Contributions.KEY_SETTINGS, """{"destination":"DEFAULT","zones_confirmed":true}""")
        assertEquals(Destination.COMMUNITY, Contributions(st, "t").settings.destination)
        assertEquals(Destination.COMMUNITY, Contributions(st, "t").settings.destination)              // stays put on the next start
        val v1 = SqlStore(testDriver())
        v1.setMeta(Contributions.KEY_SETTINGS_V1, """{"endpoint":"${Community.DEFAULT_ENDPOINT}","home_lat":1.0,"home_lon":2.0,"auto":true}""")
        val m = Contributions(v1, "t").settings
        assertEquals(Destination.COMMUNITY, m.destination); assertFalse(m.autoUpload)
    }

    @Test fun savedDefaultWithAutoUploadOrAnyRecordStaysOnTheLegacySheet() {
        val st = SqlStore(testDriver())
        st.setMeta(Contributions.KEY_SETTINGS, """{"destination":"DEFAULT","zones_confirmed":true,"auto":true}""")
        assertEquals(Destination.DEFAULT, Contributions(st, "t").settings.destination)                 // a standing permission names the old sheet
    }

    @Test fun customAddressOfTheWorkerSharesReceiptsWithTheCommunityDestination() {
        val st = SqlStore(testDriver())
        st.setMeta(Contributions.KEY_SETTINGS, """{"destination":"CUSTOM","custom_endpoint":"$worker","zones_confirmed":true}""")
        val ses = session(); st.insertSession(ses)
        st.saveContribution(meshsurvey.core.community.Contribution(ses.id, "custom:$worker", ContributionStatus.UPLOADED, Community.sessionKey(ses.id), "[]",
            setOf(0), 4, 4, "[]", "tok", 9L, null, null, 9L))
        val c = Contributions(st, "t")
        assertEquals(Destination.CUSTOM, c.settings.destination)                                      // the saved choice is not rewritten
        assertEquals(ContributionStatus.UPLOADED, c.status(ses.id)!!.status)
        c.update(c.settings.copy(destination = Destination.COMMUNITY))
        assertEquals(ContributionStatus.UPLOADED, c.status(ses.id)!!.status)                          // same destination, same receipt
        assertEquals("Already uploaded", c.upload(ses.id, day, emptySet(), 20) { _, _ -> error("must not post") })
        assertFalse(c.settings.supportsOddityReports)
    }

    @Test fun aStandingPermissionStaysTiedToItsDestinationButSendsNothing() {
        val st = SqlStore(testDriver())
        val ses = session(); st.insertSession(ses); st.insertObservation(obs(37.97, -122.03, ses.id))
        val c = ready(st)
        c.update(c.settings.copy(autoUpload = true))                                                   // flag without a named destination: no permission
        assertFalse(c.settings.autoUploadGranted)
        c.update(c.settings.copy(autoUpload = true, autoUploadFor = c.settings.destinationKey))
        assertTrue(c.settings.autoUploadGranted)
        c.update(c.settings.copy(destination = Destination.CUSTOM, customEndpoint = "https://example.org/exec"))
        assertFalse(c.settings.autoUploadGranted)                                                      // never transferred to another backend
        c.update(c.settings.copy(destination = Destination.COMMUNITY))
        assertTrue(c.settings.autoUploadGranted)
        assertFalse(c.settings.autoUploadActive)                                                       // manual-only in this version
        assertTrue(c.autoCandidates(10).isEmpty())
        assertEquals(Contributions(st, "t").settings, c.settings)                                      // persisted unchanged
    }

    @Test fun oldConsentAndPendingRetriesMakeZeroBackgroundPosts() {
        val st = SqlStore(testDriver())
        val old = session(start = 1_000); val fresh = session(start = 9_000_000)
        listOf(old, fresh).forEach { st.insertSession(it); st.insertObservation(obs(37.97, -122.03, it.id)) }
        // saved by an earlier version: standing permission for the community server, a cutoff, and a failed upload whose retry time passed
        st.setMeta(Contributions.KEY_SETTINGS, """{"destination":"COMMUNITY","zones_confirmed":true,"auto":true,"auto_dest":"custom:$worker","auto_since":5000000,""" +
            """"zones":[{"lat":37.95,"lon":-122.0,"radius_m":250.0,"label":"Home"}]}""")
        val pending = meshsurvey.core.community.Contribution(old.id, "custom:$worker", ContributionStatus.FAILED, Community.sessionKey(old.id), "[\"p\"]",
            emptySet(), 0, 1, "[]", "tok", null, "network", 10L, 1L)
        st.saveContribution(pending)
        val c = Contributions(st, "t")
        assertTrue(c.settings.autoUploadGranted)
        val posts = ArrayList<String>()
        // what the app's background loop asks for, at any time later
        for (now in listOf(20L, 20_000_000L, 999_000_000L)) c.autoCandidates(now).forEach { id -> c.upload(id, day, emptySet(), now) { u, b -> posts += u; "{}" } }
        assertTrue(posts.isEmpty())
        // receipts, pending record, destination identity and withdrawal token are untouched
        assertEquals(pending, c.status(old.id))
        assertEquals(listOf(old.id), c.unfinished().map { it.sessionId })                              // listed for the user to resume
        assertEquals("custom:$worker", c.settings.autoUploadFor); assertEquals(5_000_000L, c.settings.autoUploadSinceMs)
        c.update(c.settings)                                                                           // saving settings keeps them too
        assertEquals("custom:$worker", Contributions(st, "t").settings.autoUploadFor)
    }

    @Test fun manualUploadAfterPreviewSendsOnlyThatSession() {
        val st = SqlStore(testDriver())
        val a = session(); val b = session(start = 2_000)
        listOf(a, b).forEach { st.insertSession(it); st.insertObservation(obs(37.97, -122.03, it.id)) }
        val c = ready(st)
        val preview = c.summary(a.id, day, emptySet(), 5)!!
        assertNull(preview.ineligible); assertEquals(1, preview.rows.size)
        val sheet = FakeSheet()
        assertTrue(c.upload(a.id, day, emptySet(), 6, sheet::post).startsWith("Uploaded"))
        assertEquals(1, sheet.calls)
        assertTrue(sheet.bodies.single().contains(Community.sessionKey(a.id)))
        assertNull(c.status(b.id))                                                                     // the other session was not touched
    }

    @Test fun aRetryIsBlockedWhenANewPrivacyZoneCoversPartOfThePreparedUpload() {
        val st = SqlStore(testDriver())
        val ses = session(); st.insertSession(ses)
        for (i in 0 until 700) st.insertObservation(obs(37.97 + i * 0.001, -122.03, ses.id, ms = 1_000L + i))
        val c = ready(st)
        val sheet = FakeSheet().apply { failAfter = 1 }
        assertTrue(c.upload(ses.id, day, emptySet(), 5, sheet::post).contains("Partly uploaded"))
        val before = c.status(ses.id)!!
        sheet.failAfter = Int.MAX_VALUE
        // the user adds a zone over squares that are in a part not yet sent (rows 300..699 are further north)
        c.update(c.settings.copy(zones = c.settings.zones + PrivacyZone(37.97 + 500 * 0.001, -122.03, 300.0, "Work")))
        val calls = sheet.calls
        val msg = c.upload(ses.id, day, emptySet(), 6, sheet::post)
        assertTrue(msg.startsWith("Not resumed"), msg)
        assertEquals(calls, sheet.calls)                                                               // nothing more was sent
        val after = c.status(ses.id)!!
        assertEquals(ContributionStatus.PARTIAL, after.status)
        assertEquals(before.acked, after.acked); assertEquals(before.receipt, after.receipt)            // receipt kept
        assertEquals(before.deleteToken, after.deleteToken); assertEquals(before.partsJson, after.partsJson)
        assertNull(after.nextRetryMs); assertTrue(after.error!!.contains("privacy zone"))
        assertTrue(c.withdraw(ses.id, 7, sheet::post).startsWith("Withdrawn"))                         // what was accepted can still be withdrawn
    }

    @Test fun aRetryResumesWhenThePreparedUploadIsStillAllowed() {
        val st = SqlStore(testDriver())
        val ses = session(); st.insertSession(ses)
        for (i in 0 until 700) st.insertObservation(obs(37.97 + i * 0.001, -122.03, ses.id, ms = 1_000L + i))
        val c = ready(st)
        val sheet = FakeSheet().apply { failAfter = 1 }
        c.upload(ses.id, day, emptySet(), 5, sheet::post)
        sheet.failAfter = Int.MAX_VALUE
        // a zone far away changes nothing in this session
        c.update(c.settings.copy(zones = c.settings.zones + PrivacyZone(10.0, 10.0, 300.0, "Far")))
        assertTrue(c.upload(ses.id, day, emptySet(), 6, sheet::post).startsWith("Uploaded: 700 of 700"))
    }

    @Test fun aRetryIsBlockedWhenEquipmentOrFlaggedSharingWasTurnedOff() {
        val st = SqlStore(testDriver())
        val ses = session(); st.insertSession(ses)
        st.insertObservation(obs(37.97, -122.03, ses.id, acc = 80.0))                                  // poor GPS: a flagged square
        val c = ready(st)
        c.update(c.settings.copy(shareRadioModel = true))
        c.upload(ses.id, day, emptySet(), 5) { _, _ -> throw RuntimeException("offline") }
        assertEquals(ContributionStatus.FAILED, c.status(ses.id)!!.status)
        c.update(c.settings.copy(shareRadioModel = false))
        val posts = ArrayList<String>()
        val m1 = c.upload(ses.id, day, emptySet(), 6) { u, _ -> posts += u; "{}" }
        assertTrue(m1.startsWith("Not resumed") && m1.contains("equipment"), m1); assertTrue(posts.isEmpty())
        c.update(c.settings.copy(shareRadioModel = true, includeFlagged = false))
        val m2 = c.upload(ses.id, day, emptySet(), 7) { u, _ -> posts += u; "{}" }
        assertTrue(m2.startsWith("Not resumed") && m2.contains("quality-flagged"), m2); assertTrue(posts.isEmpty())
        assertTrue(c.canWithdraw(c.status(ses.id)))                                                    // the failed attempt may be on the server
    }

    // ---------------- Community batch 2: withdrawal of unfinished uploads, resume check, lost replies ----------------

    /** A finished session of 700 squares (3 parts: 300, 300, 100), all heard from [heard], receptions at ms 1000..1699. */
    private fun bigSession(st: SqlStore, heard: String = "mt:!0000abcd"): SurveySession {
        val ses = session(); st.insertSession(ses)
        for (i in 0 until 700) st.insertObservation(obs(37.97 + i * 0.001, -122.03, ses.id, heard = heard, ms = 1_000L + i))
        return ses
    }
    /** A zone over squares in the second part (rows 300..599), which has not been sent after a drop after part 1. */
    private val zoneOverPart2 = PrivacyZone(37.97 + 500 * 0.001, -122.03, 300.0, "Work")

    @Test fun aPartialUploadBlockedByANewZoneCanStillBeWithdrawnFromTheServer() {
        val st = SqlStore(testDriver()); val ses = bigSession(st)
        val c = ready(st); val sheet = FakeSheet().apply { failAfter = 1 }
        assertTrue(c.upload(ses.id, day, emptySet(), 5, sheet::post).contains("Partly uploaded"))
        sheet.failAfter = Int.MAX_VALUE
        c.update(c.settings.copy(zones = c.settings.zones + zoneOverPart2))
        val blockedMsg = c.upload(ses.id, day, emptySet(), 6, sheet::post)
        assertTrue(blockedMsg.startsWith("Not resumed") && blockedMsg.contains("Withdraw"), blockedMsg)
        val rec = c.status(ses.id)!!
        assertEquals(ContributionStatus.PARTIAL, rec.status); assertTrue(c.canWithdraw(rec))         // offered although Resume is blocked
        val key = Community.sessionKey(ses.id)
        assertEquals(300, sheet.rowsHeld(key))
        val m = c.withdraw(ses.id, 7, sheet::post)
        assertTrue(m.startsWith("Withdrawn: 300 rows removed"), m)
        assertEquals(worker, sheet.urls.last())                                                        // the destination the upload went to
        assertTrue(sheet.bodies.last().contains(rec.deleteToken!!))
        assertEquals(0, sheet.rowsHeld(key)); assertTrue(key in sheet.withdrawn)
        val after = c.status(ses.id)!!
        assertEquals(ContributionStatus.WITHDRAWN, after.status)
        assertEquals(rec.receipt, after.receipt); assertEquals(rec.deleteToken, after.deleteToken)    // history kept
        assertFalse(c.canWithdraw(after))
        // a withdrawn session is not sent again, even with the zone removed
        c.update(c.settings.copy(zones = listOf(zone)))
        val calls = sheet.calls
        assertTrue(c.upload(ses.id, day, emptySet(), 8, sheet::post).contains("withdrawn")); assertEquals(calls, sheet.calls)
        assertEquals(700, st.observations().size)                                                      // local data untouched
    }

    @Test fun aFailedWithdrawalKeepsTheReceiptAndTokenAndCanBeTriedAgain() {
        val st = SqlStore(testDriver()); val ses = bigSession(st)
        val c = ready(st); val sheet = FakeSheet().apply { failAfter = 1 }
        c.upload(ses.id, day, emptySet(), 5, sheet::post)
        sheet.failAfter = Int.MAX_VALUE
        val rec = c.status(ses.id)!!
        fun assertKept() {
            val now = c.status(ses.id)!!
            assertEquals(rec.status, now.status); assertEquals(rec.receipt, now.receipt); assertEquals(rec.deleteToken, now.deleteToken)
            assertEquals(rec.partsJson, now.partsJson); assertEquals(rec.acked, now.acked); assertTrue(c.canWithdraw(now))
        }
        val m1 = c.withdraw(ses.id, 7) { _, _ -> throw RuntimeException("timeout") }
        assertTrue(m1.startsWith("Withdrawal failed: timeout") && m1.contains("token are kept"), m1)
        assertKept(); assertTrue(c.status(ses.id)!!.error!!.startsWith("withdrawal failed"))
        val m2 = c.withdraw(ses.id, 8) { _, _ -> """{"ok":false,"message":"token does not match"}""" }
        assertTrue(m2.startsWith("Withdrawal refused: token does not match"), m2)
        assertKept()
        assertTrue(c.withdraw(ses.id, 9, sheet::post).startsWith("Withdrawn"))
        assertEquals(ContributionStatus.WITHDRAWN, c.status(ses.id)!!.status)
    }

    @Test fun withdrawalGoesToTheRecordsOwnDestinationAndNeedsItsToken() {
        val st = SqlStore(testDriver())
        st.setMeta(Contributions.KEY_SETTINGS, """{"destination":"DEFAULT","zones_confirmed":true}""")
        val ses = session(); st.insertSession(ses)
        val failed = meshsurvey.core.community.Contribution(ses.id, "default", ContributionStatus.FAILED, Community.sessionKey(ses.id), "[\"p\"]",
            emptySet(), 0, 3, null, "tok", null, "network", null, 1L)
        st.saveContribution(failed)
        val c = Contributions(st, "t")
        assertEquals(Destination.DEFAULT, c.settings.destination)                                      // kept on the legacy sheet: it holds a record
        assertTrue(c.canWithdraw(c.status(ses.id)))
        val urls = ArrayList<String>()
        assertTrue(c.withdraw(ses.id, 5) { u, _ -> urls += u; """{"ok":true,"message":"0 rows removed"}""" }.startsWith("Withdrawn"))
        assertEquals(listOf(Community.DEFAULT_ENDPOINT), urls)
        assertEquals("Already withdrawn", c.withdraw(ses.id, 6) { _, _ -> error("must not post") })
        assertEquals(Community.COMMUNITY_ENDPOINT, Contributions.endpointFor("custom:" + Community.COMMUNITY_ENDPOINT))
        // not offered without a token, for kept-local sessions, once withdrawn, or before anything was attempted
        assertFalse(c.canWithdraw(failed.copy(deleteToken = null)))
        assertFalse(c.canWithdraw(failed.copy(status = ContributionStatus.EXCLUDED)))
        assertFalse(c.canWithdraw(failed.copy(status = ContributionStatus.WITHDRAWN)))
        assertFalse(c.canWithdraw(failed.copy(status = ContributionStatus.PENDING)))
        assertFalse(c.canWithdraw(failed.copy(destination = "off")))
        assertTrue(c.canWithdraw(failed.copy(status = ContributionStatus.PARTIAL)))
        assertTrue(c.canWithdraw(failed.copy(status = ContributionStatus.UPLOADED)))
    }

    @Test fun resumeIsNotRefusedWhenARadioWasUnpluggedOrTheTimeZoneChanged() {
        val east = { ms: Long -> if (ms < 1_350) "2026-11-27" else "2026-11-28" }                       // some receptions just after local midnight
        val west = { _: Long -> "2026-11-27" }                                                          // the same receptions seen from further west
        val both = setOf(0x111L, 0x222L)
        for ((dayNow, ownNow) in listOf(east to setOf(0x111L), west to both, west to emptySet<Long>())) {
            val st = SqlStore(testDriver()); val ses = bigSession(st, heard = "mt:!00000222")          // radio A heard radio B directly
            val c = ready(st); val sheet = FakeSheet().apply { failAfter = 1 }
            assertTrue(c.upload(ses.id, east, both, 5, sheet::post).contains("Partly uploaded"))      // prepared with both radios connected
            val frozen = c.status(ses.id)!!.parts
            assertTrue(frozen[1].contains("\"heard_from\":\"own_radio\"")); assertTrue(frozen[2].contains("\"day\":\"2026-11-28\""))
            sheet.failAfter = Int.MAX_VALUE
            val m = c.upload(ses.id, dayNow, ownNow, 6, sheet::post)
            assertTrue(m.startsWith("Uploaded: 700 of 700"), m)
            assertEquals(frozen.drop(1), sheet.bodies.drop(1))                                         // the rest went exactly as prepared: same batch ids and rows
            assertEquals(700, sheet.batches.values.sum())
        }
    }

    @Test fun aNewlyExcludedSquareStillBlocksTheRetryWhateverTheRadiosOrTimeZone() {
        val st = SqlStore(testDriver()); val ses = bigSession(st, heard = "mt:!00000222")
        val c = ready(st); val sheet = FakeSheet().apply { failAfter = 1 }
        c.upload(ses.id, day, setOf(0x111L, 0x222L), 5, sheet::post)
        sheet.failAfter = Int.MAX_VALUE
        c.update(c.settings.copy(zones = c.settings.zones + zoneOverPart2))
        val calls = sheet.calls
        val m = c.upload(ses.id, { _: Long -> "2026-11-26" }, emptySet(), 6, sheet::post)
        assertTrue(m.startsWith("Not resumed") && m.contains("privacy zone"), m)
        assertEquals(calls, sheet.calls)
        // a zone touching only one reception of a square that holds several still blocks: the frozen summary includes it
        val grid = meshsurvey.core.map.Grid(Community.CELL_M)
        val b = grid.bounds(grid.key(37.97, -122.03))
        val north = b.centerLat + 10 / 111_320.0                                                        // 10 m north of the centre: same square
        assertEquals(Community.cellIdAt(b.centerLat, b.centerLon), Community.cellIdAt(north, b.centerLon))
        val st2 = SqlStore(testDriver()); val s2 = session(); st2.insertSession(s2)
        st2.insertObservation(obs(b.centerLat, b.centerLon, s2.id, ms = 1_000))
        st2.insertObservation(obs(north, b.centerLon, s2.id, ms = 1_001))
        val c2 = ready(st2)
        c2.upload(s2.id, day, emptySet(), 5) { _, _ -> throw RuntimeException("offline") }
        c2.update(c2.settings.copy(zones = c2.settings.zones + PrivacyZone(north, b.centerLon, 2.0, "Tiny")))
        assertTrue(c2.summary(s2.id, day, emptySet(), 6)!!.rows.isEmpty())                            // a fresh upload leaves the square out too…
        assertTrue(c2.upload(s2.id, day, emptySet(), 6) { _, _ -> error("must not post") }.startsWith("Not resumed"))   // …and the frozen summary is not sent
    }

    @Test fun aSquareOnTheEdgeOfAZoneIsLeftOutWholeSoAnUploadStartedAtHomeStillResumes() {
        val grid = meshsurvey.core.map.Grid(Community.CELL_M)
        val edge = grid.bounds(grid.key(zone.lat + zone.radiusM / 111_320.0, zone.lon))                // the square the zone's north edge runs through
        val inside = edge.lat0 + 0.1 / 111_320.0; val outside = edge.lat1 - 0.1 / 111_320.0
        assertTrue(Geo.distanceM(inside, zone.lon, zone.lat, zone.lon) <= zone.radiusM)
        assertTrue(Geo.distanceM(outside, zone.lon, zone.lat, zone.lon) > zone.radiusM)
        val st = SqlStore(testDriver()); val ses = session(); st.insertSession(ses)
        st.insertObservation(obs(inside, zone.lon, ses.id, ms = 1_000))                                  // leaving home…
        st.insertObservation(obs(outside, zone.lon, ses.id, ms = 1_001))                                 // …the same square, just outside the zone
        st.insertObservation(obs(37.97, -122.03, ses.id, ms = 1_002))                                    // and down the road
        val c = ready(st)
        val sum = c.summary(ses.id, day, emptySet(), 5)!!
        assertEquals(listOf(Community.cellIdAt(37.97, -122.03)), sum.rows.map { it.cellId })
        assertEquals(2, sum.excluded.homeZone)
        assertTrue(c.upload(ses.id, day, emptySet(), 5) { _, _ -> throw RuntimeException("offline") }.isNotEmpty())
        val m = c.upload(ses.id, day, emptySet(), 6, FakeSheet()::post)                                // nothing changed: the resume goes through
        assertTrue(m.startsWith("Uploaded"), m)
    }

    @Test fun aSquareWhoseSharedCentreIsInsideAZoneIsLeftOut() {
        val grid = meshsurvey.core.map.Grid(Community.CELL_M)
        val b = grid.bounds(grid.key(37.97, -122.03))
        val reception = b.lat1 - 0.5 / 111_320.0                                                          // near the square's north edge
        // a zone whose edge runs between the square's centre (inside) and the reception (outside)
        val r = Geo.distanceM(b.centerLat, b.centerLon, b.centerLat - 100 / 111_320.0, b.centerLon) + 1.0
        val near = PrivacyZone(b.centerLat - 100 / 111_320.0, b.centerLon, r, "Near")
        assertFalse(Community.inHomeZone(reception, b.centerLon, ShareSettings(zones = listOf(near))))
        val (rows, ex) = Community.build(listOf(obs(reception, b.centerLon, "x")), ShareSettings(zones = listOf(near)), day)
        assertTrue(rows.isEmpty()); assertEquals(1, ex.homeZone)
        val oddity = Community.oddityPayload("odd", reception, b.centerLon, "2026-11-27", "sub12345", "t", ShareSettings(zones = listOf(near)))
        assertTrue(oddity.contains("\"lat\":null"), oddity)
        assertEquals(1, Community.build(listOf(obs(reception, b.centerLon, "x")), ShareSettings(zones = listOf(zone)), day).first.size)
    }

    @Test fun aChangedEquipmentValueDoesNotBlockButAStoppedCategoryDoes() {
        val st = SqlStore(testDriver())
        st.upsertProfile(meshsurvey.core.model.EquipmentProfile("p", "rig", antennaGainDbi = 2.0))
        val ses = session().copy(profileId = "p"); st.insertSession(ses); st.insertObservation(obs(37.97, -122.03, ses.id))
        val c = ready(st); c.update(c.settings.copy(shareAntennaCategory = true))
        c.upload(ses.id, day, emptySet(), 5) { _, _ -> throw RuntimeException("offline") }
        st.upsertProfile(meshsurvey.core.model.EquipmentProfile("p", "rig", antennaGainDbi = 5.0))      // the profile is edited afterwards
        val sheet = FakeSheet()
        assertTrue(c.upload(ses.id, day, emptySet(), 6, sheet::post).startsWith("Uploaded"))
        assertTrue(sheet.bodies.single().contains("gain_below_3dbi"))                                  // sent as prepared
        // the same, but the category is no longer shared
        val st2 = SqlStore(testDriver())
        st2.upsertProfile(meshsurvey.core.model.EquipmentProfile("p", "rig", antennaGainDbi = 2.0))
        val s2 = session().copy(profileId = "p"); st2.insertSession(s2); st2.insertObservation(obs(37.97, -122.03, s2.id))
        val c2 = ready(st2); c2.update(c2.settings.copy(shareAntennaCategory = true))
        c2.upload(s2.id, day, emptySet(), 5) { _, _ -> throw RuntimeException("offline") }
        c2.update(c2.settings.copy(shareAntennaCategory = false))
        assertTrue(c2.upload(s2.id, day, emptySet(), 6) { _, _ -> error("must not post") }.contains("equipment"))
    }

    @Test fun aLostReplyIsResumedUnchangedAndTheServerDoesNotCountItTwice() {
        val st = SqlStore(testDriver()); val ses = bigSession(st)
        val c = ready(st); val sheet = FakeSheet().apply { lostReplies += 2 }                        // part 2 is stored, its reply never arrives
        val m0 = c.upload(ses.id, day, emptySet(), 5, sheet::post)
        assertTrue(m0.startsWith("Partly uploaded (1 of 3 parts)"), m0)
        assertTrue(m0.contains("Press Resume") && !m0.contains("will resume"), m0)                      // manual-only wording (#4)
        val frozen = c.status(ses.id)!!.parts
        assertEquals(600, sheet.rowsHeld(Community.sessionKey(ses.id)))                               // the server has more than the app knows
        assertTrue(c.upload(ses.id, day, emptySet(), 6, sheet::post).startsWith("Uploaded: 700 of 700"))
        assertEquals(frozen[1], sheet.bodies[2])                                                       // resent byte for byte, answered "already accepted"
        assertEquals(3, sheet.batches.size); assertEquals(700, sheet.batches.values.sum())             // nothing counted twice
    }

    @Test fun aLostReplyAfterAcceptanceIsNeverReplacedByAChangedUpload() {
        val st = SqlStore(testDriver())
        val ses = session(); st.insertSession(ses); st.insertObservation(obs(37.97, -122.03, ses.id))
        val c = ready(st); c.update(c.settings.copy(shareRadioModel = true))
        val sheet = FakeSheet().apply { lostReplies += 1 }                                            // the only part is stored, the reply is lost
        val m0 = c.upload(ses.id, day, emptySet(), 5, sheet::post)
        assertTrue(m0.startsWith("Upload failed") && m0.contains("Press Resume"), m0)
        val rec = c.status(ses.id)!!
        assertEquals(ContributionStatus.FAILED, rec.status); assertTrue(rec.acked.isEmpty())          // no acknowledgement here…
        val key = Community.sessionKey(ses.id)
        assertEquals(1, sheet.rowsHeld(key))                                                           // …but the server accepted it
        st.saveContribution(rec.copy(status = ContributionStatus.UPLOADING))                           // as left by an interrupted attempt
        c.update(c.settings.copy(shareRadioModel = false))                                             // the user stops sharing the radio model
        val calls = sheet.calls
        val m1 = c.upload(ses.id, day, emptySet(), 6, sheet::post)
        assertTrue(m1.startsWith("Not resumed") && m1.contains("cannot tell") && m1.contains("Withdraw"), m1)
        assertEquals(calls, sheet.calls)                                                               // no rebuilt upload, under any identity
        val blocked = c.status(ses.id)!!
        assertEquals(ContributionStatus.FAILED, blocked.status)                                        // shown as failed, so it can be withdrawn
        assertEquals(rec.partsJson, blocked.partsJson); assertEquals(rec.deleteToken, blocked.deleteToken)
        assertTrue(c.canWithdraw(blocked))
        // withdrawal with the original token removes what the server kept
        val w = c.withdraw(ses.id, 7, sheet::post)
        assertTrue(w.startsWith("Withdrawn: 1 rows removed"), w)
        assertEquals(0, sheet.rowsHeld(key)); assertTrue(key in sheet.withdrawn)
        assertTrue(c.upload(ses.id, day, emptySet(), 8, sheet::post).contains("withdrawn"))
        assertEquals(calls + 1, sheet.calls)                                                           // only the withdrawal was sent
    }

    @Test fun uploadsGoOnlyToTheSelectedEndpointAfterZonesAreConfirmed() {
        val st = SqlStore(testDriver())
        val ses = session(); st.insertSession(ses); st.insertObservation(obs(37.97, -122.03, ses.id))
        val c = Contributions(st, "t")
        val urls = ArrayList<String>()
        assertTrue(c.upload(ses.id, day, emptySet(), 5) { u, _ -> urls += u; "{}" }.contains("privacy zones"))
        assertTrue(urls.isEmpty())
        c.update(c.settings.copy(zones = listOf(zone), zonesConfirmed = true))
        val sheet = FakeSheet()
        c.upload(ses.id, day, emptySet(), 6) { u, b -> urls += u; sheet.post(u, b) }
        assertEquals(listOf(worker), urls.distinct())
        c.update(c.settings.copy(destination = Destination.OFF))
        urls.clear()
        assertTrue(c.upload(ses.id, day, emptySet(), 7) { u, _ -> urls += u; "{}" }.contains("turned off")); assertTrue(urls.isEmpty())
    }

    @Test fun communityMapCacheAndSinceVersionBelongToTheEndpointThatServedThem() {
        val st = SqlStore(testDriver())
        val c = Contributions(st, "t")
        val body = """{"ok":true,"version":"v7","cells":[{"lat":37.9,"lon":-122,"preset":"LONG_FAST","protocol":"meshtastic","snr_median":-4.5,"n":7,"contributors":2,"pending_review":0}]}"""
        assertEquals(1, c.refreshMap("a", "u?x", 1000, force = false, maxAgeMs = 3_600_000) { body }.cells.size)
        c.update(c.settings.copy(destination = Destination.CUSTOM, customEndpoint = "https://example.org/exec"))
        assertTrue(c.cachedMap("a").cells.isEmpty())                                                   // the other endpoint's squares are not shown
        var asked = ""
        val other = c.refreshMap("a", "u?x", 2000, force = false, maxAgeMs = 3_600_000) { u -> asked = u; """{"ok":true,"version":"x1","cells":[]}""" }
        assertEquals("u?x", asked); assertTrue(other.cells.isEmpty())                                  // no `since` from the other endpoint, fetched despite a fresh cache
        c.update(c.settings.copy(destination = Destination.COMMUNITY))
        assertEquals(1, c.cachedMap("a").cells.size)
        c.update(c.settings.copy(destination = Destination.OFF))
        assertTrue(c.cachedMap("a").cells.isEmpty())
    }

    @Test fun localMapStaysUsableWhenTheCommunityIsEmptyOfflineOrFailing() {
        val c = Contributions(SqlStore(testDriver()), "t")
        val off = c.refreshMap("a", "u?x", 1000, force = false, maxAgeMs = 3_600_000) { throw RuntimeException("offline") }
        assertTrue(off.cells.isEmpty()); assertTrue(off.message!!.contains("not refreshed"))
        val empty = c.refreshMap("a", "u?x", 2000, force = true, maxAgeMs = 3_600_000) { """{"ok":true,"version":"v1","cells":[]}""" }
        assertTrue(empty.cells.isEmpty()); assertNull(empty.message)
        val bad = c.refreshMap("a", "u?x", 3000, force = true, maxAgeMs = 3_600_000) { "<html>blocked</html>" }
        assertTrue(bad.cells.isEmpty()); assertTrue(bad.message!!.contains("unexpected"))
    }

    @Test fun offlineModeMakesNoCommunityRequestsAndKeepsSavedSquares() {
        val st = SqlStore(testDriver())
        val c = ready(st)
        val body = """{"ok":true,"version":"v7","cells":[{"lat":37.9,"lon":-122,"preset":"LONG_FAST","protocol":"meshtastic","snr_median":-4.5,"n":7,"contributors":2,"pending_review":0}]}"""
        c.refreshMap("a", "u?x", 1000, force = true, maxAgeMs = 3_600_000) { body }
        assertFalse(c.offline)
        c.offline = true
        assertTrue(Contributions(st, "t").offline)                                                     // remembered across restarts
        val requests = ArrayList<String>()
        val m = c.refreshMap("a", "u?x", 9_000_000, force = true, maxAgeMs = 3_600_000) { u -> requests += u; body }
        assertEquals(1, m.cells.size); assertTrue(m.message!!.contains("Offline mode"))               // saved squares still shown
        assertTrue(c.refreshMap("b", "u?y", 9_000_000, force = true, maxAgeMs = 0) { u -> requests += u; body }.cells.isEmpty())
        val ses = session(); st.insertSession(ses); st.insertObservation(obs(37.97, -122.03, ses.id))
        assertTrue(c.upload(ses.id, day, emptySet(), 5) { u, _ -> requests += u; "{}" }.contains("Offline mode"))
        assertTrue(c.withdraw(ses.id, 6) { u, _ -> requests += u; "{}" }.let { it.contains("Offline mode") || it == "Nothing was uploaded" })
        assertTrue(requests.isEmpty())
        assertNull(c.status(ses.id))                                                                    // no record created while offline
        c.offline = false
        assertTrue(c.upload(ses.id, day, emptySet(), 7, FakeSheet()::post).startsWith("Uploaded"))
    }

    @Test fun oddityReportsAreOnlySentWhereTheBackendSupportsThem() {
        val c = Contributions(SqlStore(testDriver()), "t")
        var posts = 0
        assertTrue(c.reportOddity("x", 1.0, 2.0, "2026-11-27") { _, _ -> posts++; "{}" }.contains("not offered"))
        assertEquals(0, posts)
        c.update(c.settings.copy(destination = Destination.CUSTOM, customEndpoint = "https://example.org/exec"))
        assertEquals("Report sent", c.reportOddity("x", 1.0, 2.0, "2026-11-27") { _, _ -> posts++; """{"ok":true}""" }); assertEquals(1, posts)
    }

    @Test fun communityMapIsCachedAndNotDownloadedAgainWhenUnchanged() {
        val st = SqlStore(testDriver())
        val c = Contributions(st, "t")
        var gets = 0
        val first = """{"ok":true,"version":"v1","cells":[{"lat":37.9,"lon":-122,"preset":"LONG_FAST","protocol":"meshtastic","snr_median":-4.5,"n":7,"contributors":2,"pending_review":1}]}"""
        val m = c.refreshMap("a", "u?x", 1000, force = false, maxAgeMs = 3_600_000) { gets++; first }
        assertEquals(1, m.cells.size); assertEquals(1, m.cells[0].pendingReview)
        c.refreshMap("a", "u?x", 2000, force = false, maxAgeMs = 3_600_000) { gets++; first }
        assertEquals(1, gets)                                                                       // fresh cache: no request
        var asked = ""
        val again = c.refreshMap("a", "u?x", 3000, force = true, maxAgeMs = 3_600_000) { u -> gets++; asked = u; """{"ok":true,"unchanged":true,"version":"v1"}""" }
        assertTrue(asked.endsWith("&since=v1")); assertEquals(1, again.cells.size); assertEquals(3000L, again.fetchedMs)
        val down = c.refreshMap("a", "u?x", 4000, force = true, maxAgeMs = 3_600_000) { throw RuntimeException("offline") }
        assertEquals(1, down.cells.size); assertTrue(down.message!!.contains("not refreshed"))           // outage: cached data stays
    }
}

/** The community script (tools/community/Code.gs, cellOf_) recomputes squares and refuses rows that do not match; these
 *  values are asserted in tools/community/test.js too, so the two implementations cannot drift apart silently. */
class GridCompatTest {
    private fun id(lat: Double, lon: Double): String {
        val k = meshsurvey.core.map.Grid(Community.CELL_M).key(lat, lon)
        return "c" + (k shr 32).toInt() + "_" + k.toInt()
    }
    @kotlin.test.Test fun communitySquaresMatchTheSheetScript() {
        kotlin.test.assertEquals("c115172_-291799", id(37.97, -122.03))
        kotlin.test.assertEquals("c-102733_380827", id(-33.8688, 151.2093))
        kotlin.test.assertEquals("c156211_-227", id(51.5, -0.12))
    }
}
