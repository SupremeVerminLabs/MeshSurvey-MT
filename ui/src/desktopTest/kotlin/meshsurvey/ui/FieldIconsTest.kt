package meshsurvey.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.VectorGroup
import meshsurvey.core.toolkit.ToolCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FieldIconsTest {
    @Test fun completeAndDisjointIconSets() {
        val tools = ToolCatalog.tools.map { it.id }.toSet()
        val nav = setOf("dashboard", "radios", "map-live", "tools", "settings") + FieldIcons.LOGO
        val controls = setOf("map-layers", "map-filter", "map-center", "map-follow", "map-hold", "map-fit", "map-legend", "map-north", "workspace", "divider", "chevron", "close", "search", "favorite", "check", "warning", "offline", "rx", "tx", "missed", "idle", "stop", "zoom-in", "zoom-out")
        assertTrue(tools.intersect(nav).isEmpty())
        assertEquals(tools + nav, FieldIconData.paths.keys)
        assertEquals(controls, FieldControlData.paths.keys)
        assertTrue(FieldIconData.paths.keys.intersect(controls).isEmpty())
        assertEquals(tools + nav + controls, FieldIcons.ids)
    }

    @Test fun everyScreenHasAnIcon() {
        assertEquals("dashboard", FieldIcons.forTab(Tab.HOME))
        assertEquals("radios", FieldIcons.forTab(Tab.SETUP))
        for (t in Tab.entries) {
            val id = assertNotNull(FieldIcons.forTab(t))
            assertTrue(id in FieldIcons.ids, "$t -> $id")
        }
    }

    @Test fun everyIconBuildsWithStrokedOutlineAndFilledDots() {
        for (id in FieldIcons.ids) {
            val v = assertNotNull(FieldIcons.vector(id), id)
            assertEquals(24f, v.viewportWidth); assertEquals(24f, v.viewportHeight)
            val paths = (v.root.single() as VectorGroup).filterIsInstance<VectorPath>()
            assertTrue(paths.first().pathData.size > 2, "$id outline is empty")
            assertEquals(2f, paths.first().strokeLineWidth, id)
            assertEquals(null, paths.first().fill, id)
            paths.drop(1).forEach { assertNotNull(it.fill, "$id dots") }
        }
        assertNotNull(FieldIcons.logoTile(Color.Black, Color.Green))
    }
}
