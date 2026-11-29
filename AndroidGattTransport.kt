package dev.codesurgen.ruta

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

/**
 * [GattTransport] on a real BluetoothGatt (LE transport, no auto-connect). Callbacks are copied and
 * posted to the main thread; none arrive after [close]. Same API-level branches as
 * ScooterConnection's own GATT code. Callers check BLUETOOTH_CONNECT before [connect].
 */
@SuppressLint("MissingPermission")
class AndroidGattTransport(context: Context, private val device: BluetoothDevice) : GattTransport {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var listener: GattListener? = null
    /** Bumped by [close]; callbacks of an older link are dropped. */
    private var generation = 0

    override val services: Map<UUID, List<GattCharacteristic>>
        get() = gatt?.services.orEmpty().associate { service ->
            service.uuid to service.characteristics.map { GattCharacteristic(it.uuid, it.properties) }
        }

    override fun connect(listener: GattListener): Boolean {
        close()
        this.listener = listener
        val attempt = generation
        gatt = try { device.connectGatt(app, false, callback(attempt), BluetoothDevice.TRANSPORT_LE) } catch (_: Exception) { null }
        return gatt != null
    }

    override fun discoverServices(): Boolean = gatt?.discoverServices() ?: false

    override fun requestMtu(mtu: Int): Boolean = gatt?.requestMtu(mtu) ?: false

    override fun enableNotifications(service: UUID, characteristic: UUID): Boolean {
        val g = gatt ?: return false
        val c = characteristic(service, characteristic) ?: return false
        val d = c.getDescriptor(GattTransport.CCCD) ?: return false
        val value = when {
            c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else -> return false
        }
        if (!g.setCharacteristicNotification(c, true)) return false
        return if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, value) == BluetoothGatt.GATT_SUCCESS
        else @Suppress("DEPRECATION") run { d.value = value; g.writeDescriptor(d) }
    }

    override fun read(service: UUID, characteristic: UUID): Boolean {
        val g = gatt ?: return false
        return characteristic(service, characteristic)?.let(g::readCharacteristic) ?: false
    }

    override fun write(service: UUID, characteristic: UUID, value: ByteArray): Boolean {
        val g = gatt ?: return false
        val c = characteristic(service, characteristic) ?: return false
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0 &&
            c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, value.copyOf(), type) == BluetoothGatt.GATT_SUCCESS
        else @Suppress("DEPRECATION") run { c.writeType = type; c.value = value.copyOf(); g.writeCharacteristic(c) }
    }

    override fun close() {
        generation++
        main.removeCallbacksAndMessages(null)
        listener = null
        val g = gatt ?: return
        gatt = null
        runCatching { g.disconnect() }; runCatching { g.close() }
    }

    private fun characteristic(service: UUID, characteristic: UUID): BluetoothGattCharacteristic? =
        gatt?.getService(service)?.getCharacteristic(characteristic)

    private fun callback(attempt: Int) = object : BluetoothGattCallback() {
        private fun post(block: (GattListener) -> Unit) {
            main.post { if (attempt == generation) listener?.let(block) }
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) =
            post { it.onConnectionChanged(newState == BluetoothProfile.STATE_CONNECTED, status) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = post { it.onServicesDiscovered(status) }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = post { it.onMtuChanged(mtu, status) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            val uuid = d.characteristic.uuid
            post { it.onNotificationsEnabled(uuid, status) }
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            val uuid = c.uuid
            post { it.onWritten(uuid, status) }
        }
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            val uuid = c.uuid; val copy = value.copyOf()
            post { it.onRead(uuid, copy, status) }
        }
        @Deprecated("Called on API < 33 only")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            val uuid = c.uuid
            @Suppress("DEPRECATION") val copy = c.value?.copyOf() ?: ByteArray(0)
            post { it.onRead(uuid, copy, status) }
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val uuid = c.uuid; val copy = value.copyOf()
            post { it.onNotified(uuid, copy) }
        }
        @Deprecated("Called on API < 33 only")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val uuid = c.uuid
            @Suppress("DEPRECATION") val copy = c.value?.copyOf() ?: ByteArray(0)
            post { it.onNotified(uuid, copy) }
        }
    }
}
