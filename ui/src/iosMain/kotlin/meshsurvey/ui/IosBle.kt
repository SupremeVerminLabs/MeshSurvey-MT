@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package meshsurvey.ui

import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import meshsurvey.core.proto.Wire
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.LinkState
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.radio.TxPermit
import meshsurvey.core.util.Clock
import platform.CoreBluetooth.*
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.darwin.NSObject

private enum class GattRadio(
    val protocol: MeshProtocol, serviceId: String, writeId: String, notifyId: String, readId: String? = null,
) {
    // Meshtastic phone API and the Nordic UART service used by MeshCore companion firmware.
    MESHTASTIC(MeshProtocol.MESHTASTIC,
        "6ba1b218-15a8-461f-9fa8-5dcae273eafd", "f75c76d2-129e-4dad-a1dd-7866124401e7",
        "ed9da18c-a800-4f66-a670-aa7547e34453", "2c55e69e-4993-11ed-b878-0242ac120002"),
    MESHCORE(MeshProtocol.MESHCORE,
        "6e400001-b5a3-f393-e0a9-e50e24dcca9e", "6e400002-b5a3-f393-e0a9-e50e24dcca9e",
        "6e400003-b5a3-f393-e0a9-e50e24dcca9e");

    val service = CBUUID.UUIDWithString(serviceId)
    val write = CBUUID.UUIDWithString(writeId)
    val notify = CBUUID.UUIDWithString(notifyId)
    val read = readId?.let { CBUUID.UUIDWithString(it) }
}

private fun CBPeripheral.id() = identifier.UUIDString

/** CoreBluetooth and the shared Station both run on the main queue. Each link owns its peripheral's operations. */
internal class IosBle(private val clock: Clock) : NSObject(), CBCentralManagerDelegateProtocol {
    private data class Found(val label: String, val peripheral: CBPeripheral)

    private val manager by lazy { CBCentralManager(delegate = this, queue = null) }
    private val state = MutableStateFlow(CBManagerStateUnknown)
    private val known = mutableMapOf<String, Found>()
    private val scanResults = linkedSetOf<String>()
    private val links = mutableMapOf<String, IosBleLink>()
    private val scanLock = Mutex()
    private var scanning = false
    private var foreground = true

    suspend fun discover(): List<ConnectionOption> = scanLock.withLock {
        val central = manager
        if (!foreground) return@withLock listOf(unavailable("Bring MeshSurvey to the foreground and search again."))
        withTimeoutOrNull(5_000) { state.first { it != CBManagerStateUnknown && it != CBManagerStateResetting } }
        problem()?.let { return@withLock listOf(unavailable(it)) }
        scanResults.clear()
        addConnected(central)
        scanning = true
        try {
            central.scanForPeripheralsWithServices(GattRadio.entries.map { it.service }, options = null)
            delay(4_000)
        } finally {
            central.stopScan()
            scanning = false
        }
        problem()?.let { return@withLock listOf(unavailable(it)) }
        if (!foreground) return@withLock listOf(unavailable("The search paused in the background. Search again."))
        addConnected(central)
        scanResults.mapNotNull(known::get).map {
            ConnectionOption(it.peripheral.id(), LinkKind.BLE, it.label,
                note = "Accept any iOS pairing prompt. Close other apps connected to this radio.")
        }.ifEmpty { listOf(unavailable("No Meshtastic or MeshCore BLE radios found.")) }
    }

    private fun addConnected(central: CBCentralManager) {
        central.retrieveConnectedPeripheralsWithServices(GattRadio.entries.map { it.service })
            .filterIsInstance<CBPeripheral>().forEach { remember(it, it.name ?: "Mesh radio") }
    }

    private fun unavailable(text: String) = ConnectionOption("ble:status", LinkKind.BLE, text, available = false)

    private fun problem(): String? = when (state.value) {
        CBManagerStatePoweredOn -> null
        CBManagerStatePoweredOff -> "Bluetooth is off. Turn it on in iOS Settings."
        CBManagerStateUnauthorized -> "Bluetooth permission is off. Allow MeshSurvey in iOS Settings."
        CBManagerStateUnsupported -> "Bluetooth LE is unavailable on this device."
        else -> "Bluetooth is starting or unavailable. Try searching again."
    }

    private fun remember(peripheral: CBPeripheral, label: String) {
        known[peripheral.id()] = Found(label, peripheral)
        scanResults += peripheral.id()
    }

    fun link(id: String): RadioLink {
        val found = checkNotNull(known[id]) { "Radio unavailable. Search again." }
        return IosBleLink(found.peripheral, found.label)
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (!active) {
            if (scanning) manager.stopScan()
            links.values.toList().forEach { it.fail("Survey paused while MeshSurvey was in the background.") }
        }
    }

    override fun centralManagerDidUpdateState(central: CBCentralManager) {
        state.value = central.state
        problem()?.let { reason -> links.values.toList().forEach { it.fail(reason) } }
    }

