package meshsurvey.core.chat

/**
 * The chat screen's list of conversations, like the Meshtastic and MeshCore apps: every channel the radio has set up (in
 * slot order, even when quiet), then one conversation per node you exchanged direct messages with (newest first).
 */
object ChatInbox {
    data class Entry(
        /** Stable key for the open conversation: "ch:2" or "dm:305419896". */
        val key: String,
        val channel: Int,
        /** The other node of a direct conversation; null for a channel. */
        val peer: Long?,
        /** Channel name ("Primary"); null for a direct conversation (the screen shows the node's name). */
        val label: String?,
        val last: ChatMessage?,
        val unread: Int,
        val count: Int,
    ) { val direct get() = peer != null }

    fun channelKey(channel: Int) = "ch:$channel"
    fun directKey(peer: Long) = "dm:$peer"

    fun entries(st: ChatState): List<Entry> {
        val channels = st.channels.map { c ->
            val msgs = st.messages.filter { it.peer == null && it.channel == c.index }
            Entry(channelKey(c.index), c.index, null, c.label, msgs.lastOrNull(), st.unread[c.index] ?: 0, msgs.size)
        }
        val direct = st.messages.filter { it.peer != null }.groupBy { it.peer!! }.map { (peer, msgs) ->
            Entry(directKey(peer), msgs.last().channel, peer, null, msgs.last(), 0, msgs.size)
        }.sortedByDescending { it.last?.ms ?: 0 }
        return channels + direct
    }

    /** The messages of one conversation, oldest first. */
    fun messages(st: ChatState, e: Entry): List<ChatMessage> =
        if (e.peer != null) st.messages.filter { it.peer == e.peer } else st.messages.filter { it.peer == null && it.channel == e.channel }

    /** Finds a conversation by key, including a new direct one that has no messages yet. */
    fun find(st: ChatState, key: String?): Entry? {
        key ?: return null
        entries(st).firstOrNull { it.key == key }?.let { return it }
        val peer = key.removePrefix("dm:").takeIf { key.startsWith("dm:") }?.toLongOrNull() ?: return null
        return Entry(key, 0, peer, null, null, 0, 0)
    }
}
