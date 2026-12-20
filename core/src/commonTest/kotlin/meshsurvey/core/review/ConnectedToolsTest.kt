package meshsurvey.core.review

import meshsurvey.core.review.ReceiverStatus.Kind
import meshsurvey.core.tools.LocalSearch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ConnectedToolsTest {
    private val now = 1_800_000_000_000L

    @Test fun aConnectedButSilentLinkNeverLooksLikeRecentReception() {
        val receiving = ReceiverStatus.of(ready = true, connecting = false, linkSilent = false, paused = false, lastValidRxMs = now - 12_000, nowMs = now)
        val quiet = ReceiverStatus.of(ready = true, connecting = false, linkSilent = false, paused = false, lastValidRxMs = now - 4 * 60_000, nowMs = now)
        val stalled = ReceiverStatus.of(ready = true, connecting = false, linkSilent = true, paused = false, lastValidRxMs = now - 12_000, nowMs = now)
        val paused = ReceiverStatus.of(ready = true, connecting = false, linkSilent = false, paused = true, lastValidRxMs = now - 12_000, nowMs = now)
        assertEquals(Kind.RECEIVING, receiving.kind); assertEquals("Receiving: last valid packet 12 s ago", receiving.headline)
        assertEquals(Kind.CONNECTED_QUIET, quiet.kind); assertEquals("Connected, nothing heard for 4 min", quiet.headline)
        assertEquals(Kind.LINK_SILENT, stalled.kind)
        assertEquals(Kind.PAUSED, paused.kind)
        assertEquals(4, setOf(receiving.headline, quiet.headline, stalled.headline, paused.headline).size)
        assertNotEquals(receiving.kind.label, quiet.kind.label)
        assertEquals(Kind.OFF, ReceiverStatus.of(false, false, false, false, null, now).kind)
        assertEquals(Kind.CONNECTING, ReceiverStatus.of(false, true, false, false, null, now).kind)
    }

    @Test fun searchFindsTheExactRecordByAnyNameItHas() {
        val items = listOf(
            LocalSearch.Item(LocalSearch.Kind.NODE, "mt:!0a1b2c3d", "Hilltop Relay", listOf("!0a1b2c3d", "HLT")),
            LocalSearch.Item(LocalSearch.Kind.ALIAS, "mt:!0a1b2c3d", "Water tower", listOf("Hilltop Relay")),
            LocalSearch.Item(LocalSearch.Kind.SITE, "site:7", "Ridge north", listOf("candidate", "Ridge north")),
            LocalSearch.Item(LocalSearch.Kind.EQUIPMENT, "profile:3", "Truck roof", listOf("5.8 dBi", "LMR-240")),
            LocalSearch.Item(LocalSearch.Kind.DAY, "day:2026-12-02", "2 Dec · Georgetown", listOf("Georgetown", "Bottle Hill")),
            LocalSearch.Item(LocalSearch.Kind.BOOKMARK, "bookmark:1", "Both dropped", listOf("water tower dip")),
        )
        val tower = LocalSearch.search(items, "water tow")
        assertEquals(listOf(LocalSearch.Kind.ALIAS, LocalSearch.Kind.BOOKMARK), tower.map { it.item.kind })
        assertEquals("mt:!0a1b2c3d", tower.first().item.id)
        assertEquals("site:7", LocalSearch.search(items, "ridge").single().item.id)
        assertEquals("mt:!0a1b2c3d", LocalSearch.search(items, "!0a1b").first().item.id)
        assertEquals("profile:3", LocalSearch.search(items, "lmr").single().item.id)
        assertEquals("day:2026-12-02", LocalSearch.search(items, "bottle").single().item.id)
        assertTrue(LocalSearch.search(items, "").isEmpty())
        assertTrue(LocalSearch.search(items, "nothing like this").isEmpty())
    }
}
