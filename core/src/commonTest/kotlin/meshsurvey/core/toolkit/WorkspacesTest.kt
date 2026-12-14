package meshsurvey.core.toolkit

import meshsurvey.core.map.MapStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkspacesTest {
    @Test fun ownWorkspacesSurviveARoundTrip() {
        val own = listOf(Workspaces.Workspace("w1", "Hill | day", "MONITOR", true, 0.5f, MapStyle.EVIDENCE, false))
        val back = Workspaces.decode(Workspaces.encode(own))
        assertEquals(1, back.size)
        assertEquals(own.single().copy(name = "Hill   day"), back.single())
    }

    @Test fun brokenLinesAreSkippedAndShareIsClamped() {
        val back = Workspaces.decode("bad line\nw2|Ok|MAP|1|9.0|AGE|1\nw3|X|MAP|1|0.5|NOPE|1")
        assertEquals(listOf("Ok"), back.map { it.name })
        assertEquals(0.75f, back.single().splitFrac)
    }

    @Test fun saveReplacesBySameNameAndKeepsAtMostSix() {
        var own = emptyList<Workspaces.Workspace>()
        repeat(8) { i -> own = Workspaces.save(own, Workspaces.Workspace(Workspaces.nextId(own), "W$i", "MAP", false)) }
        assertEquals(Workspaces.MAX_OWN, own.size)
        assertEquals("W7", own.last().name)
        own = Workspaces.save(own, Workspaces.Workspace("x", "w7", "HISTORY", false))
        assertEquals(Workspaces.MAX_OWN, own.size)
        assertEquals("HISTORY", own.last().tab)
    }
}
