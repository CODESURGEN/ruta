package dev.codesurgen.ruta

import java.util.ArrayDeque
import java.util.UUID

/*
 * End-to-end on the host with simulated scooters: advert → BrandRegistry → GattTransport connect →
 * discovery → BrandProfile.validate → subscriptions → writes through the brand's WritePolicy. The
 * peers are synthetic GATT tables (no real captures); [SimulatedGatt] answers like BluetoothGatt:
 * one operation at a time, each with a later callback.
 */

private const val SUCCESS = GattTransport.SUCCESS
private const val NOTIFY = GattTransport.PROPERTY_NOTIFY
private const val READ = GattTransport.PROPERTY_READ
private const val WRITE = GattTransport.PROPERTY_WRITE
private const val INDICATE = GattTransport.PROPERTY_INDICATE
/** Synthetic stand-in for Hero's stats service (service four). */
private val STATS_SERVICE = UUID.fromString("00000000-0000-4000-8000-0000000000f4")

/** A scripted peer. Events queue up and are delivered by [drain], like main-thread posts. */
private class SimulatedGatt(
    private val table: Map<UUID, List<GattCharacteristic>>,
    private val acceptsConnection: Boolean = true,
    /** Drop the link right after this many completed operations (-1 = never). */
    private val dropAfterOps: Int = -1
) : GattTransport {
    private val events = ArrayDeque<(GattListener) -> Unit>()
    private var listener: GattListener? = null
    private var connected = false
    private var discovered = false
    private var busy = false
    private var ops = 0
    val written = ArrayList<Pair<UUID, ByteArray>>()
    val subscribed = LinkedHashSet<UUID>()

    override val services: Map<UUID, List<GattCharacteristic>> get() = if (discovered) table else emptyMap()

    override fun connect(listener: GattListener): Boolean {
        this.listener = listener
        events += { it.onConnectionChanged(acceptsConnection, if (acceptsConnection) SUCCESS else 133) }
        connected = acceptsConnection
        return true
    }

    private fun start(event: (GattListener) -> Unit): Boolean {
        if (!connected || busy) return false
        busy = true
        events += { l -> busy = false; ops++; event(l); if (ops == dropAfterOps) { connected = false; l.onConnectionChanged(false, 8) } }
        return true
    }

    private fun find(service: UUID, characteristic: UUID) = table[service]?.firstOrNull { it.uuid == characteristic }

    override fun discoverServices() = start { discovered = true; it.onServicesDiscovered(SUCCESS) }
    override fun requestMtu(mtu: Int) = start { it.onMtuChanged(minOf(mtu, 247), SUCCESS) }

    override fun enableNotifications(service: UUID, characteristic: UUID): Boolean {
        val c = find(service, characteristic) ?: return false
        if (c.properties and (NOTIFY or INDICATE) == 0) return false
        return start { subscribed += characteristic; it.onNotificationsEnabled(characteristic, SUCCESS) }
    }

    override fun read(service: UUID, characteristic: UUID): Boolean {
        val c = find(service, characteristic) ?: return false
        if (c.properties and READ == 0) return false
        return start { it.onRead(characteristic, byteArrayOf(1), SUCCESS) }
    }

    override fun write(service: UUID, characteristic: UUID, value: ByteArray): Boolean {
        val c = find(service, characteristic) ?: return false
        if (c.properties and WRITE == 0) return false
        val copy = value.copyOf()
        return start { written += characteristic to copy; it.onWritten(characteristic, SUCCESS) }
    }

    /** The peer sends a notification on a subscribed characteristic. */
    fun notify(characteristic: UUID, value: ByteArray) {
        if (characteristic in subscribed) events += { it.onNotified(characteristic, value.copyOf()) }
    }

    override fun close() { connected = false; listener = null; events.clear() }

    fun drain() {
        while (true) {
            val event = events.pollFirst() ?: return
            val l = listener ?: return
            event(l)
        }
    }
}

/** What the simple driver below saw, in order. */
private class Trace : GattListener {
    val lines = ArrayList<String>()
    var connected = false
    var discovered = false
    val notified = ArrayList<Pair<UUID, ByteArray>>()
    override fun onConnectionChanged(connected: Boolean, status: Int) { this.connected = connected; lines += "link ${if (connected) "up" else "down"} ($status)" }
    override fun onServicesDiscovered(status: Int) { discovered = status == SUCCESS; lines += "discovered" }
    override fun onMtuChanged(mtu: Int, status: Int) { lines += "mtu $mtu" }
    override fun onNotificationsEnabled(characteristic: UUID, status: Int) { lines += "notify ${short(characteristic)}" }
    override fun onRead(characteristic: UUID, value: ByteArray, status: Int) { lines += "read ${short(characteristic)}" }
    override fun onWritten(characteristic: UUID, status: Int) { lines += "wrote ${short(characteristic)}" }
    override fun onNotified(characteristic: UUID, value: ByteArray) { notified += characteristic to value; lines += "frame ${short(characteristic)}" }
}

