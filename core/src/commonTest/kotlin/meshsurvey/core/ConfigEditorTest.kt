package meshsurvey.core

import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.preset.ConfigEdit
import meshsurvey.core.preset.ConfigEditor
import meshsurvey.core.preset.ConfigWriteStatus
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.all
import meshsurvey.core.proto.f
import meshsurvey.core.radio.RadioState
import meshsurvey.core.sim.SimWorld
import meshsurvey.core.sim.SimulatedLink
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.ManualClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigEditorTest {
    private class Rig(val engine: SurveyEngine, val link: SimulatedLink, val clock: ManualClock) {
        val ed get() = engine.configEditor
        fun run(s: Int) = repeat(s) { clock.advance(1000); engine.tick() }
    }

    private fun setup(store: SqlStore = SqlStore(testDriver())): Rig {
        val clock = ManualClock()
        val world = SimWorld(seed = 5)
        val link = SimulatedLink(world, clock, { world.centerLat to world.centerLon })
        val engine = SurveyEngine(store, clock)
        engine.connect(link)
        repeat(3) { clock.advance(1000); engine.tick() }
        assertEquals(RadioState.READY, engine.radio.state)
        return Rig(engine, link, clock)
    }

    @Test fun deviceAndPositionSectionsAreCapturedExactly() {
        val r = setup()
        assertTrue(r.link.deviceRaw.contentEquals(r.engine.radio.info.deviceRaw!!))
        assertTrue(r.link.positionRaw.contentEquals(r.engine.radio.info.positionRaw!!))
    }

    @Test fun planningSendsNothingAndListsChanges() {
        val r = setup()
        val p = r.ed.plan(ConfigEdit(role = 1, hopLimit = 4, positionBroadcastSecs = 1800))
        assertTrue(p.canApply, p.blockers.toString())
        assertEquals(setOf(MeshProto.CONFIG_LORA, MeshProto.CONFIG_DEVICE, MeshProto.CONFIG_POSITION), p.sections.keys)
        assertTrue(p.changes.any { it.contains("CLIENT → CLIENT_MUTE") })
        assertTrue(p.warnings.any { it.contains("saved first") })
        assertEquals(0, r.link.adminMessagesReceived)
        assertFalse(r.ed.plan(ConfigEdit()).canApply)                       // nothing to change
        assertFalse(r.ed.plan(ConfigEdit(txPowerDbm = 31)).canApply)        // above the US 30 dBm limit
        assertFalse(r.ed.plan(ConfigEdit(role = 4)).canApply)               // REPEATER not offered
        assertFalse(r.ed.plan(ConfigEdit(region = 99)).canApply)            // unknown region
    }

    @Test fun editIsOneTransactionKeepsOtherFieldsAndIsConfirmed() {
        val r = setup()
        val loraBefore = r.link.loraRaw.copyOf(); val devBefore = r.link.deviceRaw.copyOf()
        assertNull(r.ed.apply(r.ed.plan(ConfigEdit(role = 1, hopLimit = 4, smartPosition = false))))
        assertEquals(ConfigWriteStatus.WRITING, r.ed.write.value!!.status)
        // the current settings were saved first (no save existed)
        val saved = r.ed.savedFor(r.engine.radio.info.myNodeNum)!!
        assertTrue(saved.lora.contentEquals(loraBefore)); assertTrue(saved.device!!.contentEquals(devBefore))
        r.run(6)                                                              // commit → one restart → config re-read
        assertEquals(1, r.link.adminMessagesReceived)                         // one commit, one restart
        assertEquals(ConfigWriteStatus.CONFIRMED, r.ed.write.value!!.status, r.ed.write.value.toString())
        assertEquals(1, Wire.parse(r.link.deviceRaw).f(1)!!.int)
        assertEquals(10_800L, Wire.parse(r.link.deviceRaw).f(7)!!.raw)       // untouched device fields kept
        assertEquals(1L, Wire.parse(r.link.deviceRaw).f(12)!!.raw)
        assertEquals(4, Wire.parse(r.link.loraRaw).f(8)!!.int)
        assertEquals(listOf(0x1234L, 0x5678L), Wire.parse(r.link.loraRaw).all(103).map { it.raw })   // unmodelled LoRa fields kept
        assertNull(Wire.parse(r.link.positionRaw).f(2))                        // smart off = field absent (proto3 default)
        assertEquals(1L, Wire.parse(r.link.positionRaw).f(13)!!.raw)          // gps_mode kept
    }

    @Test fun restoreLastSaveWritesSavedBytesBackExactly() {
        val r = setup()
        val lora0 = r.link.loraRaw.copyOf(); val dev0 = r.link.deviceRaw.copyOf(); val pos0 = r.link.positionRaw.copyOf()
        assertNull(r.ed.save())
        assertNull(r.ed.apply(r.ed.plan(ConfigEdit(role = 8, txPowerDbm = 20, positionBroadcastSecs = 3600))))
        r.run(6)
        assertEquals(ConfigWriteStatus.CONFIRMED, r.ed.write.value!!.status)
        val back = r.ed.planRestore()
        assertTrue(back.canApply, back.blockers.toString())
        assertNull(r.ed.apply(back))
        r.run(6)
        assertEquals(ConfigWriteStatus.CONFIRMED, r.ed.write.value!!.status, r.ed.write.value.toString())
        assertTrue(Wire.sameFields(r.link.loraRaw, lora0)); assertTrue(Wire.sameFields(r.link.deviceRaw, dev0))
        assertTrue(Wire.sameFields(r.link.positionRaw, pos0))
        assertFalse(r.ed.planRestore().canApply)                              // already matches
    }

    @Test fun savedCopyIsPerRadioAndSurvivesRestart() {
        val store = SqlStore(testDriver())
        val r = setup(store)
        assertNull(r.ed.save())
        val node = r.engine.radio.info.myNodeNum!!
        val again = SurveyEngine(store, ManualClock()).configEditor
        assertNotNull(again.savedFor(node))
        assertNull(again.savedFor(node + 1))
        assertEquals(node, ConfigEditor.decode(ConfigEditor.encode(again.savedFor(node)!!))!!.nodeNum)
    }

    @Test fun refusedUnderRxOnlyOrOpenTestPreset() {
        val r = setup()
        r.engine.shared.setRxOnly(true)
        assertTrue(r.ed.plan(ConfigEdit(role = 1)).blockers.any { it.contains("RX-only") })
        r.engine.shared.setRxOnly(false)
        assertNull(r.engine.presets.apply(r.engine.presets.plan(8), autoRestore = false))
        r.run(5)
        assertTrue(r.ed.plan(ConfigEdit(role = 1)).blockers.any { it.contains("test preset") })
    }

    @Test fun staleReviewIsRefused() {
        val r = setup()
        val p = r.ed.plan(ConfigEdit(role = 1))
        assertNull(r.ed.apply(r.ed.plan(ConfigEdit(role = 8))))              // the device section changes after p was reviewed
        r.run(6)
        assertTrue(r.ed.apply(p)!!.contains("changed since"))
    }

    /**
     * Bench B6 on a T-Beam S3 over USB (2026-11-29): the edit confirmed, then "Restore last save" stayed unconfirmed for
     * 180 s and the radio never came back. A port that closes while the radio restarts after a commit reproduces that
     * when the connection does not reconnect (the bench used a single-use connection); with reconnects it is confirmed.
     */
    private fun usbRadioThatDropsOnRestart(reconnect: Boolean): Rig {
        val clock = ManualClock()
        val world = SimWorld(seed = 5)
        val link = SimulatedLink(world, clock, { world.centerLat to world.centerLon }, dropLinkOnRestart = true)
        val engine = SurveyEngine(SqlStore(testDriver()), clock)
        if (reconnect) engine.connect { link } else engine.connect(link)
        repeat(3) { clock.advance(1000); engine.tick() }
        assertEquals(RadioState.READY, engine.radio.state)
        return Rig(engine, link, clock)
    }

    @Test fun portLostDuringRestartWithoutReconnectLeavesTheWriteUnconfirmed() {
        val r = usbRadioThatDropsOnRestart(reconnect = false)
        assertNull(r.ed.save())
        assertNull(r.ed.apply(r.ed.plan(ConfigEdit(hopLimit = 4))))
        r.run(200)
        assertEquals(ConfigWriteStatus.UNCONFIRMED, r.ed.write.value!!.status)
        assertTrue(r.engine.radio.state != RadioState.READY)
    }

    @Test fun editAndRestoreAreConfirmedWhenThePortComesBackAfterTheRestart() {
        val r = usbRadioThatDropsOnRestart(reconnect = true)
        val lora0 = r.link.loraRaw.copyOf()
        assertNull(r.ed.save())
        assertNull(r.ed.apply(r.ed.plan(ConfigEdit(hopLimit = 4))))
        r.run(30)                                                             // restart at 7 s, reconnect 5 s later
        assertEquals(RadioState.READY, r.engine.radio.state)
        assertEquals(ConfigWriteStatus.CONFIRMED, r.ed.write.value!!.status, r.ed.write.value.toString())
        assertEquals(4, r.engine.radio.info.hopLimit)
        assertNull(r.ed.apply(r.ed.planRestore()))
        r.run(30)
        assertEquals(ConfigWriteStatus.CONFIRMED, r.ed.write.value!!.status, r.ed.write.value.toString())
        assertTrue(Wire.sameFields(r.link.loraRaw, lora0))
        assertTrue(Wire.sameFields(r.engine.radio.info.loraRaw!!, lora0))
    }

    @Test fun managedRadioIsRefusedUpFront() {
        val r = setup()
        // a radio whose device config says is_managed (field 9): admin commands would be silently ignored
        val managed = meshsurvey.core.proto.Wire.patchVarints(r.engine.radio.info.deviceRaw!!, mapOf(ConfigEditor.DEVICE_IS_MANAGED to 1L))
        r.engine.radio.onFromRadio(meshsurvey.core.sim.FromRadioEncoder.deviceConfigRaw(managed))
        assertTrue(ConfigEditor.isManaged(r.engine.radio.info))
        assertTrue(r.ed.plan(ConfigEdit(hopLimit = 5)).blockers.any { it.contains("managed mode") })
        assertTrue(r.engine.presets.plan(8).blockers.any { it.contains("managed mode") })
    }
}
