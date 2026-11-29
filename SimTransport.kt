package dev.codesurgen.ruta

import java.util.UUID

/*
 * In-process simulated BLE peripherals, for QA on one emulator (MainActivity `--es sim iqube`) and
 * for host tests (tests/SimEndToEndTest.kt). Pure Kotlin: no android.*, no radio, no network.
 *
 * [SimTransport] is a [GattTransport] whose peer is a [SimPeripheral] in the same process. It answers
 * like BluetoothGatt: one operation at a time (a call while one is pending returns false), every
 * answer arrives later through the injected main-thread timers, and nothing arrives after [close].
 * The adapter on top (IqubeAdapter) is the real one, so the whole link runs end to end: discovery,
 * the G6 check, subscription, telemetry, the write queue and its WritePolicy gate.
 *
 * [Sim] is the process-wide QA switch: while it is off nothing here is reachable from the app, and
 * a simulator address never gets a real Bluetooth transport.
 */

/** The peripheral's handle on one link. */
interface SimLink {
    /** Sends a notification; delivered only while the central is subscribed to [characteristic]. */
    fun notify(characteristic: UUID, value: ByteArray)
    /** The peripheral ends the link (GATT [status]), like a scooter dropping its client. */
    fun drop(status: Int)
}

/** A simulated peripheral. Main thread only. */
interface SimPeripheral {
    val advert: Advert
    /** Its GATT table: service → characteristics (with property bits). */
    val table: Map<UUID, List<GattCharacteristic>>
    /** One line for the Sim chip and Diagnostics. */
    val summary: String
    /** Frames it received, decoded, oldest first (Diagnostics). */
    fun frameLog(): List<String>
    /** A central connects: the GATT status to answer with (0 accepts), or null to never answer. */
    fun onConnect(link: SimLink): Int?
    /** The central wrote the CCCD of [characteristic]. */
    fun onSubscribed(characteristic: UUID)
    /** A write arrived on [characteristic]: the ATT status to answer with. */
    fun onWrite(characteristic: UUID, value: ByteArray): Int
    /** The link ended (either side). */
    fun onDisconnected()
}