private fun short(uuid: UUID) = uuid.toString().substring(4, 8)

/** Outcome of [session]. */
private data class Session(val profile: BrandProfile?, val trace: Trace, val refused: List<String>)

/**
 * A minimal brand-neutral session: identify the advert, connect, discover, validate the GATT table
 * against the matched profile (nothing is written when it fails), then try [writes] through the
 * profile's [WritePolicy] (refused ones never reach the radio).
 */
private fun session(ad: Advert, gatt: SimulatedGatt, experimentalOn: Boolean, subscribe: List<Pair<UUID, UUID>>,
                    writes: List<Triple<UUID, UUID, ByteArray>>): Session {
    val trace = Trace()
    val match = BrandRegistry.identify(ad, experimentalOn) ?: return Session(null, trace, emptyList())
    val profile = match.profile
    check(gatt.connect(trace)); gatt.drain()
    if (!trace.connected) return Session(profile, trace, emptyList())
    check(gatt.discoverServices()); gatt.drain()
    if (!trace.connected) { gatt.close(); return Session(profile, trace, emptyList()) }
    if (!profile.validate(gatt.services.uuidTable())) {
        trace.lines += "not supported"
        gatt.close()
        return Session(profile, trace, emptyList())
    }
    for ((service, characteristic) in subscribe) { check(gatt.enableNotifications(service, characteristic)); gatt.drain() }
    val refused = ArrayList<String>()
    for ((service, characteristic, bytes) in writes) {
        val frame = runCatching { profile.writes.checked(OutFrame(characteristic, bytes)) }.getOrNull()
        if (frame == null) { refused += short(characteristic); continue }
        check(gatt.write(service, frame.characteristic, frame.bytes)) { "write ${short(characteristic)} did not start" }
        gatt.drain()
    }
    return Session(profile, trace, refused)
}

private fun heroTable(): Map<UUID, List<GattCharacteristic>> = mapOf(
    Tcu.INFO_SERVICE to listOf(
        GattCharacteristic(Tcu.TCU_INFO, READ), GattCharacteristic(Tcu.OS_INFO, WRITE),
        GattCharacteristic(Tcu.PHONE_HEARTBEAT, WRITE), GattCharacteristic(Tcu.TCU_HEARTBEAT, NOTIFY),
        GattCharacteristic(Tcu.VEHICLE_STATE, READ or NOTIFY)
    ),
    STATS_SERVICE to listOf(GattCharacteristic(Tcu.STATS_REQUEST, WRITE), GattCharacteristic(Tcu.STATS_UPDATE, NOTIFY)),
    Tcu.ICBT_SERVICE to listOf(GattCharacteristic(Tcu.PHONE_STATE, WRITE), GattCharacteristic(Tcu.NAV_INFO, WRITE),
        GattCharacteristic(Tcu.ICBT_CONTROL, READ or INDICATE)),
    // Hero service two is present on the scooter; Ruta must never write it.
    Tcu.COMMAND_SERVICE to (0x0201..0x0203).map { GattCharacteristic(Tcu.uuid16(it), WRITE or NOTIFY) }
)

private fun iqubeTable(): Map<UUID, List<GattCharacteristic>> = mapOf(
    IqubeProfile.SERVICE to listOf(GattCharacteristic(IqubeProfile.NOTIFY, NOTIFY), GattCharacteristic(IqubeProfile.WRITE, WRITE))
)

fun main() {
    heroEndToEnd()
    iqubeEndToEnd()
    otherTvsModel()
    experimentalOff()
    linkDrops()
    println("SimulatedGattTest: all checks passed")
}

