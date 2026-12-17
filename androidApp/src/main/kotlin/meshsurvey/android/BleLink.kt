package meshsurvey.android

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.LinkState
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.radio.TxPermit
import java.util.UUID

/**
 * A radio over BLE; the services it offers decide the protocol.
 * Meshtastic phone API: FromRadio is read one message per characteristic read until empty; FromNum notifications signal new
 * data; ToRadio writes carry one message each.
 * MeshCore companion radio (Nordic UART service): each write to RX is one companion frame, each TX notification is one frame
 * from the radio (no serial framing over BLE). MeshCore radios require pairing with the PIN shown on the radio; Android shows
 * its own pairing dialog when the app first subscribes, so the link reports CONNECTED only once notifications are enabled.
 * All GATT operations are serialised through a queue on the main looper.
 */
@SuppressLint("MissingPermission")
class BleLink(
    private val ctx: Context,
    private val address: String,
    private val name: String,
    /** The service the radio advertised in the last search (null = not seen). Wins over a stale service list Android kept. */
    private val advertised: MeshProtocol? = null,
) : RadioLink {
    companion object {
        val SERVICE: UUID = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd")
        val TO_RADIO: UUID = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7")
        val FROM_RADIO: UUID = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002")
        val FROM_NUM: UUID = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        /** MeshCore companion radios: Nordic UART service. RX = app writes, TX = radio notifies. */
        val NUS_SERVICE: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val NUS_RX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val NUS_TX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        /** Subscribing waits this many tries (3 s apart) for the user to finish Android's pairing dialog. */
        private const val SUBSCRIBE_TRIES = 15
    }

    override val kind = LinkKind.BLE
    override val detectedProtocol: MeshProtocol get() = protocol
    override val description = "Bluetooth $name"
    private val h = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var listener: RadioLink.Listener? = null
    private var toRadio: BluetoothGattCharacteristic? = null
    private var fromRadio: BluetoothGattCharacteristic? = null
    private var fromNum: BluetoothGattCharacteristic? = null
    /** Characteristic whose notifications we subscribe to: FromNum (Meshtastic) or NUS TX (MeshCore). */
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var protocol = MeshProtocol.MESHTASTIC
    private var subscribeTries = 0
    private var closed = false
    private var connectedSignalled = false

    private sealed class Op { class Write(val b: ByteArray, val permit: TxPermit? = null) : Op(); object Read : Op(); object Subscribe : Op() }
    private val queue = ArrayDeque<Op>()
    private var busy = false
    private var readPending = false
    private var lastReadMs = 0L
    private var connectAttempts = 0
    /** Android's remembered service list was thrown away once for this connection (see [refreshServiceCache]). */
    private var cacheRefreshed = false

    override fun start(listener: RadioLink.Listener) {
        this.listener = listener
        listener.onLinkState(LinkState.CONNECTING, description)
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) { listener.onLinkState(LinkState.FAILED, "Bluetooth is off"); return }
        connectGatt()
    }

    private fun connectGatt() {
        connectAttempts++
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return
        gatt = adapter.getRemoteDevice(address).connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
    }

    /**
     * Called about once per second. Polls FromRadio when idle, in case FromNum notifications
     * are not delivered (seen on some phones / bonding states); an empty read costs very little.
     */
    override fun tick() {
        if (closed || fromRadio == null || busy || queue.isNotEmpty()) return
        if (android.os.SystemClock.elapsedRealtime() - lastReadMs > 2000) enqueue(Op.Read)
    }

    private fun deliver(value: ByteArray) {
        try { listener?.onFromRadio(value) } catch (e: Exception) {
            listener?.onDebugText("error handling data from radio: ${e.message}")
        }
    }

    override fun send(toRadio: ByteArray): Boolean {
        if (closed || this.toRadio == null) return false
        enqueue(Op.Write(toRadio)); return true
    }

    /** Radiating send: the permit is asked again when the write reaches the front of the queue (RF-01). */
    override fun send(toRadio: ByteArray, permit: TxPermit): Boolean {
        if (closed || this.toRadio == null || !permit.allowed()) return false
        enqueue(Op.Write(toRadio, permit)); return true
    }

    /** One MeshCore companion frame (local requests: identity, device info, contacts, battery, channel table). */
    override fun sendMeshCore(frame: ByteArray): Boolean {
        if (closed || protocol != MeshProtocol.MESHCORE || toRadio == null) return false
        enqueue(Op.Write(frame)); return true
    }

    /** A MeshCore frame that transmits (ping, discovery, trace): the permit is asked again when it reaches the front of the queue. */
    override fun sendMeshCore(frame: ByteArray, permit: TxPermit): Boolean {
        if (closed || protocol != MeshProtocol.MESHCORE || toRadio == null || !permit.allowed()) return false
        enqueue(Op.Write(frame, permit)); return true
    }

    override fun close() {
        closed = true
        h.removeCallbacksAndMessages(null)
        dropQueued()
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null
        listener?.onLinkState(LinkState.DISCONNECTED, "closed")
    }

    /** Queued radiating writes that will never go out are reported as not sent (they must not count as sent pings). */
    private fun dropQueued() {
        queue.forEach { if (it is Op.Write) it.permit?.cancelled() }
        queue.clear()
    }

    private fun enqueue(op: Op) {
        if (op is Op.Read) { if (fromRadio == null || readPending) return; readPending = true }
        queue.addLast(op); pump()
    }

    private fun pump() {
        if (busy || closed) return
        val g = gatt ?: return
        val op = queue.removeFirstOrNull() ?: return
        // A queued radiating write whose permit was withdrawn (RX-only, STOP) is dropped, not written; also on retries.
        if (op is Op.Write && op.permit?.allowed() == false) { op.permit.cancelled(); pump(); return }
        busy = true
        val ok = when (op) {
            is Op.Write -> write(g, toRadio!!, op.b)
            Op.Read -> { readPending = false; lastReadMs = android.os.SystemClock.elapsedRealtime(); g.readCharacteristic(fromRadio) }
            Op.Subscribe -> subscribe(g)
        }
        if (!ok) {
            busy = false
            if (op is Op.Subscribe && subscribeTries >= SUBSCRIBE_TRIES) {
                listener?.onLinkState(LinkState.FAILED, "Could not enable notifications from the radio"); return
            }
            // A subscribe can be refused while Android is pairing: give the PIN dialog time.
            h.postDelayed({ if (op is Op.Read) enqueue(Op.Read) else { queue.addFirst(op); pump() } }, if (op is Op.Subscribe) 3000 else 300)
        }
    }

    private fun done() { busy = false; pump() }

    @Suppress("DEPRECATION")
    private fun write(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray): Boolean {
        // MeshCore's RX may offer only write-without-response.
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0 &&
            c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, v, type) == BluetoothGatt.GATT_SUCCESS
        else { c.writeType = type; c.value = v; g.writeCharacteristic(c) }
    }

    @Suppress("DEPRECATION")
    private fun subscribe(g: BluetoothGatt): Boolean {
        subscribeTries++
        val c = notifyChar ?: return false
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(CCCD) ?: return false
        val v = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS else { d.value = v; g.writeDescriptor(d) }
    }

    private fun meshCoreFrame(v: ByteArray) {
        if (v.isEmpty()) return
        try { listener?.onMeshCoreFrame(v) } catch (e: Exception) { listener?.onDebugText("error handling MeshCore frame: ${e.message}") }
    }

    private fun onRead(value: ByteArray, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS) {
            listener?.onLinkState(LinkState.FAILED, "Read failed ($status) — pair the node in Android Bluetooth settings (default PIN 123456)")
            done(); return
        }
        if (value.isNotEmpty()) { deliver(value); enqueue(Op.Read) }
        done()
    }

    /**
     * Clears Android's remembered service list for this radio (BluetoothGatt.refresh, not public API but present on every
     * Android version this app supports). false if the call is not available; the remembered list is then used as is.
     */
    private fun refreshServiceCache(g: BluetoothGatt): Boolean = try {
        g.javaClass.getMethod("refresh").invoke(g) as? Boolean ?: false
    } catch (_: Exception) { false }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) { h.post {
            if (g != gatt) return@post
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (!g.requestMtu(512)) g.discoverServices()
            } else if (!closed && !connectedSignalled && connectAttempts < 3) {
                // Status 133 and similar first-connection failures are common on Android: retry quietly.
                listener?.onDebugText("Bluetooth connect failed ($status), retrying (${connectAttempts + 1} of 3)")
                try { g.close() } catch (_: Exception) {}
                gatt = null
                h.postDelayed({ if (!closed) connectGatt() }, 1500)
            } else if (!closed) {
                dropQueued()
                listener?.onLinkState(if (connectedSignalled) LinkState.DISCONNECTED else LinkState.FAILED, "Bluetooth link lost ($status)")
                try { g.close() } catch (_: Exception) {}
                gatt = null
            }
        } }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { h.post { if (g == gatt) g.discoverServices() } }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { h.post {
            if (g != gatt) return@post
            val s = g.getService(SERVICE)
            val mt = Triple(s?.getCharacteristic(TO_RADIO), s?.getCharacteristic(FROM_RADIO), s?.getCharacteristic(FROM_NUM))
            val nus = g.getService(NUS_SERVICE)
            val rx = nus?.getCharacteristic(NUS_RX); val tx = nus?.getCharacteristic(NUS_TX)
            val hasMt = mt.first != null && mt.second != null && mt.third != null
            val hasMc = rx != null && tx != null
            // Android keeps the service list of a paired radio. A radio re-flashed from Meshtastic to MeshCore (or back) keeps its
            // Bluetooth address, so the old list can show the wrong firmware. When the list disagrees with what the radio
            // advertised just now, or shows both, throw it away once and read the services again from the radio itself.
            // A radio not seen in this search (connected to a computer, or paired but quiet) gave no hint at all; its remembered
            // list is then checked once too, or a radio re-flashed to MeshCore still shows as Meshtastic (Vermin's RAK, 1.19).
            val stale = (hasMt && hasMc) || (advertised == MeshProtocol.MESHCORE && !hasMc) || (advertised == MeshProtocol.MESHTASTIC && !hasMt) ||
                (advertised == null && !hasMc)
            if (stale && !cacheRefreshed) {
                cacheRefreshed = true
                listener?.onDebugText("Bluetooth service list does not match what the radio advertised; reading it again from the radio")
                if (refreshServiceCache(g)) { h.postDelayed({ if (!closed && g == gatt) g.discoverServices() }, 600); return@post }
            }
            // Both present: go by what the radio advertised; otherwise Meshtastic first, as before.
            val useMc = hasMc && (!hasMt || advertised == MeshProtocol.MESHCORE)
            when {
                hasMt && !useMc -> {
                    protocol = MeshProtocol.MESHTASTIC
                    toRadio = mt.first; fromRadio = mt.second; fromNum = mt.third; notifyChar = fromNum
                    enqueue(Op.Subscribe)
                    connectedSignalled = true
                    listener?.onLinkState(LinkState.CONNECTED, description) // RadioClient now writes want_config
                }
                useMc -> {
                    protocol = MeshProtocol.MESHCORE
                    toRadio = rx; fromRadio = null; fromNum = null; notifyChar = tx
                    listener?.onDebugText("MeshCore radio (Bluetooth UART service); enabling notifications. If Android asks to pair, " +
                        "enter the PIN shown on the radio's screen (123456 on radios without a screen).")
                    subscribeTries = 0
                    enqueue(Op.Subscribe) // CONNECTED is reported once notifications are on (after pairing if needed)
                }
                else -> listener?.onLinkState(LinkState.FAILED, "Not a Meshtastic or MeshCore radio (no known Bluetooth service)")
            }
        } }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { h.post {
            if (g != gatt) return@post
            if (status != BluetoothGatt.GATT_SUCCESS) listener?.onLinkState(LinkState.FAILED, "Write failed ($status) — is the node paired?")
            else if (protocol == MeshProtocol.MESHTASTIC) enqueue(Op.Read) // the node has data for us after each write (e.g. config download)
            done()
        } }

        @Deprecated("pre-33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) { val v = c.value?.copyOf() ?: ByteArray(0); h.post { if (g == gatt) onRead(v, status) } }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            val v = value.copyOf(); h.post { if (g == gatt) onRead(v, status) }
        }

        @Deprecated("pre-33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            if (c.uuid == FROM_NUM) h.post { if (g == gatt) enqueue(Op.Read) }
            else if (c.uuid == NUS_TX) { val v = c.value?.copyOf() ?: return; h.post { if (g == gatt) meshCoreFrame(v) } }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (c.uuid == FROM_NUM) h.post { if (g == gatt) enqueue(Op.Read) }
            else if (c.uuid == NUS_TX) { val v = value.copyOf(); h.post { if (g == gatt) meshCoreFrame(v) } }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { h.post {
            if (g != gatt) return@post
            if (protocol == MeshProtocol.MESHCORE && !connectedSignalled) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    connectedSignalled = true
                    listener?.onLinkState(LinkState.CONNECTED, description) // RadioClient now asks the radio who it is
                } else if (subscribeTries < SUBSCRIBE_TRIES) {
                    // Usually "insufficient authentication": Android is pairing (PIN dialog). Try again shortly.
                    listener?.onDebugText("MeshCore: waiting for Bluetooth pairing (status $status, try $subscribeTries of $SUBSCRIBE_TRIES)")
                    h.postDelayed({ if (!closed && g == gatt) enqueue(Op.Subscribe) }, 3000)
                } else {
                    listener?.onLinkState(LinkState.FAILED, "MeshCore radio did not allow notifications ($status). Pair it in Android " +
                        "Bluetooth settings with the PIN shown on the radio, then connect again.")
                }
            }
            done()
        } }
    }
}