class SimTransport(
    private val peer: SimPeripheral,
    private val timers: IqubeTimers,
    /** Delay of every answer (an ATT round trip). */
    private val latencyMs: Long = LATENCY_MS
) : GattTransport {
    private var listener: GattListener? = null
    /** Bumped by [connect] and [close]; answers of an older link are dropped. */
    private var generation = 0
    private var linked = false
    private var discovered = false
    private var busy = false
    private val subscribed = HashSet<UUID>()

    override val services: Map<UUID, List<GattCharacteristic>> get() = if (linked && discovered) peer.table else emptyMap()

    override fun connect(listener: GattListener): Boolean {
        close()
        this.listener = listener
        val attempt = generation
        val link = object : SimLink {
            override fun notify(characteristic: UUID, value: ByteArray) {
                val copy = value.copyOf()
                post(attempt, latencyMs) { if (linked && characteristic in subscribed) it.onNotified(characteristic, copy) }
            }
            override fun drop(status: Int) {
                post(attempt, latencyMs) {
                    if (!linked) return@post
                    reset()
                    peer.onDisconnected()
                    it.onConnectionChanged(false, status)
                }
            }
        }
        post(attempt, CONNECT_MS) {
            val status = peer.onConnect(link) ?: return@post // Never answers: the central's own timeout ends it.
            linked = status == GattTransport.SUCCESS
            it.onConnectionChanged(linked, status)
        }
        return true
    }

    override fun discoverServices(): Boolean = op { discovered = true; it.onServicesDiscovered(GattTransport.SUCCESS) }

    /** The simulated peer keeps the default ATT MTU (iQube spec S7: nothing larger is needed). */
    override fun requestMtu(mtu: Int): Boolean = op { it.onMtuChanged(DEFAULT_MTU, GattTransport.SUCCESS) }

    override fun enableNotifications(service: UUID, characteristic: UUID): Boolean {
        val c = find(service, characteristic) ?: return false
        if (c.properties and (GattTransport.PROPERTY_NOTIFY or GattTransport.PROPERTY_INDICATE) == 0) return false
        return op {
            subscribed += characteristic
            peer.onSubscribed(characteristic)
            it.onNotificationsEnabled(characteristic, GattTransport.SUCCESS)
        }
    }

    override fun read(service: UUID, characteristic: UUID): Boolean {
        val c = find(service, characteristic) ?: return false
        if (c.properties and GattTransport.PROPERTY_READ == 0) return false
        return op { it.onRead(characteristic, ByteArray(0), GattTransport.SUCCESS) }
    }

    override fun write(service: UUID, characteristic: UUID, value: ByteArray): Boolean {
        val c = find(service, characteristic) ?: return false
        if (c.properties and (GattTransport.PROPERTY_WRITE or GattTransport.PROPERTY_WRITE_NO_RESPONSE) == 0) return false
        val copy = value.copyOf()
        return op { it.onWritten(characteristic, peer.onWrite(characteristic, copy)) }
    }

    override fun close() {
        generation++
        listener = null
        if (linked) { reset(); peer.onDisconnected() } else reset()
    }

    private fun reset() {
        linked = false
        discovered = false
        busy = false
        subscribed.clear()
    }

    private fun find(service: UUID, characteristic: UUID): GattCharacteristic? =
        if (linked && discovered) peer.table[service]?.firstOrNull { it.uuid == characteristic } else null

    /** Starts one operation; false while another is pending or the link is down (as BluetoothGatt). */
    private fun op(answer: (GattListener) -> Unit): Boolean {
        if (!linked || busy) return false
        busy = true
        post(generation, latencyMs) { busy = false; if (linked) answer(it) }
        return true
    }

    private fun post(attempt: Int, delayMs: Long, block: (GattListener) -> Unit) {
        timers.schedule(delayMs) { if (attempt == generation) listener?.let(block) }
    }

    companion object {
        const val LATENCY_MS = 20L
        const val CONNECT_MS = 300L
        /** 23 - 3 = 20 bytes of value: one iQube frame. */
        const val DEFAULT_MTU = 23
    }
}

/**
 * The QA simulator switch (MainActivity `--es sim …`), process-wide like [Demo]. Off unless that
 * intent extra turned it on; while off, [advert] and [transport] give nothing, so normal use never
 * sees a simulated scooter, and [isSimAddress] keeps a left-over simulator address off the radio.
 */
object Sim {
    /**
     * The simulated scooter's address: locally administered (first octet 0x02), so it is never a
     * real scooter's public address. Normalised form (PairingRules.normalizeMac).
     */
    const val MAC = "02:51:4D:00:00:01"

    private val listeners = linkedSetOf<() -> Unit>()

    /** The running peripheral; null = the simulator is off. */
    var peripheral: SimPeripheral? = null; private set
    /** Which scenario it runs ("iqube", …), for the chip and logs. */
    var key: String? = null; private set

    val active: Boolean get() = peripheral != null

    /** What the "Sim" chip does (set by the shell). */
    var onChip: (() -> Unit)? = null

    fun start(peripheral: SimPeripheral, key: String) {
        this.peripheral = peripheral
        this.key = key
        changed()
    }

    fun end() {
        if (peripheral == null) return
        peripheral = null
        key = null
        changed()
    }

    /** [mac] is the simulator's address (any spelling), whether or not it is running. */
    fun isSimAddress(mac: String?): Boolean = PairingRules.normalizeMac(mac) == MAC

    /** The running simulator is the scooter at [mac]. */
    fun owns(mac: String?): Boolean = active && isSimAddress(mac)

    /** Its advertisement for the scan list; null while off. */
    fun advert(): Advert? = peripheral?.advert

    /** A transport to the simulated scooter at [mac]; null for any other address or while off. */
    fun transport(mac: String, timers: IqubeTimers): GattTransport? =
        peripheral?.takeIf { isSimAddress(mac) }?.let { SimTransport(it, timers) }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun changed() = listeners.toList().forEach { it() }
}
