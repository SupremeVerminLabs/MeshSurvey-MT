package meshsurvey.core.toolkit

import meshsurvey.core.toolkit.ToolCatalog.Context
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolCatalogTest {
    private val none = Context(liveRadios = 0, sameProtocolPair = false, gpsUsable = false, experimentalTx = false, rxOnly = true)
    private fun tool(id: String) = ToolCatalog.tools.first { it.id == id }

    @Test fun everyGroupHasAToolAndIdsAreUnique() {
        ToolCatalog.Group.entries.forEach { g -> assertTrue(ToolCatalog.tools.any { it.group == g }, g.label) }
        assertEquals(ToolCatalog.tools.size, ToolCatalog.tools.map { it.id }.toSet().size)
    }

    @Test fun missingNeedsSayTheStepThatFixesThem() {
        assertEquals("Connect a radio in Radios", ToolCatalog.missing(tool("pings"), none))
        val one = none.copy(liveRadios = 1)
        assertEquals("RX only is on: turn it off to allow sending", ToolCatalog.missing(tool("pings"), one))
        assertEquals("Turn on experimental transmit in Lab", ToolCatalog.missing(tool("pings"), one.copy(rxOnly = false)))
        assertNull(ToolCatalog.missing(tool("pings"), one.copy(rxOnly = false, experimentalTx = true)))
        assertEquals("Connect a second radio of the same kind in Radios", ToolCatalog.missing(tool("compare"), one))
        assertEquals("Connect two radios of the same kind (two MeshCore or two Meshtastic)", ToolCatalog.missing(tool("compare"), one.copy(liveRadios = 2)))
        assertNull(ToolCatalog.missing(tool("prediction"), none))   // offline tools never wait on a radio
    }

    @Test fun searchFindsByNameKeywordAndGroup() {
        assertEquals(listOf("compare", "before-after", "antenna-aim", "link-plan", "ridge-finder", "deployments"), ToolCatalog.search("antenna").map { it.id })   // Ridge Finder has an antenna alignment layer
        assertEquals(listOf("pings"), ToolCatalog.search("TRACE route").map { it.id }.filter { it == "pings" })
        assertTrue(ToolCatalog.search("plan").map { it.id }.containsAll(listOf("prediction", "link-plan")))
        assertEquals(ToolCatalog.tools, ToolCatalog.search("  "))
    }

    @Test fun pinnedThenRecentEachOnce() {
        val recent = ToolCatalog.touch(ToolCatalog.touch(listOf("lab"), "live"), "lab")
        assertEquals(listOf("lab", "live"), recent)
        assertEquals(listOf("compare", "lab", "live"), ToolCatalog.quick(listOf("compare"), recent).map { it.id })
        assertEquals(listOf("lab"), ToolCatalog.parseIds("lab, gone,"))
    }

    @Test fun favouritesKeepTheUsersOrderElseSuggest() {
        val (sugg, own) = ToolCatalog.favourites(emptyList())
        kotlin.test.assertFalse(own)
        kotlin.test.assertEquals(ToolCatalog.DEFAULT_FAVOURITES, sugg.map { it.id })
        val (mine, own2) = ToolCatalog.favourites(listOf("rf-calc", "gone", "chat", "rf-calc"))
        kotlin.test.assertTrue(own2)
        kotlin.test.assertEquals(listOf("rf-calc", "chat"), mine.map { it.id })
        kotlin.test.assertEquals(3, ToolCatalog.favourites(ToolCatalog.tools.map { it.id }, limit = 3).first.size)
    }

    @Test fun eachGroupLeadsWithWhatNewUsersReachForFirst() {
        fun first(g: ToolCatalog.Group) = ToolCatalog.tools.first { it.group == g }.id
        assertEquals("readiness", first(ToolCatalog.Group.SURVEY))
        assertEquals("compare", first(ToolCatalog.Group.COMPARE))
        assertEquals("offline-maps", first(ToolCatalog.Group.PLAN))
        assertEquals("topology", first(ToolCatalog.Group.DIAGNOSE))        // Repeater web, with the Network view
        assertTrue("topology" in ToolCatalog.DEFAULT_FAVOURITES)
        assertEquals("lab", ToolCatalog.tools.last().id)            // experiments last
        // the suggested favourites all work with one radio, or none
        ToolCatalog.DEFAULT_FAVOURITES.forEach { id -> assertTrue(ToolCatalog.Need.TWO_RADIOS_SAME_PROTOCOL !in tool(id).needs, id) }
    }

    @Test fun everyToolIdIsUnique() {
        kotlin.test.assertEquals(ToolCatalog.tools.size, ToolCatalog.tools.map { it.id }.toSet().size)
    }
}
