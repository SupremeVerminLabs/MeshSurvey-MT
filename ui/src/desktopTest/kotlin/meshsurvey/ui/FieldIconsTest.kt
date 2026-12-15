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
    @Test fun everyToolHasItsIconAndNoIconIsLeftOver() {
        val toolIds = ToolCatalog.tools.map { it.id }.toSet()
        assertEquals(emptySet(), toolIds - FieldIcons.ids, "tools without an icon")
        assertEquals(setOf(FieldIcons.LOGO), FieldIcons.ids - toolIds, "icons without a tool")
    }

    @Test fun everyScreenButDashboardAndRadiosHasAnIconThatExists() {
        for (t in Tab.entries) {
            val id = FieldIcons.forTab(t)
            if (t == Tab.HOME || t == Tab.SETUP) assertEquals(null, id) else assertTrue(id in FieldIcons.ids, "$t -> $id")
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
