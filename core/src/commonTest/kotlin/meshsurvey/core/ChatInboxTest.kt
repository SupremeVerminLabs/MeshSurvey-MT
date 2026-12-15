package meshsurvey.core

import meshsurvey.core.chat.ChatChannel
import meshsurvey.core.chat.ChatInbox
import meshsurvey.core.chat.ChatMessage
import meshsurvey.core.chat.ChatState
import meshsurvey.core.radio.MeshProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChatInboxTest {
    private fun msg(id: Long, ms: Long, ch: Int, peer: Long? = null, text: String = "m$id") =
        ChatMessage(id, ms, ch, peer, 7L, "Seven", text, false, null, null, null, null, null, null)

    @Test fun channelsComeFirstInSlotOrderThenDirectConversationsNewestFirst() {
        val st = ChatState(MeshProtocol.MESHTASTIC, listOf(ChatChannel(0, ""), ChatChannel(2, "Trailhead"), ChatChannel(1, "Ops")),
            listOf(msg(1, 100, 0), msg(2, 200, 0, peer = 11), msg(3, 300, 1), msg(4, 400, 0, peer = 22), msg(5, 500, 0, peer = 11)),
            mapOf(1 to 3))
        val e = ChatInbox.entries(st)
        assertEquals(listOf("ch:0", "ch:2", "ch:1", "dm:11", "dm:22"), e.map { it.key })
        assertEquals("Primary", e[0].label)
        assertEquals(3, e.first { it.key == "ch:1" }.unread)
        assertEquals(0, e.first { it.key == "ch:2" }.count)                     // a quiet channel is still listed
        assertNull(e.first { it.key == "ch:2" }.last)
        assertEquals(listOf(2L, 5L), ChatInbox.messages(st, e.first { it.key == "dm:11" }).map { it.id })
        assertEquals(listOf(1L), ChatInbox.messages(st, e[0]).map { it.id })   // direct messages stay out of the channel
    }

    @Test fun aNewDirectConversationIsFoundBeforeItHasMessages() {
        val st = ChatState(MeshProtocol.MESHTASTIC, listOf(ChatChannel(0, "")), emptyList(), emptyMap())
        val e = ChatInbox.find(st, ChatInbox.directKey(99))!!
        assertEquals(99L, e.peer); assertEquals(0, e.count)
        assertNull(ChatInbox.find(st, "ch:5"))
        assertNull(ChatInbox.find(st, null))
    }
}
