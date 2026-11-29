package dev.codesurgen.ruta

import java.util.UUID

/*
 * GATT seam: the radio operations a brand adapter needs, without Android
 * types, so connection logic written against it runs on the host with a simulated peer (see
 * tests/SimulatedGattTest.kt) and on the phone with AndroidGattTransport. Every operation names its
 * service, so an adapter can only reach characteristics of the services it asks for. One operation
 * at a time: start the next after the previous one's callback, as with BluetoothGatt.
 *
 * Hero Vida's ScooterConnection keeps its own BluetoothGatt code unchanged; new brand adapters
 * (P1) are written against this interface.
 */

/** One discovered characteristic: its UUID and GATT property bits ([GattTransport.PROPERTY_NOTIFY], …). */
data class GattCharacteristic(val uuid: UUID, val properties: Int)

/** Peer events, delivered on the main thread in the order the radio reported them. [status] 0 = success. */
interface GattListener {
    fun onConnectionChanged(connected: Boolean, status: Int)
    fun onServicesDiscovered(status: Int)
    fun onMtuChanged(mtu: Int, status: Int)
    fun onNotificationsEnabled(characteristic: UUID, status: Int)
    fun onRead(characteristic: UUID, value: ByteArray, status: Int)
    fun onWritten(characteristic: UUID, status: Int)
    fun onNotified(characteristic: UUID, value: ByteArray)
}

/** One link to one peer. Each call returns false when the operation could not start (no callback follows). */
interface GattTransport {
    /** Opens the link; [listener] gets every event until [close]. */
    fun connect(listener: GattListener): Boolean
    fun discoverServices(): Boolean
    /** After discovery: service UUID → its characteristics. Empty before. */
    val services: Map<UUID, List<GattCharacteristic>>
    fun requestMtu(mtu: Int): Boolean
    /** Turns on notifications (or indications) of [characteristic] in [service] and writes its CCCD. */
    fun enableNotifications(service: UUID, characteristic: UUID): Boolean
    fun read(service: UUID, characteristic: UUID): Boolean
    /** With response unless the characteristic only allows writes without one. */
    fun write(service: UUID, characteristic: UUID, value: ByteArray): Boolean
    /** Ends the link; no event follows. Safe to call twice. */
    fun close()

    companion object {
        const val SUCCESS = 0
        // android.bluetooth.BluetoothGattCharacteristic.PROPERTY_*, repeated so this file stays pure.
        const val PROPERTY_READ = 0x02
        const val PROPERTY_WRITE_NO_RESPONSE = 0x04
        const val PROPERTY_WRITE = 0x08
        const val PROPERTY_NOTIFY = 0x10
        const val PROPERTY_INDICATE = 0x20
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

/** Service → characteristic UUIDs, the shape [BrandProfile.validate] takes. */
fun Map<UUID, List<GattCharacteristic>>.uuidTable(): Map<UUID, Set<UUID>> = mapValues { (_, list) -> list.map { it.uuid }.toSet() }
