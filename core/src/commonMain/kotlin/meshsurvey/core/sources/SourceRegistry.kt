package meshsurvey.core.sources

import meshsurvey.core.radio.Capabilities
import meshsurvey.core.radio.MeshProtocol

/**
 * Every kind of source MeshSurvey knows, in one list. New protocols are added here as a [SourceAdapter]; the map, survey,
 * history and analysis code reads [meshsurvey.core.external.ExternalObservation] rows and never needs to change.
 *
 * Meshtastic and MeshCore are listed as [Entry.MeshRadio]: they run on their own engine (one SurveyEngine per radio, inside
 * Station) because they do more than listen (A/B tests, fenced test sends, presets). Everything else is a passive
 * [Entry.Passive] that the [SourceHub] runs, listen-only by construction.
 *
 * Not listed, on purpose (docs/SOURCES.md has the reasons): DMR (no documented open receive interface on common radios;
 * programming cables write to the radio), APRS-IS and other internet feeds (not radio, and the rules for new sources keep
 * live internet feeds out of the core), ChirpStack MQTT (no MQTT in core), and RNode host mode (it needs radio commands).
 */
object SourceRegistry {
    sealed class Entry {
        abstract val technology: Capabilities.Technology
        abstract val label: String
        abstract val transports: Set<SourceTransport>
        abstract val declared: Set<SourceCapability>

        class MeshRadio(val protocol: MeshProtocol, override val technology: Capabilities.Technology) : Entry() {
            override val label get() = "${protocol.label} radio"
            override val transports = setOf(SourceTransport.SERIAL, SourceTransport.BLE, SourceTransport.TCP, SourceTransport.FILE)
            override val declared = buildSet {
                addAll(listOf(SourceCapability.PACKETS, SourceCapability.IDENTITY, SourceCapability.RSSI, SourceCapability.SNR,
                    SourceCapability.HOPS, SourceCapability.POSITIONS, SourceCapability.TELEMETRY, SourceCapability.GPS_FIX))
                if (protocol == MeshProtocol.MESHTASTIC) add(SourceCapability.ENVIRONMENT)
                if (protocol == MeshProtocol.MESHCORE) add(SourceCapability.SPECTRUM)   // the radio's own noise-floor report
                add(SourceCapability.TEST_SEND)
            }
        }

        class Passive(val adapter: SourceAdapter) : Entry() {
            override val technology get() = adapter.technology
            override val label get() = adapter.label
            override val transports get() = adapter.transports
            override val declared get() = adapter.declared
        }
    }

    val MESH: List<Entry.MeshRadio> = listOf(
        Entry.MeshRadio(MeshProtocol.MESHTASTIC, Capabilities.Technology.MESHTASTIC),
        Entry.MeshRadio(MeshProtocol.MESHCORE, Capabilities.Technology.MESHCORE),
    )

    /** Passive adapters, roughly in order of how often people have the hardware. */
    val ADAPTERS: List<SourceAdapter> = listOf(
        AprsKissAdapter, SemtechUdpAdapter, TakCotAdapter, RNodeTncAdapter, Rtl433Adapter, RtlPowerAdapter, NmeaGpsAdapter, LoraLineAdapter,
    )

    val ALL: List<Entry> = MESH + ADAPTERS.map { Entry.Passive(it) }

    fun adapter(id: String): SourceAdapter? = ADAPTERS.firstOrNull { it.id == id }

    /**
     * The adapters the app may offer on [platform] over [transport]: the adapter must support the transport and the capability
     * matrix must allow that technology there. A protocol name alone never enables anything.
     */
    fun offered(platform: Capabilities.Platform, transport: SourceTransport): List<SourceAdapter> = ADAPTERS.filter { a ->
        transport in a.transports && transport.capability?.let { Capabilities.enabled(a.technology, platform, it) } == true
    }
}
