package dev.codesurgen.ruta.scootersim

import java.util.UUID

/*
 * ScooterSim's scooter models. Pure Kotlin (no android.*): GattHost.kt puts one of them behind a
 * real BluetoothGattServer, and tools/scootersim/tests run them on the host (`build.sh --test`).
 *
 * A peer is the scooter side of one BLE link: what it advertises, its GATT table, and what it does
 * on connect, subscribe, read and write. It never sees Android types; the host turns its
 * notifications into notify or indicate according to the characteristic's properties.
 */

/** Property bits, the same values as android.bluetooth.BluetoothGattCharacteristic.PROPERTY_*. */
object Prop {
    const val READ = 0x02
    const val WRITE = 0x08
    const val NOTIFY = 0x10
    const val INDICATE = 0x20
}

/** ATT status codes a peer answers writes with. */
object Att {
    const val SUCCESS = 0
    const val READ_NOT_PERMITTED = 0x02
    const val WRITE_NOT_PERMITTED = 0x03
    const val INVALID_LENGTH = 0x0D
}

data class SimChar(val uuid: UUID, val properties: Int)

data class SimService(val uuid: UUID, val characteristics: List<SimChar>)

/** The host's handle on the current link. */
interface PeerLink {
    /** Notifies (or indicates, per the characteristic's properties) when the central subscribed to it. */
    fun send(characteristic: UUID, value: ByteArray)
    /** The scooter ends the link. */
    fun drop()
}

interface ScooterPeer {
    /** "vida" or "iqube…", for the screen and logcat. */
    val mode: String
    /** Advertised local name (the host also sets the adapter name to it). */
    val name: String
    /** Service UUID carried in the advert; null = name only. */
    val advertisedService: UUID?
    val services: List<SimService>

    /** A central connected; false refuses it (the host disconnects it). */
    fun onConnect(link: PeerLink): Boolean
    /** CCCD written: [enabled] = notifications or indications on. */
    fun onSubscribed(characteristic: UUID, enabled: Boolean)
    /** Value of a read, or null when the characteristic is not readable. */
    fun onRead(characteristic: UUID): ByteArray?
    /** A complete write (prepared writes already joined): the ATT status to answer with. */
    fun onWrite(characteristic: UUID, value: ByteArray): Int
    fun onMtu(mtu: Int) {}
    fun onDisconnected()
    /** Ends every timer (the app is stopping or switching mode). */
    fun stop()

    /** One status line: phase, charge, link. */
    val status: String
    /** What the scooter's display shows now, one item per line. */
    val display: List<String>
    /** Recent received frames, decoded, oldest first. */
    fun frames(): List<String>
    /** A handlebar press by name (see [pressNames]); false when unknown or not connected. */
    fun press(name: String): Boolean = false
    val pressNames: List<String> get() = emptyList()
}

fun uuid16(value: Int): UUID = UUID.fromString(String.format("%08x-0000-1000-8000-00805f9b34fb", value))

fun hex(bytes: ByteArray): String = bytes.joinToString(" ") { String.format("%02X", it.toInt() and 0xFF) }

/** Bounded list of recent lines, oldest first. */
class Recent(private val keep: Int = 200) {
    private val lines = ArrayDeque<String>()
    fun add(line: String) { lines.addLast(line); while (lines.size > keep) lines.removeFirst() }
    fun all(): List<String> = lines.toList()
    fun clear() = lines.clear()
}