    override fun centralManager(central: CBCentralManager, didDiscoverPeripheral: CBPeripheral,
                                advertisementData: Map<Any?, *>, RSSI: NSNumber) {
        if (scanning && foreground) {
            val name = advertisementData[CBAdvertisementDataLocalNameKey] as? String
            remember(didDiscoverPeripheral, "${name ?: didDiscoverPeripheral.name ?: "Mesh radio"} · ${RSSI.intValue} dBm")
        }
    }

    override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
        links[didConnectPeripheral.id()]?.discoverServices()
    }

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didFailToConnectPeripheral: CBPeripheral, error: NSError?) {
        links[didFailToConnectPeripheral.id()]?.fail(error?.localizedDescription ?: "Bluetooth could not connect.")
    }

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didDisconnectPeripheral: CBPeripheral, error: NSError?) {
        if (didDisconnectPeripheral.state == CBPeripheralStateDisconnected)
            links[didDisconnectPeripheral.id()]?.fail(error?.localizedDescription ?: "Bluetooth connection lost.")
    }

    private inner class IosBleLink(
        private val peripheral: CBPeripheral,
        name: String,
    ) : RadioLink {
        override val kind = LinkKind.BLE
        override val description = "Bluetooth $name"
        override val detectedProtocol get() = radio?.protocol

        private val id = peripheral.id()
        private var listener: RadioLink.Listener? = null
        private var radio: GattRadio? = null
        private var write: CBCharacteristic? = null
        private var notify: CBCharacteristic? = null
        private var read: CBCharacteristic? = null
        private var ready = false
        private var closed = false
        private var deadline = 0L
        private var lastRead = 0L
        private var wantRead = false
        private var busy = false
        private val writes = ArrayDeque<ByteArray>()
        private var awaitingCapacity = false

        private val delegate = object : NSObject(), CBPeripheralDelegateProtocol {
            override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
                if (closed) return
                if (didDiscoverServices != null) return fail(didDiscoverServices.localizedDescription)
                val services = peripheral.services.orEmpty().filterIsInstance<CBService>()
                val profile = GattRadio.entries.firstOrNull { entry -> services.any { it.UUID == entry.service } }
                    ?: return fail("The radio did not expose the Meshtastic or MeshCore BLE service.")
                radio = profile
                peripheral.discoverCharacteristics(listOfNotNull(profile.write, profile.notify, profile.read),
                    forService = services.first { it.UUID == profile.service })
            }

            override fun peripheral(peripheral: CBPeripheral, didDiscoverCharacteristicsForService: CBService, error: NSError?) {
                if (closed) return
                if (error != null) return fail(error.localizedDescription)
                val profile = radio ?: return
                val characteristics = didDiscoverCharacteristicsForService.characteristics.orEmpty().filterIsInstance<CBCharacteristic>()
                write = characteristics.firstOrNull { it.UUID == profile.write }
                read = characteristics.firstOrNull { it.UUID == profile.read }
                val signal = characteristics.firstOrNull { it.UUID == profile.notify }
                if (write == null || signal == null || (profile.read != null && read == null))
                    return fail("${profile.protocol.label} BLE characteristics unavailable.")
                notify = signal
                peripheral.setNotifyValue(true, forCharacteristic = signal)
            }

            @ObjCSignatureOverride
            override fun peripheral(peripheral: CBPeripheral, didUpdateNotificationStateForCharacteristic: CBCharacteristic, error: NSError?) {
                if (closed || didUpdateNotificationStateForCharacteristic != notify || ready) return
                if (error != null || !didUpdateNotificationStateForCharacteristic.isNotifying)
                    return fail(error?.localizedDescription ?: "Bluetooth notifications could not be enabled.")
                ready = true
                deadline = 0
                listener?.onLinkState(LinkState.CONNECTED, "${radio?.protocol?.label} Bluetooth connected")
                if (read != null) requestRead()
            }

            @ObjCSignatureOverride
            override fun peripheral(peripheral: CBPeripheral, didWriteValueForCharacteristic: CBCharacteristic, error: NSError?) {
                if (closed || !busy || didWriteValueForCharacteristic != write) return
                if (error != null) return fail(error.localizedDescription)
                finishOperation()
            }

            override fun peripheralIsReadyToSendWriteWithoutResponse(peripheral: CBPeripheral) = pump()

            @ObjCSignatureOverride
            override fun peripheral(peripheral: CBPeripheral, didUpdateValueForCharacteristic: CBCharacteristic, error: NSError?) {
                if (!ready || closed) return
                val characteristic = didUpdateValueForCharacteristic
                if (error != null) return fail(error.localizedDescription)
                if (characteristic == notify) {
                    if (radio == GattRadio.MESHTASTIC) requestRead()
                    else characteristic.value?.toByteArray()?.takeIf { it.isNotEmpty() }?.let { listener?.onMeshCoreFrame(it) }
                } else if (characteristic == read && busy) {
                    characteristic.value?.toByteArray()?.takeIf { it.isNotEmpty() }?.let {
                        wantRead = true
                        listener?.onFromRadio(it)
                    }
                    finishOperation()
                }
            }
        }

        override fun start(listener: RadioLink.Listener) {
            this.listener = listener
            val problem = problem()
            if (!foreground || problem != null) {
                fail(problem ?: "Bring MeshSurvey to the foreground to connect.")
                return
            }
            if (links.containsKey(id) || peripheral.state == CBPeripheralStateDisconnecting) {
                fail("Bluetooth is still closing this radio. Retrying.")
                return
            }
            links[id] = this
            peripheral.delegate = delegate
            deadline = clock.monotonicMs() + 20_000
            listener.onLinkState(LinkState.CONNECTING, description)
            if (peripheral.state == CBPeripheralStateConnected) discoverServices()
            else manager.connectPeripheral(peripheral, options = null)
        }

        fun discoverServices() {
            if (closed) return
            peripheral.discoverServices(GattRadio.entries.map { it.service })
        }

        override fun send(toRadio: ByteArray): Boolean {
            if (radio != GattRadio.MESHTASTIC) return false
            // Only the local phone API envelope used by RadioClient is permitted in the iOS passive build.
            val field = runCatching { Wire.parse(toRadio).singleOrNull() }.getOrNull() ?: return false
            val allowed = when (field.num) {
                3, 4 -> field.wire == Wire.VARINT
                7 -> field.bytes?.let { bytes ->
                    runCatching { Wire.parse(bytes).all { it.num == 1 && it.wire == Wire.VARINT && it.raw != 1L } }
                        .getOrDefault(false)
                } == true
                else -> false
            }
            return allowed && enqueue(toRadio)
        }

        override fun send(toRadio: ByteArray, permit: TxPermit): Boolean = false

        override fun sendMeshCore(frame: ByteArray): Boolean = radio == GattRadio.MESHCORE &&
            frame.firstOrNull()?.let { (it.toInt() and 0xff) in MeshCore.ALLOWED_COMMANDS } == true && enqueue(frame)

        private fun enqueue(bytes: ByteArray): Boolean {
            val characteristic = write ?: return false
            if (!ready || closed || writes.size >= 16) return false
            val type = if (characteristic.properties and CBCharacteristicPropertyWrite != 0uL)
                CBCharacteristicWriteWithResponse else CBCharacteristicWriteWithoutResponse
            if (bytes.size.toULong() > peripheral.maximumWriteValueLengthForType(type)) {
                fail("Bluetooth write exceeds the radio's negotiated size.")
                return false
            }
            writes.addLast(bytes.copyOf())
            pump()
            return !closed
        }

        private fun requestRead() {
            wantRead = true
            pump()
        }

        private fun pump() {
            if (!ready || closed || busy) return
            val characteristic = write ?: return
            val pending = writes.firstOrNull()
            if (pending != null) {
                val acknowledged = characteristic.properties and CBCharacteristicPropertyWrite != 0uL
                if (!acknowledged && !peripheral.canSendWriteWithoutResponse) {
                    if (!awaitingCapacity) deadline = clock.monotonicMs() + 12_000
                    awaitingCapacity = true
                    return
                }
                awaitingCapacity = false
                writes.removeFirst()
                busy = acknowledged
                deadline = if (busy) clock.monotonicMs() + 12_000 else 0
                val type = if (acknowledged) CBCharacteristicWriteWithResponse else CBCharacteristicWriteWithoutResponse
                peripheral.writeValue(pending.toData(), forCharacteristic = characteristic, type = type)
                if (!busy) pump()
            } else if (wantRead) {
                val fromRadio = read ?: return
                wantRead = false
                busy = true
                lastRead = clock.monotonicMs()
                deadline = lastRead + 12_000
                peripheral.readValueForCharacteristic(fromRadio)
            }
        }

        private fun finishOperation() {
            busy = false
            deadline = 0
            pump()
        }

        override fun tick() {
            if (closed) return
            val now = clock.monotonicMs()
            if (deadline != 0L && now >= deadline) {
                fail("Bluetooth operation timed out. Confirm any pairing prompt and check the radio is nearby.")
            } else if (ready && read != null && !busy && now - lastRead >= 2_000) requestRead()
        }

        fun fail(detail: String) = stop(LinkState.FAILED, detail)
        override fun close() = stop(LinkState.DISCONNECTED, "Bluetooth closed")

        private fun stop(state: LinkState, detail: String) {
            if (closed) return
            closed = true
            writes.clear()
            if (links[id] === this) {
                links.remove(id)
                peripheral.delegate = null
                manager.cancelPeripheralConnection(peripheral)
            }
            val target = listener
            listener = null
            target?.onLinkState(state, detail)
        }
    }
}