private fun heroEndToEnd() {
    val gatt = SimulatedGatt(heroTable())
    val heartbeat = Tcu.heartbeat(1)
    val result = session(
        Advert("00:11:22:33:44:55", "HMC_000000", -55), gatt, experimentalOn = false,
        subscribe = listOf(Tcu.INFO_SERVICE to Tcu.TCU_HEARTBEAT, STATS_SERVICE to Tcu.STATS_UPDATE),
        writes = listOf(
            Triple(Tcu.INFO_SERVICE, Tcu.PHONE_HEARTBEAT, heartbeat),
            Triple(Tcu.COMMAND_SERVICE, Tcu.uuid16(0x0201), byteArrayOf(1)),
            Triple(Tcu.COMMAND_SERVICE, Tcu.uuid16(0x0203), byteArrayOf(1)),
            Triple(STATS_SERVICE, Tcu.STATS_REQUEST, Tcu.statsRequest(Tcu.TAG_BMS, true, 200))
        )
    )
    check(result.profile === HeroVidaProfile)
    check(HeroVidaProfile.validate(heroTable().uuidTable()) && !IqubeProfile.validate(heroTable().uuidTable()))
    check(result.refused == listOf("0201", "0203")) { result.refused }
    check(gatt.written.map { it.first } == listOf(Tcu.PHONE_HEARTBEAT, Tcu.STATS_REQUEST))
    check(gatt.written.none { it.first in (0x0201..0x0203).map(Tcu::uuid16) })
    check(gatt.written.first().second.contentEquals(heartbeat))
    check(result.trace.lines == listOf("link up (0)", "discovered", "notify 0104", "notify 0402", "wrote 0103", "wrote 0401")) { result.trace.lines }
    // The scooter streams once subscribed; an unsubscribed characteristic stays silent.
    gatt.notify(Tcu.TCU_HEARTBEAT, byteArrayOf(0, 7)); gatt.notify(Tcu.VEHICLE_STATE, byteArrayOf(0)); gatt.drain()
    check(result.trace.notified.map { it.first } == listOf(Tcu.TCU_HEARTBEAT))
    check(Tcu.heartbeatValue(result.trace.notified.single().second) == 7)
}

private fun iqubeEndToEnd() {
    val gatt = SimulatedGatt(iqubeTable())
    val vehicleControl = ByteArray(20).also { it[0] = 0x5A; it[1] = 0xF1.toByte(); it[19] = 0xFF.toByte() }
    val result = session(
        Advert("00:11:22:33:44:56", "TVSiQUBETEST00", -60, listOf(IqubeProfile.SERVICE)), gatt, experimentalOn = true,
        subscribe = listOf(IqubeProfile.SERVICE to IqubeProfile.NOTIFY),
        writes = listOf(Triple(IqubeProfile.SERVICE, IqubeProfile.WRITE, vehicleControl))
    )
    check(result.profile === IqubeProfile)
    check(IqubeProfile.validate(iqubeTable().uuidTable()) && !HeroVidaProfile.validate(iqubeTable().uuidTable()))
    // P0a: listen only. Nothing at all reaches the scooter, vehicle control least of all.
    check(result.refused == listOf("5352") && gatt.written.isEmpty())
    check(result.trace.lines == listOf("link up (0)", "discovered", "notify 5354"))
    // No MTU request is needed: a 20-byte frame fits the default MTU (spec S7).
    val frame = ByteArray(20).also { it[0] = 0x5A; it[1] = 0x10; it[19] = 0xFF.toByte() }
    gatt.notify(IqubeProfile.NOTIFY, frame); gatt.drain()
    check(result.trace.notified.single().second.contentEquals(frame))
}

/** Critic 11: a TVS model with another GATT layout is matched by name only and then not supported. */
private fun otherTvsModel() {
    val other = mapOf(UUID.fromString("00000000-0000-4000-8000-0000000000aa") to listOf(GattCharacteristic(UUID.fromString("00000000-0000-4000-8000-0000000000ab"), WRITE or NOTIFY)))
    val gatt = SimulatedGatt(other)
    val ad = Advert("00:11:22:33:44:57", "TVS NTORQ TEST", -60)
    val match = BrandRegistry.identify(ad, experimentalOn = true)!!
    check(!match.claimed && match.chip == "TVS (unverified)")
    val result = session(ad, gatt, experimentalOn = true, subscribe = emptyList(), writes = emptyList())
    check(result.trace.lines == listOf("link up (0)", "discovered", "not supported") && gatt.written.isEmpty())
}

private fun experimentalOff() {
    val gatt = SimulatedGatt(iqubeTable())
    val result = session(Advert("00:11:22:33:44:58", "TVSiQUBETEST00", -60, listOf(IqubeProfile.SERVICE)), gatt, experimentalOn = false,
        subscribe = emptyList(), writes = emptyList())
    check(result.profile == null && result.trace.lines.isEmpty()) // Never even connected.
}

private fun linkDrops() {
    // Refused connection (GATT 133).
    val refused = session(Advert("00:11:22:33:44:59", "HMC_000000", -90), SimulatedGatt(heroTable(), acceptsConnection = false),
        experimentalOn = false, subscribe = emptyList(), writes = emptyList())
    check(refused.trace.lines == listOf("link down (133)"))
    // Drops right after discovery: nothing is validated or written on a dead link.
    val gatt = SimulatedGatt(heroTable(), dropAfterOps = 1)
    val dropped = session(Advert("00:11:22:33:44:59", "HMC_000000", -90), gatt, experimentalOn = false,
        subscribe = emptyList(), writes = emptyList())
    check(dropped.trace.lines == listOf("link up (0)", "discovered", "link down (8)")) { dropped.trace.lines }
    check(gatt.written.isEmpty() && !gatt.write(Tcu.INFO_SERVICE, Tcu.PHONE_HEARTBEAT, byteArrayOf(0)))
}
