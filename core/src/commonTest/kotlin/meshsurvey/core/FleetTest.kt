package meshsurvey.core

import meshsurvey.core.admin.RemoteField
import meshsurvey.core.fleet.ConfigBackups
import meshsurvey.core.fleet.Fleet
import meshsurvey.core.proto.DeviceMetricsInfo
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.NodeRecord
import meshsurvey.core.proto.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FleetTest {
    private val now = 1_800_000_000L
    private fun node(num: Long, role: Int?, ageS: Long?, batt: Int? = null, ch: Float? = null, snr: Float? = 5f, hops: Int? = 0, mqtt: Boolean = false) =
        NodeRecord(num, null, "N$num", null, null, role, null, null, ageS?.let { now - it }, snr, hops, mqtt,
            if (batt != null || ch != null) DeviceMetricsInfo(batt, 3.9f, ch, 1f) else null)

    @Test fun verdictsFromWhatWasHeard() {
        assertEquals(Fleet.Health.OK, Fleet.row(node(1, 2, 300, batt = 80, ch = 10f), now).health)
        assertEquals(Fleet.Health.PROBLEM, Fleet.row(node(2, 2, 7 * 3600), now).health)            // silent
        assertEquals(Fleet.Health.PROBLEM, Fleet.row(node(3, 2, 60, batt = 9), now).health)        // low battery
        assertEquals(Fleet.Health.PROBLEM, Fleet.row(node(4, 2, 60, ch = 45f), now).health)       // busy channel
        assertEquals(Fleet.Health.WATCH, Fleet.row(node(5, 2, 3 * 3600), now).health)              // quiet
        assertEquals(Fleet.Health.WATCH, Fleet.row(node(6, 2, 60, batt = 30), now).health)
        assertEquals(Fleet.Health.UNKNOWN, Fleet.row(node(7, 2, null), now).health)
        // 101 means external power, never "low battery"; MQTT nodes are labelled, not judged on signal
        assertEquals(Fleet.Health.OK, Fleet.row(node(8, 2, 60, batt = 101), now).health)
        val m = Fleet.row(node(9, 2, 60, snr = -15f, mqtt = true), now)
        assertTrue(Fleet.Flag.INTERNET in m.flags && Fleet.Flag.WEAK !in m.flags)
    }

    @Test fun rowsSortProblemsFirstAndFilterInfrastructure() {
        val nodes = listOf(node(1, 0, 60), node(2, 2, 60), node(3, 4, 8 * 3600), node(4, 11, 3 * 3600), node(99, 2, 10))
        val rows = Fleet.rows(nodes, now, onlyInfrastructure = true, myNum = 99)
        assertEquals(listOf(3L, 4L, 2L), rows.map { it.num })
        val s = Fleet.summary(rows)
        assertEquals(3, s.total); assertEquals(1, s.problems); assertEquals(1, s.watch); assertEquals(1, s.ok); assertEquals(1, s.heardLastHour)
        assertEquals(4, Fleet.rows(nodes, now, onlyInfrastructure = false, myNum = 99).size)
        assertEquals(8, Fleet.rows(Fleet.demoNodes(now), now, false).size)
    }

    private fun lora(preset: Long, hop: Long, power: Long) =
        ProtoWriter().bool(1, true).varint(2, preset).varint(8, hop).bool(9, true).varint(10, power).toByteArray()
    private fun device(role: Long) = ProtoWriter().varint(1, role).toByteArray()

    @Test fun backupRoundTripsAndKeepsOnlyKnownSettings() {
        val sections = mapOf(MeshProto.CONFIG_LORA to lora(0, 3, 20), MeshProto.CONFIG_DEVICE to device(2))
        val b = assertNotNull(ConfigBackups.take(0x1234, sections, 1000, "before; the =storm|", "2.6.11"))
        assertEquals(3L, b.values[RemoteField.HOP_LIMIT]); assertEquals(2L, b.values[RemoteField.ROLE])
        assertNull(b.values[RemoteField.POSITION_S])                       // position section was not read
        val back = ConfigBackups.decode(ConfigBackups.encode(listOf(b)))
        assertEquals(listOf(b), back)
        assertTrue(';' !in back[0].label && '=' !in back[0].label)
        assertNull(ConfigBackups.take(1, emptyMap(), 0, "x"))
        assertEquals(emptyList(), ConfigBackups.decode("garbage\n1;2;3"))
        // never more than MAX kept
        var list = emptyList<ConfigBackups.Backup>()
        repeat(ConfigBackups.MAX + 5) { list = ConfigBackups.add(list, b.copy(takenMs = it.toLong())) }
        assertEquals(ConfigBackups.MAX, list.size); assertEquals(5L, list.first().takenMs)
    }

    @Test fun compareAndRestorePlan() {
        val then = mapOf(MeshProto.CONFIG_LORA to lora(0, 3, 20), MeshProto.CONFIG_DEVICE to device(2))
        val backup = ConfigBackups.take(7, then, 0, "good")!!
        val nowSections = mapOf(MeshProto.CONFIG_LORA to lora(0, 5, 20))   // hop limit changed, device not read
        val rows = ConfigBackups.diff(backup.values, ConfigBackups.current(nowSections))
        assertEquals(listOf(RemoteField.HOP_LIMIT), rows.filter { it.differs }.map { it.field })
        assertEquals("not read", rows.first { it.field == RemoteField.ROLE }.rightText())
        val plan = ConfigBackups.restorePlan(backup, nowSections)
        assertEquals(1, plan.edits.size)
        assertEquals(5L, plan.edits[0].from); assertEquals(3L, plan.edits[0].to)
        assertEquals(listOf(RemoteField.ROLE, RemoteField.REBROADCAST, RemoteField.NODE_INFO_S), plan.skipped.map { it.first })
        // a saved value the app does not offer is skipped, not sent
        val odd = backup.copy(values = mapOf(RemoteField.TX_POWER to 13L))
        assertEquals(RemoteField.TX_POWER, ConfigBackups.restorePlan(odd, nowSections).skipped.single().first)
        // the plan passes the normal pre-send check
        assertNull(meshsurvey.core.admin.RemoteConfig.check(plan.edits, nowSections))
    }
}
