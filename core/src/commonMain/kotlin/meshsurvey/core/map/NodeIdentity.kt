package meshsurvey.core.map

import meshsurvey.core.model.KnownNode

/**
 * Who a reception or probe answer came from, resolved only from the bytes actually observed (toolkit M1, item 2).
 * Every heard ID the logger writes names the node heard directly (the last hop; for a zero-hop packet that is also the sender).
 * The legacy one-byte grouping in [Heard] stays for old filters and map colours.
 */
object NodeIdentity {
    enum class State {
        /** The full key or node number was observed and one known node has it. */
        CONFIRMED,
        /** One known node fits the observed prefix. The local list is partial, so another node could still share it. */
        CANDIDATE,
        /** Several known nodes fit: not tied to one site. */
        AMBIGUOUS,
        /** No known node fits. */
        UNKNOWN,
    }

    /** An observed ID: [hex] is lower-case, without "mc:" / "mt:!" / "mt:~". [suffix] = Meshtastic relay byte (the end of a node number). */
    data class Observed(val protocol: String, val hex: String, val full: Boolean, val suffix: Boolean) {
        val bytes get() = hex.length / 2
        /** "mc:a30f (2 bytes)", "mt:!1234abcd", "mt:~cd (1 byte)". */
        val display get() = when {
            protocol == "meshcore" -> "mc:$hex" + if (full) "" else " ($bytes byte${if (bytes == 1) "" else "s"})"
            suffix -> "mt:~$hex (1 byte)"
            else -> "mt:!$hex"
        }
    }

    data class Resolution(val observed: Observed, val state: State, val candidates: List<KnownNode>) {
        /** Only one node can be behind it, so it may count toward one site's verdict. */
        val siteUsable get() = state == State.CONFIRMED || state == State.CANDIDATE
    }

    private const val MC_FULL_KEY_HEX = 64

    private fun isHex(s: String) = s.isNotEmpty() && s.length % 2 == 0 && s.all { it in '0'..'9' || it in 'a'..'f' }

    fun parse(heardId: String): Observed? {
        val id = heardId.trim().lowercase()
        return when {
            id.startsWith("mc:") -> id.removePrefix("mc:").takeIf(::isHex)?.let { Observed("meshcore", it, it.length >= MC_FULL_KEY_HEX, false) }
            id.startsWith("mt:!") -> id.removePrefix("mt:!").takeIf { isHex(it) && it.length == 8 }?.let { Observed("meshtastic", it, true, false) }
            id.startsWith("mt:~") -> id.removePrefix("mt:~").takeIf { isHex(it) && it.length == 2 }?.let { Observed("meshtastic", it, false, true) }
            else -> null
        }
    }

    /** A known node's key as lower-case hex: MeshCore public key, Meshtastic node number (8 digits). */
    fun keyHex(n: KnownNode): String = n.nodeId.lowercase().removePrefix("!")

    fun matches(o: Observed, n: KnownNode): Boolean {
        if (n.protocol != o.protocol) return false
        val k = keyHex(n)
        return when {
            o.protocol == "meshcore" -> k.startsWith(o.hex)
            o.suffix -> k.length == 8 && k.endsWith(o.hex)
            else -> k == o.hex
        }
    }

    fun resolve(o: Observed, known: List<KnownNode>): Resolution {
        val c = known.filter { matches(o, it) }
        val state = when {
            c.isEmpty() -> State.UNKNOWN
            c.size > 1 -> State.AMBIGUOUS
            o.full -> State.CONFIRMED
            else -> State.CANDIDATE
        }
        return Resolution(o, state, c)
    }

    fun resolve(heardId: String, known: List<KnownNode>): Resolution? = parse(heardId)?.let { resolve(it, known) }

    fun isRepeater(n: KnownNode) = n.kind == "repeater" || n.kind == "room server" || n.kind == "REPEATER" || n.kind?.startsWith("ROUTER") == true

    /**
     * Every known node of [protocol] whose name, ID or local alias contains [query] (case ignored); an empty query lists them all.
     * Repeaters first, then by name. Nothing is dropped for sharing a first byte with another node.
     */
    fun search(query: String, known: List<KnownNode>, protocol: String? = null, aliases: Map<String, String> = emptyMap()): List<KnownNode> {
        val q = query.trim().lowercase().removePrefix("mc:").removePrefix("mt:").removePrefix("!")
        return known.filter { protocol == null || it.protocol == protocol }
            .filter { n ->
                q.isEmpty() || (n.name?.lowercase()?.contains(q) == true) || keyHex(n).contains(q) ||
                    (aliases[n.nodeId]?.lowercase()?.contains(q) == true)
            }
            .sortedWith(compareBy<KnownNode> { if (isRepeater(it)) 0 else 1 }.thenBy { (aliases[it.nodeId] ?: it.name ?: keyHex(it)).lowercase() })
    }
}

/**
 * What the single-target trace can send (toolkit M1, item 3). The MeshCore trace command is sent with 1-byte hashes
 * (flags 0), so it takes exactly one byte; a longer key would be read as a path of several 1-byte hops. Input is never
 * shortened: anything but one byte is refused with the reason.
 */
object TraceInput {
    sealed class Check {
        /** [hashHex] is the one byte to send; [sharedBy] lists the known repeaters with that first byte (2+ = a reply can't say which). */
        data class Ok(val hashHex: String, val sharedBy: List<KnownNode>) : Check()
        data class Refused(val reason: String) : Check()
    }

    fun meshCore(text: String, known: List<KnownNode> = emptyList()): Check {
        val t = text.trim().lowercase().removePrefix("mc:").replace(" ", "")
        if (t.isEmpty()) return Check.Refused("Enter the repeater's hex ID (e.g. a3)")
        if (!t.all { it in '0'..'9' || it in 'a'..'f' }) return Check.Refused("\"$text\" is not a hex ID. Use 0-9 and a-f, e.g. a3")
        if (t.length % 2 != 0) return Check.Refused("A hex ID has two digits per byte. \"$text\" has an odd number of digits")
        if (t.length > 2) return Check.Refused(
            "This trace takes one byte (2 hex digits). \"$text\" is ${t.length / 2} bytes and would be sent as a ${t.length / 2}-hop path, " +
                "so it was not sent. Enter the first byte, ${t.take(2)}, if that is the repeater you mean.")
        val shared = known.filter { it.protocol == "meshcore" && NodeIdentity.keyHex(it).startsWith(t) && NodeIdentity.isRepeater(it) }
        return Check.Ok(t, shared)
    }
}
