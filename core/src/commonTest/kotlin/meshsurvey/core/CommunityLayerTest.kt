package meshsurvey.core

import meshsurvey.core.community.CommunityLayer
import meshsurvey.core.community.Destination
import meshsurvey.core.community.ShareSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommunityLayerTest {
    private val community = ShareSettings()

    @Test fun onByDefaultForTheCommunityServer() {
        assertEquals(Destination.COMMUNITY, community.destination)
        assertTrue(CommunityLayer.startsOn(null, community))
        // Still on when the download switch is off: the legend then says why nothing shows.
        assertTrue(CommunityLayer.startsOn(null, community.copy(downloadMap = false)))
    }

    @Test fun theUsersChoiceIsRemembered() {
        assertFalse(CommunityLayer.startsOn(CommunityLayer.saved(false), community))
        assertTrue(CommunityLayer.startsOn(CommunityLayer.saved(true), community))
        assertTrue(CommunityLayer.startsOn("1", community.copy(destination = Destination.CUSTOM, customEndpoint = "https://example.org")))
    }

    @Test fun otherServersAndOffStartOff() {
        assertFalse(CommunityLayer.startsOn(null, community.copy(destination = Destination.OFF)))
        assertFalse(CommunityLayer.startsOn("1", community.copy(destination = Destination.OFF)))
        assertFalse(CommunityLayer.startsOn(null, community.copy(destination = Destination.CUSTOM, customEndpoint = "https://example.org")))
        assertFalse(CommunityLayer.startsOn(null, community.copy(destination = Destination.DEFAULT)))
    }

    @Test fun legendExplainsWhenNothingCanDownload() {
        assertNull(CommunityLayer.blockedNote(community))
        assertNotNull(CommunityLayer.blockedNote(community.copy(downloadMap = false)))
        assertNotNull(CommunityLayer.blockedNote(community.copy(destination = Destination.OFF)))
    }
}
