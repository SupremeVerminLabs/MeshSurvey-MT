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
import meshsurvey.core.radio.LinkState
import meshsurvey.core.sources.ReceiveTransport
import meshsurvey.core.sources.SourceTransport
import java.util.UUID

/**
 * Bluetooth LE for passive sources (docs/SOURCES.md): a BLE KISS TNC or handheld (the BLE KISS service Mobilinkd and several
 * APRS handhelds offer), an RNode or a custom board on the Nordic UART service. It subscribes to the device's transmit
 * characteristic and only listens: it never writes a characteristic. The one write Android needs to subscribe is the standard
 * notification switch (the CCCD descriptor), which changes nothing on the device. Android shows its own pairing dialog when a
 * device requires bonding; subscribing is retried while that dialog is open.
 */
@SuppressLint("MissingPermission")
class BleReceive(private val ctx: Context, private val address: String, private val name: String) : ReceiveTransport {
    companion object {
        val KISS_SERVICE: UUID = UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb")
        val KISS_TX: UUID = UUID.fromString("00000003-ba2a-46c9-ae49-01b0961f68bb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val SUBSCRIBE_TRIES = 15
    }

    override val transport = SourceTransport.BLE
    override val description = "Bluetooth $name"
    private val h = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var listener: ReceiveTransport.Listener? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var tries = 0
    @Volatile private var closed = false

    override fun start(listener: ReceiveTransport.Listener) {
        this.listener = listener
        listener.onState(LinkState.CONNECTING, description)
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) { listener.onState(LinkState.FAILED, "Bluetooth is off"); return }
        gatt = try { adapter.getRemoteDevice(address).connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE) }
            catch (e: Exception) { listener.onState(LinkState.FAILED, e.message ?: "Could not connect"); null }
    }

    override fun close() {
        closed = true
        h.removeCallbacksAndMessages(null)
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null
    }

    private fun main(block: () -> Unit) = h.post { if (!closed) block() }

    @Suppress("DEPRECATION")
    private fun subscribe() {
        val g = gatt ?: return
        val c = notifyChar ?: return
        tries++
        val ok = runCatching {
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CCCD) ?: return@runCatching false
            val v = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS else { d.value = v; g.writeDescriptor(d) }
        }.getOrDefault(false)
        if (!ok) {
            if (tries >= SUBSCRIBE_TRIES) listener?.onState(LinkState.FAILED, "Could not turn on notifications from the device")
            else h.postDelayed({ if (!closed) subscribe() }, 3000)     // give Android's pairing dialog time
        }
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> main { if (!g.requestMtu(247)) g.discoverServices() }
                BluetoothProfile.STATE_DISCONNECTED -> main {
                    // free the GATT client: Android allows only a few, and new connections fail (status 133) once they run out (review N4)
                    runCatching { g.close() }; if (g == gatt) gatt = null
                    listener?.onState(LinkState.DISCONNECTED, "Bluetooth connection ended")
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { main { g.discoverServices() } }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main {
                val c = g.getService(KISS_SERVICE)?.getCharacteristic(KISS_TX)
                    ?: g.getService(BleLink.NUS_SERVICE)?.getCharacteristic(BleLink.NUS_TX)
                if (c == null) {
                    listener?.onState(LinkState.FAILED, "This device offers neither the BLE KISS service nor the Nordic UART service")
                    return@main
                }
                notifyChar = c
                subscribe()
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main {
                if (status == BluetoothGatt.GATT_SUCCESS) listener?.onState(LinkState.CONNECTED, description)
                else if (tries < SUBSCRIBE_TRIES) h.postDelayed({ if (!closed) subscribe() }, 3000)
                else listener?.onState(LinkState.FAILED, "Could not turn on notifications from the device")
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val copy = value.copyOf()
            main { listener?.onBytes(copy, copy.size) }
        }

        @Deprecated("Android 12 and older")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return       // the overload above gets it
            val copy = c.value?.copyOf() ?: return
            main { listener?.onBytes(copy, copy.size) }
        }
    }
}
