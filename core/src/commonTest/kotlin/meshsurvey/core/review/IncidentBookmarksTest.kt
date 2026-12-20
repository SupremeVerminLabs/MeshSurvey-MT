package meshsurvey.core.review

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IncidentBookmarksTest {
    private val now = 1_800_000_123_456L

    private fun sample() = IncidentBookmarks.make(1, now, now - 3_600_000L + 17_000, 4242L, mapOf("protocol" to "meshtastic", "preset" to "LONG_FAST"),
        "  Both dropped by the water tower  ", 512, listOf("s1", "s2", "s1"), listOf("|1|meshtastic"))

    @Test fun aBookmarkIsOneMinuteAndPointsAtSessionsWithoutCopyingThem() {
        val b = sample()
        assertEquals(60_000L, b.toMs - b.fromMs)
        assertEquals(0L, b.fromMs % 60_000L)
        assertEquals(listOf("s1", "s2"), b.sessions)
        assertEquals("Both dropped by the water tower", b.note)
    }

    @Test fun roundTripsAndIgnoresUnknownFieldsAndDamage() {
        val list = IncidentBookmarks.add(emptyList(), sample())
        assertEquals(list, IncidentBookmarks.decode(IncidentBookmarks.encode(list)))
        val newer = IncidentBookmarks.encode(list).replace("\"note\"", "\"future_field\":{\"x\":1},\"note\"")
        assertEquals(list, IncidentBookmarks.decode(newer))
        assertTrue(IncidentBookmarks.decode("{not json").isEmpty())
        assertTrue(IncidentBookmarks.decode(null).isEmpty())
    }

    @Test fun replayExplainsADeletedRecordingAndKeepsTheNote() {
        val b = sample()
        assertEquals(IncidentBookmarks.Replay.Available, IncidentBookmarks.replay(b, setOf("s1", "s2", "s9")))
        assertEquals(IncidentBookmarks.Replay.Partial(1), IncidentBookmarks.replay(b, setOf("s2")))
        val gone = IncidentBookmarks.replay(b, emptySet())
        assertTrue(gone is IncidentBookmarks.Replay.Unavailable && "deleted" in gone.why && "note is kept" in gone.why)
    }

    @Test fun buildNoteOnlyWhenTheBuildChanged() {
        assertNull(IncidentBookmarks.buildNote(sample(), 512))
        assertEquals(true, IncidentBookmarks.buildNote(sample(), 560)?.startsWith("Saved in build 512; this is build 560."))
    }
}
