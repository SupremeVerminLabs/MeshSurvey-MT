package meshsurvey.core

import meshsurvey.core.chat.ChatChannel
import meshsurvey.core.chat.ChatMerge
import meshsurvey.core.chat.ChatMessage
import meshsurvey.core.chat.ChatState
import meshsurvey.core.chat.ChatStatus
import meshsurvey.core.radio.MeshCoreAdminProto
import meshsurvey.core.radio.MeshProtocol
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ChatMergeTest {
    private fun msg(id: Long, ms: Long, ch: Int, name: String?, text: String, snr: Double? = null, mine: Boolean = false, peer: Long? = null) =
        ChatMessage(id, ms, ch, peer, null, name, text, mine, if (mine) ChatStatus.SENT else null, snr, null, null, null)

    @Test fun sameMessageOnTwoRadiosShowsOnce() {
        val a = ChatState(MeshProtocol.MESHTASTIC, listOf(ChatChannel(0, "")), listOf(
            msg(1, 1_000, 0, "Van", "hello", snr = -4.0), msg(2, 5_000, 0, null, "mine", mine = true)), emptyMap())
        val b = ChatState(MeshProtocol.MESHTASTIC, listOf(ChatChannel(1, "Primary")), listOf(
            msg(1, 3_000, 1, "Van", "hello", snr = 6.5), msg(2, 400_000, 1, "Van", "hello", snr = 1.0)), emptyMap())
        val m = ChatMerge.merge(listOf(a, b))
        assertEquals(3, m.size)   // "hello" twice (second is too late to be the same), plus "mine"
        assertEquals(listOf(0, 1), m[0].copies.map { it.radio })
        assertEquals(1, m[0].best)
        assertEquals("Primary", m[0].channelLabel)
        assertEquals(1, m.last().copies.size)
    }

    @Test fun differentChannelsStaySeparate() {
        val a = ChatState(MeshProtocol.MESHCORE, listOf(ChatChannel(0, "Public"), ChatChannel(1, "ops")), listOf(
            msg(1, 1_000, 0, "Ann", "hi"), msg(2, 1_500, 1, "Ann", "hi")), emptyMap())
        assertEquals(2, ChatMerge.merge(listOf(a)).size)
    }

    @Test fun meshCoreDirectMessageFrames() {
        val key = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val f = MeshCoreAdminProto.directText(key, 0x01020304, "hi")
        assertContentEquals(byteArrayOf(2, 0, 0, 4, 3, 2, 1, 1, 2, 3, 4, 5, 6, 'h'.code.toByte(), 'i'.code.toByte()), f)
        assertEquals(0x0A0B0C0DL to 500L, MeshCoreAdminProto.sentAck(byteArrayOf(6, 1, 0x0D, 0x0C, 0x0B, 0x0A, 0xF4.toByte(), 1, 0, 0)))
        assertEquals(0xFFFFFFFEL to 1L, MeshCoreAdminProto.confirmed(byteArrayOf(0x82.toByte(), 0xFE.toByte(), -1, -1, -1, 1, 0, 0, 0)))
    }
}
