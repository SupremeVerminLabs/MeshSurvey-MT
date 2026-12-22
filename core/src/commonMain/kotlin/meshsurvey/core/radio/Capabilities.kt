package meshsurvey.core.radio

/**
 * What MeshSurvey can actually do with each source, by platform and transport. A protocol name alone never enables a
 * button: the UI asks [state] and offers only what the row allows. Kept by hand next to docs/CAPABILITIES.md; change both
 * together. DEVICE_VERIFIED needs a recorded run on real hardware (PROJECT_STATUS.md "Validation status"), not a CI pass.
 */
object Capabilities {
    enum class State(val label: String) {
        UNAVAILABLE("Not available"),
        FILE_IMPORT("File import"),
        LIVE_RECEIVE("Live receive (not verified on a device)"),
        DEVICE_VERIFIED("Live receive, verified on a device"),
    }

    enum class Platform(val label: String) { ANDROID("Android"), WINDOWS("Windows") }

    enum class Technology(val label: String) {
        MESHTASTIC("Meshtastic"), MESHCORE("MeshCore"), RETICULUM("Reticulum / RNode"), APRS("APRS"), LORAWAN("LoRaWAN"),
        TAK("ATAK / TAK"), SDR("SDR receivers"), GPS("External GPS"), CUSTOM_LORA("Custom LoRa boards"),
    }

    /** How the data arrives. FILE is an import of a saved file; the others are live radio links. */
    enum class Transport(val label: String) { SERIAL("USB serial"), BLE("Bluetooth LE"), TCP("TCP / Wi-Fi"), UDP("UDP (local network)"), FILE("Saved file") }

    data class Row(val technology: Technology, val platform: Platform, val transport: Transport, val state: State, val note: String? = null)

    // Declared before ALL, which reads it while it is built.
    /**
     * Transports built for passive sources on each platform. Windows Bluetooth LE runs through a helper process built for
     * Meshtastic and MeshCore only, so passive Bluetooth sources there use a Bluetooth serial (COM) port instead.
     */
    val PASSIVE_LIVE: Map<Platform, Set<Transport>> = mapOf(
        Platform.WINDOWS to setOf(Transport.SERIAL, Transport.TCP, Transport.UDP),
        Platform.ANDROID to setOf(Transport.SERIAL, Transport.TCP, Transport.UDP, Transport.BLE),
    )

    val ALL: List<Row> = buildList {
        val both = Platform.entries
        // Meshtastic: the user recorded Windows USB (T-Echo, T-Beam Supreme) and Windows BLE (T-Beam Supreme), two at once.
        add(Row(Technology.MESHTASTIC, Platform.WINDOWS, Transport.SERIAL, State.DEVICE_VERIFIED, "T-Echo and T-Beam Supreme, recorded by the user"))
        add(Row(Technology.MESHTASTIC, Platform.WINDOWS, Transport.BLE, State.DEVICE_VERIFIED, "T-Beam Supreme, recorded by the user"))
        add(Row(Technology.MESHTASTIC, Platform.WINDOWS, Transport.TCP, State.LIVE_RECEIVE))
        add(Row(Technology.MESHTASTIC, Platform.ANDROID, Transport.BLE, State.LIVE_RECEIVE, "Not yet verified after the Bluetooth fixes"))
        add(Row(Technology.MESHTASTIC, Platform.ANDROID, Transport.SERIAL, State.LIVE_RECEIVE))
        add(Row(Technology.MESHTASTIC, Platform.ANDROID, Transport.TCP, State.LIVE_RECEIVE))
        // MeshCore companion radios: listen-only logging; active pings stay behind the experimental-TX switch.
        add(Row(Technology.MESHCORE, Platform.WINDOWS, Transport.SERIAL, State.LIVE_RECEIVE))
        add(Row(Technology.MESHCORE, Platform.WINDOWS, Transport.BLE, State.LIVE_RECEIVE, "Known issue: the connection can stall before it connects"))
        add(Row(Technology.MESHCORE, Platform.WINDOWS, Transport.TCP, State.LIVE_RECEIVE, "Same code path as USB; never tried"))
        add(Row(Technology.MESHCORE, Platform.ANDROID, Transport.BLE, State.LIVE_RECEIVE))
        add(Row(Technology.MESHCORE, Platform.ANDROID, Transport.SERIAL, State.LIVE_RECEIVE))
        add(Row(Technology.MESHCORE, Platform.ANDROID, Transport.TCP, State.LIVE_RECEIVE, "Same code path as USB; never tried"))
        // Bundles from another MeshSurvey device: both platforms import the v2 JSON bundle.
        both.forEach { add(Row(Technology.MESHTASTIC, it, Transport.FILE, State.FILE_IMPORT, "MeshSurvey bundle from another device")) }
        both.forEach { add(Row(Technology.MESHCORE, it, Transport.FILE, State.FILE_IMPORT, "MeshSurvey bundle from another device")) }
        // Other technologies: the file importers, plus the passive adapters of the common source layer (core/sources). A live
        // row exists only where an adapter reads that transport and this platform has the transport built (PASSIVE_LIVE).
        // Every live passive source is receive-only by construction (ReceiveTransport has no send) and off until started.
        val imports = mapOf(Technology.LORAWAN to "ChirpStack v4 uplink events (JSON)",
            Technology.APRS to "Your own station's Dire Wolf log (CSV); APRS-IS lines are not read",
            Technology.RETICULUM to "MeshSurvey's own Reticulum event export, version 1 (the exporter is not part of the app); no LXMF")
        for (t in Technology.entries - setOf(Technology.MESHTASTIC, Technology.MESHCORE)) both.forEach { p ->
            val adapters = meshsurvey.core.sources.SourceRegistry.ADAPTERS.filter { it.technology == t }
            Transport.entries.forEach { tr ->
                val readers = adapters.filter { a -> a.transports.any { it.capability == tr } }
                val row = when {
                    tr == Transport.FILE -> {
                        val notes = listOfNotNull(imports[t]) + readers.map { "${it.label} (saved file)" }
                        if (notes.isEmpty()) null else Row(t, p, tr, State.FILE_IMPORT, notes.joinToString("; "))
                    }
                    readers.isNotEmpty() && tr in PASSIVE_LIVE.getValue(p) ->
                        Row(t, p, tr, State.LIVE_RECEIVE, readers.joinToString("; ") { it.label } + ", listen only")
                    else -> null
                }
                add(row ?: Row(t, p, tr, State.UNAVAILABLE))
            }
        }
    }

    fun row(technology: Technology, platform: Platform, transport: Transport): Row? =
        ALL.firstOrNull { it.technology == technology && it.platform == platform && it.transport == transport }

    /** The state for one source; anything not listed is unavailable. */
    fun state(technology: Technology, platform: Platform, transport: Transport): State =
        row(technology, platform, transport)?.state ?: State.UNAVAILABLE

    /** Whether a control for this source may be enabled: only when the row allows something. */
    fun enabled(technology: Technology, platform: Platform, transport: Transport): Boolean =
        state(technology, platform, transport) != State.UNAVAILABLE

    /** The best state a technology has on a platform, for a one-line summary. */
    fun best(technology: Technology, platform: Platform): State =
        ALL.filter { it.technology == technology && it.platform == platform }.maxOfOrNull { it.state } ?: State.UNAVAILABLE
}
