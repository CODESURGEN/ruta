package dev.codesurgen.ruta

import java.time.LocalTime
import java.util.ArrayDeque
import java.util.UUID

/*
 * IqubeAdapter end to end on the host: a fake GattTransport (synthetic GATT table, no captures) and
 * virtual time. Checks the S4 session (no writes in the first 5 s), telemetry -> snapshot, the radio
 * allowlist, liveness and reconnect backoff (K9, K10), the parked policy (K11), buttons (§8) and the
 * cluster frames and cadences (K3-K8). Synthetic identifiers only.
 */

private const val MAC = "00:11:22:33:44:56"
private const val OK = GattTransport.SUCCESS

/** Virtual main-thread clock: [advance] runs due tasks in time order. */
private class VirtualTimers : IqubeTimers {
    private class Task(val at: Long, val seq: Long, val run: () -> Unit) { var cancelled = false }
    private var time = 0L
    private var seq = 0L
    private val tasks = ArrayList<Task>()
    override fun now() = time
    override fun schedule(delayMs: Long, task: () -> Unit): () -> Unit {
        val t = Task(time + delayMs, seq++, task)
        tasks += t
        return { t.cancelled = true }
    }
    fun advance(ms: Long, between: () -> Unit = {}) {
        val end = time + ms
        while (true) {
            val next = tasks.filter { !it.cancelled && it.at <= end }.minWithOrNull(compareBy({ it.at }, { it.seq })) ?: break
            tasks.remove(next)
            time = next.at
            next.run()
            between()
        }
        time = end
    }
}

/** A scripted iQube peer; events are delivered by [drain] like main-thread posts. */
private class FakeIqube(
    val table: Map<UUID, List<GattCharacteristic>> = iqubeGatt(),
    val accepts: Boolean = true,
    /** Answer writes (onWritten) at all. */
    val acksWrites: Boolean = true
) : GattTransport {
    private val pending = ArrayDeque<(GattListener) -> Unit>()
    var listener: GattListener? = null
    var connected = false
    var discovered = false
    var closed = false
    var mtuRequested = false
    val written = ArrayList<ByteArray>()
    val writtenTo = ArrayList<UUID>()
    val subscribed = LinkedHashSet<UUID>()

    override val services get() = if (discovered) table else emptyMap()
    override fun connect(listener: GattListener): Boolean {
        this.listener = listener
        pending += { it.onConnectionChanged(accepts, if (accepts) OK else 133) }
        connected = accepts
        return true
    }
    override fun discoverServices(): Boolean { pending += { discovered = true; it.onServicesDiscovered(OK) }; return connected }
    override fun requestMtu(mtu: Int): Boolean { mtuRequested = true; return false }
    override fun enableNotifications(service: UUID, characteristic: UUID): Boolean {
        if (table[service]?.any { it.uuid == characteristic } != true) return false
        pending += { subscribed += characteristic; it.onNotificationsEnabled(characteristic, OK) }
        return true
    }
    override fun read(service: UUID, characteristic: UUID) = false
    override fun write(service: UUID, characteristic: UUID, value: ByteArray): Boolean {
        if (!connected) return false
        written += value.copyOf(); writtenTo += characteristic
        if (acksWrites) pending += { it.onWritten(characteristic, OK) }
        return true
    }
    override fun close() { closed = true; connected = false; pending.clear() }

    fun send(frame: ByteArray) { if (IqubeProfile.NOTIFY in subscribed && connected) pending += { it.onNotified(IqubeProfile.NOTIFY, frame.copyOf()) } }
    fun drop(status: Int = 8) { if (connected) { connected = false; pending += { it.onConnectionChanged(false, status) } } }
    fun drain() {
        while (true) {
            val event = pending.pollFirst() ?: return
            val l = listener ?: return
            if (closed) return
            event(l)
        }
    }
    fun kinds(): List<IqubeKind?> = written.map { IqubeCodec.kindOf(it) }
}

private fun iqubeGatt(): Map<UUID, List<GattCharacteristic>> = mapOf(
    IqubeProfile.SERVICE to listOf(
        GattCharacteristic(IqubeProfile.NOTIFY, GattTransport.PROPERTY_NOTIFY),
        GattCharacteristic(IqubeProfile.WRITE, GattTransport.PROPERTY_WRITE)
    )
)

private class Recorder : VehicleEvents {
    val statuses = ArrayList<String>()
    val logs = ArrayList<String>()
    val telemetry = ArrayList<TelemetryEvent>()
    var connected = 0
    val ended = ArrayList<Boolean>()
    val frames = ArrayList<Pair<Char, ByteArray>>()
    override fun status(text: String) { statuses += text }
    override fun log(line: String) { logs += line }
    override fun telemetry(event: TelemetryEvent) { telemetry += event }
    override fun connected() { connected++ }
    override fun ended(linkLost: Boolean) { ended += linkLost }
    override fun frame(direction: Char, bytes: ByteArray) { frames += direction to bytes.copyOf() }
}

/** A harness: adapter + peers (a new FakeIqube per connection attempt) + clock. */
private class Rig(
    val savedBrand: Brand? = Brand.TVS_IQUBE,
    val peer: () -> FakeIqube = { FakeIqube() },
    val time: LocalTime = LocalTime.of(9, 5, 30),
    val unverified: IqubeUnverifiedFrames? = null
) {
    val timers = VirtualTimers()
    val events = Recorder()
    val peers = ArrayList<FakeIqube>()
    var radioOn = true
    val adapter = IqubeAdapter(events, { if (radioOn) peer().also { peers += it } else null }, timers, { savedBrand }, { time }, { 1_700_000_000_000L + timers.now() }, unverified)
    val gatt: FakeIqube get() = peers.last()
    fun drain() { peers.lastOrNull()?.drain() }
    /** Advances time, delivering peer events after every timer. */
    fun advance(ms: Long) { drain(); timers.advance(ms) { drain() }; drain() }
    fun connect() { adapter.connect(MAC, pin = "1234"); drain() }
    /** Streams a frame every [everyMs] for [ms]. */
    fun stream(frame: ByteArray, ms: Long, everyMs: Long = 333) {
        var left = ms
        while (left > 0) { gatt.send(frame); val step = minOf(everyMs, left); advance(step); left -= step }
    }
}

private fun inbound(head: String, fill: Int = 0): ByteArray {
    val h = head.trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()
    return h + ByteArray(19 - h.size) { fill.toByte() } + byteArrayOf(0xFF.toByte())
}

private val SOC_RANGE = inbound("5A 13 3C 02 58")
private val ODO = inbound("5A 10 00 00 30 39")
private val IGN_ON = inbound("5A 11 00 00 00 01 3C")
private val IGN_OFF = inbound("5A 11 00 00 00 00 3C")

fun main() {
    connectFlow()
    streamsWithoutWrites()
    keepaliveWhenSilent()
    heartbeatOff()
    unsupportedTable()
    refusesOtherBrands()
    connectTimeout()
    liveness()
    chargerStorm()
    parkedPolicy()
    parkedDropEnds()
    silentLinksGiveUp()
    anotherScooterStartsClean()
    forgottenScooterStartsClean()
    buttons()
    clusterFrames()
    repushedCuesKeepTheirLimits()
    navAndSweepStayOff()
    allowlistRefusal()
    println("IqubeAdapterTest: all checks passed")
}

/** S3/S4/G4/G6: connect -> discover -> notify -> READY; no MTU request (S7); no write in the first 5 s. */
private fun connectFlow() {
    val rig = Rig()
    rig.connect()
    check(rig.adapter.phase == LinkPhase.READY && rig.events.connected == 1) { rig.events.statuses }
    check(rig.gatt.subscribed == setOf(IqubeProfile.NOTIFY) && !rig.gatt.mtuRequested)
    check(rig.adapter.address == MAC && rig.adapter.profile === IqubeProfile)
    check(rig.events.logs.any { "write properties 0x08" in it }) // G5 logged
    // Cluster content arriving during the listen window waits.
    rig.adapter.setFeatures(nav = true, music = true, calls = true, messages = true, handlebar = true)
    rig.adapter.cluster.music(MusicCue("Blue Sky", "Nila", playing = true, volumePercent = null, progress = null))
    rig.adapter.cluster.call(CallCue(CallState(CallPhase.RINGING, name = "Asha"), "Asha"))
    rig.stream(SOC_RANGE, 4_900)
    check(rig.gatt.written.isEmpty()) { "wrote during the listen window: ${rig.gatt.kinds()}" }
    check(rig.events.frames.none { it.first == '>' })
    rig.adapter.disconnect()
    check(rig.adapter.phase == LinkPhase.IDLE && rig.gatt.closed && rig.events.ended == listOf(false))
    check(rig.events.statuses.last().startsWith("Disconnected"))
}

/** U2 answered "yes": a streaming scooter gets zero writes; telemetry -> neutral events and snapshot. */
private fun streamsWithoutWrites() {
    val rig = Rig()
    rig.connect()
    rig.adapter.setFeatures(nav = false, music = false, calls = false, messages = false, handlebar = true)
    repeat(60) { i -> rig.gatt.send(listOf(SOC_RANGE, ODO, IGN_ON)[i % 3]); rig.advance(333) }
    check(rig.gatt.written.isEmpty()) { "${rig.gatt.kinds()}" }
    val t = rig.events.telemetry
    check(t.any { it is TelemetryEvent.Battery && it.reading.value == 60.0 && it.reading.pack == 0 && it.reading.metric == Metric.SOC })
    check(TelemetryEvent.RangeKm(60.0) in t && TelemetryEvent.OdometerKm(1234.5) in t)
    check(TelemetryEvent.Status(VehicleStatus(ignitionOn = true)) in t && TelemetryEvent.DriveStateChanged(DriveState.DRIVE) in t)
    check(t.count { it is TelemetryEvent.RangeKm } == 1) // only on change
    val snap = rig.adapter.snapshot!!
    check(snap.brand == Brand.TVS_IQUBE && snap.socPercent == 60.0 && snap.packs.size == 1 && snap.packs[0].soc == 60.0)
    check(snap.rangeKm == 60.0 && snap.rangeSource == RangeSource.SCOOTER && snap.odometerKm == 1234.5)
    check(snap.status.ignitionOn == true && snap.drive == DriveState.DRIVE && snap.healthPercent == null && snap.temperatureC == null)
    check(rig.events.frames.all { it.first == '<' })
}

/** S4/H3/K1: silent for 5 s -> heartbeat every 2 s (hello withheld: H1 not verified). Uses the phone's time. */
private fun keepaliveWhenSilent() {
    val rig = Rig()
    rig.connect()
    rig.advance(4_999)
    check(rig.gatt.written.isEmpty())
    rig.advance(1_001) // tick at 5 s
    check(rig.gatt.kinds() == listOf(IqubeKind.HEARTBEAT)) { "${rig.gatt.kinds()}" }
    check(rig.gatt.written[0].contentEquals(IqubeCodec.heartbeat(9, 5, 30)) && rig.gatt.writtenTo.all { it == IqubeProfile.WRITE })
    check(rig.events.logs.any { "Hello not sent" in it } && rig.gatt.kinds().none { it == IqubeKind.HELLO })
    // The scooter starts streaming: heartbeats continue every 2 s (S5), only heartbeats.
    rig.stream(SOC_RANGE, 6_000)
    check(rig.gatt.kinds().all { it == IqubeKind.HEARTBEAT } && rig.gatt.written.size in 3..5) { "${rig.gatt.kinds()}" }
    check(rig.events.frames.filter { it.first == '>' }.size == rig.gatt.written.size)
}

/** Critic 7: with the clock setting off, the link stays write-free even when silent. */
private fun heartbeatOff() {
    val rig = Rig()
    rig.adapter.heartbeatAllowed = false
    rig.connect()
    rig.advance(9_000)
    check(rig.gatt.written.isEmpty() && rig.events.logs.any { "Scooter clock is off" in it })
}

/** G6: a TVS with another layout is "not supported" and nothing is written or subscribed. */
private fun unsupportedTable() {
    val other = mapOf(UUID.fromString("00000000-0000-4000-8000-0000000000aa") to listOf(GattCharacteristic(UUID.fromString("00000000-0000-4000-8000-0000000000ab"), GattTransport.PROPERTY_WRITE or GattTransport.PROPERTY_NOTIFY)))
    val rig = Rig(peer = { FakeIqube(table = other) })
    rig.connect()
    check(rig.adapter.phase == LinkPhase.IDLE && rig.events.connected == 0 && rig.gatt.closed)
    check(rig.gatt.written.isEmpty() && rig.gatt.subscribed.isEmpty())
    check(rig.events.statuses.last().contains("isn't supported yet") && rig.events.ended == listOf(false))
    rig.advance(60_000)
    check(rig.peers.size == 1) // no reconnect
}

/** Second line after the shell's adapterFor: a saved Vida is never driven by the iQube adapter. */
private fun refusesOtherBrands() {
    val rig = Rig(savedBrand = Brand.HERO_VIDA)
    rig.connect()
    check(rig.peers.isEmpty() && rig.events.ended == listOf(false) && rig.adapter.phase == LinkPhase.IDLE)
    // An unsaved MAC (onboarding before save) is allowed.
    val fresh = Rig(savedBrand = null)
    fresh.connect()
    check(fresh.adapter.phase == LinkPhase.READY)
    // Bluetooth off: no transport.
    val off = Rig().apply { radioOn = false }
    off.connect()
    check(off.adapter.phase == LinkPhase.IDLE && off.events.statuses.last().contains("Bluetooth"))
}

/** S3 / S8 / U10: a connect that never completes fails after 15 s ("on and nearby", then the TVS Connect hint). */
private fun connectTimeout() {
    val rig = Rig(peer = { FakeIqube(accepts = true) })
    rig.adapter.connect(MAC, null) // events never drained: the peer never answers
    check(rig.adapter.phase == LinkPhase.CONNECTING)
    rig.timers.advance(IqubeAdapter.CONNECT_TIMEOUT_MS)
    check(rig.adapter.phase == LinkPhase.IDLE && rig.events.ended == listOf(false))
    // Nothing answered: the scooter may simply be off or elsewhere, so the TVS Connect hint is conditional.
    check(rig.events.statuses.last() == IqubeAdapter.NOT_REACHED && "If TVS Connect is open" in IqubeAdapter.NOT_REACHED) { rig.events.statuses }
    // Refused connection (GATT 133): same hint, no reconnect loop.
    val refused = Rig(peer = { FakeIqube(accepts = false) })
    refused.connect()
    check(refused.adapter.phase == LinkPhase.IDLE && refused.events.statuses.last().contains("Close TVS Connect first") && !refused.adapter.reconnecting)
}

/** K9: no frame for 10 s ends the link; a riding scooter is reconnected; the snapshot survives. */
private fun liveness() {
    val rig = Rig()
    rig.connect()
    rig.stream(IGN_ON, 7_000)
    rig.advance(10_500)
    check(rig.events.ended.firstOrNull() == true && rig.adapter.reconnecting) { "${rig.events.ended} ${rig.events.statuses}" }
    check(rig.events.logs.any { "No data from the scooter" in it })
    rig.advance(IqubeAdapter.RECONNECT_DELAYS_MS[0] + 10)
    check(rig.peers.size == 2 && rig.adapter.phase == LinkPhase.READY && !rig.adapter.reconnecting && rig.events.connected == 2)
    check(rig.adapter.snapshot?.status?.ignitionOn == true)
    // A dropped link (GATT 8) also reconnects quietly.
    rig.stream(IGN_ON, 6_000)
    rig.gatt.drop(); rig.drain()
    check(rig.adapter.reconnecting && rig.events.statuses.last().contains("reconnecting"))
    rig.advance(3_000)
    check(rig.adapter.phase == LinkPhase.READY)
    // Disconnect cancels everything.
    rig.adapter.disconnect()
    val peers = rig.peers.size
    rig.advance(200_000)
    check(rig.peers.size == peers && rig.adapter.phase == LinkPhase.IDLE)
}

/** K10 / S9: three drops within 5 s of READY -> "Unplug the charger…" and a 60 s backoff. */
private fun chargerStorm() {
    val rig = Rig()
    rig.connect()
    repeat(3) { n ->
        rig.advance(1_500)
        rig.gatt.drop(); rig.drain()
        if (n < 2) { rig.advance(IqubeAdapter.RECONNECT_DELAYS_MS[n] + 10); check(rig.adapter.phase == LinkPhase.READY) { "attempt $n" } }
    }
    check(rig.events.statuses.last() == IqubeAdapter.STORM) { rig.events.statuses }
    val peers = rig.peers.size
    rig.advance(IqubeAdapter.STORM_BACKOFF_MS - 1_000)
    check(rig.peers.size == peers && rig.adapter.phase == LinkPhase.IDLE && rig.adapter.reconnecting)
    rig.advance(2_000)
    check(rig.peers.size == peers + 1 && rig.adapter.phase == LinkPhase.READY)
}

/** K11 / critic 10: parked (ignition off, not charging) -> disconnect after 10 min, no reconnect; charging keeps it. */
private fun parkedPolicy() {
    val rig = Rig()
    rig.connect()
    rig.stream(IGN_OFF, IqubeAdapter.PARKED_MS + 5_000, everyMs = 1_000)
    check(rig.adapter.phase == LinkPhase.IDLE && rig.events.ended == listOf(false) && !rig.adapter.reconnecting)
    check(rig.events.statuses.last().startsWith("Disconnected") && "parked" in rig.events.statuses.last())
    rig.advance(300_000)
    check(rig.peers.size == 1)

    // Charging (T9 inferred): the charge keeps rising, so the link stays.
    val charging = Rig()
    charging.connect()
    var soc = 40
    repeat(30) {
        charging.stream(inbound("5A 11 00 00 00 00 %02X".format(soc)), 60_000, everyMs = 1_000)
        soc++
    }
    check(charging.adapter.phase == LinkPhase.READY && charging.adapter.snapshot?.charging == true)

    // Silent while parked: ends instead of looping (no reconnect).
    val silent = Rig()
    silent.connect()
    silent.stream(IGN_OFF, 3_000)
    silent.advance(11_000)
    check(silent.adapter.phase == LinkPhase.IDLE && !silent.adapter.reconnecting && silent.events.ended == listOf(false))
    silent.advance(200_000)
    check(silent.peers.size == 1)
}

/** K11: a parked scooter (ignition off, not charging) that drops the link is not reconnected; a charging one is. */
private fun parkedDropEnds() {
    val rig = Rig()
    rig.connect()
    rig.stream(IGN_OFF, 3_000)
    rig.gatt.drop(); rig.drain()
    check(rig.adapter.phase == LinkPhase.IDLE && !rig.adapter.reconnecting && rig.events.ended == listOf(false)) { "${rig.events.ended} ${rig.events.statuses}" }
    check("parked" in rig.events.statuses.last())
    rig.advance(200_000)
    check(rig.peers.size == 1) { "${rig.peers.size}" }

    // Charging (T9 inferred) with the ignition off: a drop is reconnected.
    val charging = Rig()
    charging.connect()
    charging.stream(inbound("5A 11 00 00 00 00 28"), 2_000)
    charging.stream(inbound("5A 11 00 00 00 00 29"), 2_000)
    check(charging.adapter.snapshot?.charging == true)
    charging.gatt.drop(); charging.drain()
    check(charging.adapter.reconnecting)
    charging.advance(IqubeAdapter.RECONNECT_DELAYS_MS[0] + 10)
    check(charging.peers.size == 2 && charging.adapter.phase == LinkPhase.READY)
}

/** K9 + K10: a scooter that connects but never sends a frame is retried within one window, then given up. */
private fun silentLinksGiveUp() {
    val rig = Rig()
    rig.connect()
    rig.advance(IqubeAdapter.RECONNECT_WINDOW_MS + 30_000)
    check(rig.adapter.phase == LinkPhase.IDLE && !rig.adapter.reconnecting) { "${rig.adapter.phase} ${rig.events.statuses.takeLast(3)}" }
    check(rig.events.statuses.last() == IqubeAdapter.RECONNECT_FAILED) { rig.events.statuses.takeLast(3) }
    check(rig.events.ended.last() == false)
    val peers = rig.peers.size
    check(peers in 3..12) { "$peers" }
    rig.advance(300_000)
    check(rig.peers.size == peers)

    // A link that delivers frames gets a fresh window for its next drop.
    val streaming = Rig()
    streaming.connect()
    streaming.advance(IqubeAdapter.LIVENESS_MS + 500) // silent: window opens
    streaming.advance(IqubeAdapter.RECONNECT_DELAYS_MS[0] + 10)
    check(streaming.adapter.phase == LinkPhase.READY)
    streaming.stream(IGN_ON, IqubeAdapter.RECONNECT_WINDOW_MS) // streams past the first window
    streaming.gatt.drop(); streaming.drain()
    check(streaming.adapter.reconnecting)
    streaming.advance(IqubeAdapter.RECONNECT_DELAYS_MS[0] + 10)
    check(streaming.adapter.phase == LinkPhase.READY) { streaming.events.statuses.takeLast(3) }
}

/** T2 / T4: decoded state is per scooter: a different address starts with no odometer floor and no 0x13 memory. */
private fun anotherScooterStartsClean() {
    val rig = Rig()
    rig.connect()
    rig.stream(SOC_RANGE, 1_000)
    rig.stream(ODO, 1_000) // 1234.5 km
    check(rig.adapter.snapshot?.odometerKm == 1234.5)
    // The same scooter again: the floor holds (a lower value is dropped).
    rig.adapter.disconnect()
    rig.connect()
    rig.stream(inbound("5A 10 00 00 1F 40"), 1_000) // 800.0 km
    check(rig.events.telemetry.none { it == TelemetryEvent.OdometerKm(800.0) })
    // Another scooter: its own lower odometer, its 0x11 charge, and no range from the last one.
    rig.adapter.disconnect()
    rig.adapter.connect("00:11:22:33:44:57", pin = null); rig.drain()
    check(rig.adapter.phase == LinkPhase.READY && rig.adapter.snapshot == null)
    rig.stream(inbound("5A 10 00 00 1F 40"), 1_000)
    rig.stream(inbound("5A 11 00 00 00 01 2D"), 1_000) // ignition on, SoC copy 45 %
    check(TelemetryEvent.OdometerKm(800.0) in rig.events.telemetry)
    val snap = rig.adapter.snapshot!!
    check(snap.odometerKm == 800.0 && snap.socPercent == 45.0 && snap.rangeKm == null) { "$snap" }
}

/**
 * forgetScooter (the QA simulator ended or switched variant on one address): nothing of the last
 * session stays as "last known", and the next link to the same address takes its own lower odometer.
 */
private fun forgottenScooterStartsClean() {
    val rig = Rig()
    rig.connect()
    rig.stream(SOC_RANGE, 1_000)
    rig.stream(ODO, 1_000) // 1234.5 km
    rig.adapter.forgetScooter() // Ignored while connected.
    check(rig.adapter.snapshot?.odometerKm == 1234.5 && rig.adapter.address == MAC)
    rig.adapter.disconnect()
    rig.adapter.forgetScooter()
    check(rig.adapter.snapshot == null && rig.adapter.address == null)
    rig.connect()
    rig.stream(inbound("5A 10 00 00 1F 40"), 1_000) // 800.0 km, same address
    check(rig.adapter.snapshot?.odometerKm == 800.0) { "${rig.adapter.snapshot}" }
}

/** K3 / K7: the shell re-pushes the same cue on every phone event; that never extends the 60 s limits. */
private fun repushedCuesKeepTheirLimits() {
    val rig = Rig()
    rig.connect()
    rig.adapter.setFeatures(nav = true, music = false, calls = true, messages = false, handlebar = true)
    rig.stream(SOC_RANGE, IqubeAdapter.LISTEN_MS)
    val ring = CallCue(CallState(CallPhase.RINGING, name = "Ravi", startedAt = 1_000L), "Ravi")
    val start = rig.timers.now()
    val sentAt = ArrayList<Long>()
    repeat(180) { // 90 s of re-pushes, every 500 ms
        val before = rig.gatt.written.size
        rig.adapter.cluster.call(ring); rig.drain()
        rig.stream(SOC_RANGE, 500)
        repeat(rig.gatt.written.drop(before).count { IqubeCodec.kindOf(it) == IqubeKind.CALL }) { sentAt += rig.timers.now() - start }
    }
    check(sentAt.size in 29..31 && sentAt.all { it <= IqubeAdapter.CALL_MAX_MS + 1_000 }) { "${sentAt.size} ${sentAt.lastOrNull()}" }
    // The ring ends; a new one is sent again.
    rig.adapter.cluster.call(null)
    val before = rig.gatt.written.size
    rig.adapter.cluster.call(CallCue(CallState(CallPhase.RINGING, name = "Ravi", startedAt = 200_000L), "Ravi")); rig.drain()
    rig.stream(SOC_RANGE, 1_000)
    check(rig.gatt.written.drop(before).any { IqubeCodec.kindOf(it) == IqubeKind.CALL })

    // K7: the same Maps step re-pushed every 500 ms still goes stale after 60 s, once.
    val cue = NavCue(Maneuver.LEFT, 250, "Ring Rd", 3200, 7, null, null)
    repeat(160) { rig.adapter.cluster.nav(cue); rig.stream(SOC_RANGE, 500) }
    check(rig.events.logs.count { "Directions stopped" in it && "K7" in it } == 1) { rig.events.logs.filter { "Directions" in it } }
    // A real Maps update starts guidance again.
    rig.adapter.cluster.nav(cue.copy(toTurnM = 120)); rig.stream(SOC_RANGE, 61_500)
    check(rig.events.logs.count { "Directions stopped" in it } == 2)
}

/** §8: rising edges -> Button events (handlebar on); off -> logged only. */
private fun buttons() {
    val rig = Rig()
    rig.connect()
    rig.adapter.setFeatures(nav = true, music = true, calls = true, messages = false, handlebar = true)
    for (code in listOf(0, 2, 2, 0, 0x83, 0, 5, 0, 4)) { rig.gatt.send(inbound("5A 10 00 00 30 39 00 00 00 00 00 00 %02X".format(code))); rig.advance(300) }
    check(rig.events.telemetry.filterIsInstance<TelemetryEvent.Button>().map { it.action } == listOf(HandlebarAction.PREVIOUS, HandlebarAction.VOLUME_UP, HandlebarAction.ASSISTANT))
    check(rig.events.logs.any { "0x05" in it && "B6" in it })
    rig.adapter.setFeatures(nav = true, music = true, calls = true, messages = false, handlebar = false)
    rig.gatt.send(inbound("5A 10 00 00 30 39 00 00 00 00 00 00 00")); rig.advance(300)
    rig.gatt.send(inbound("5A 10 00 00 30 39 00 00 00 00 00 00 01")); rig.advance(300)
    check(rig.events.telemetry.filterIsInstance<TelemetryEvent.Button>().size == 3 && rig.events.logs.any { "handlebar controls are off" in it })
}

/** C3-C5, K3-K5, K8: frames, cadences, sender-only card, feeds. */
private fun clusterFrames() {
    val rig = Rig()
    rig.connect()
    rig.adapter.setFeatures(nav = true, music = true, calls = true, messages = true, handlebar = true)
    rig.stream(SOC_RANGE, IqubeAdapter.LISTEN_MS)
    check(rig.gatt.written.isEmpty())
    check(rig.adapter.cluster.feed(ClusterChannel.MUSIC) == ClusterFeed.IDLE && rig.adapter.cluster.feed(ClusterChannel.NAV) == ClusterFeed.UNAVAILABLE)

    // Music: once per track while playing (K5).
    val song = MusicCue("Blue Sky", "Nila", playing = true, volumePercent = 40, progress = 0.1f)
    rig.adapter.cluster.music(song); rig.drain()
    rig.stream(SOC_RANGE, 3_000)
    rig.adapter.cluster.music(song.copy(progress = 0.2f)); rig.drain()
    val music = rig.gatt.written.filter { IqubeCodec.kindOf(it) == IqubeKind.MUSIC }
    check(music.size == 1 && music[0].contentEquals(IqubeCodec.music("Blue Sky", "Nila"))) { "${rig.gatt.kinds()}" }
    check(rig.adapter.cluster.feed(ClusterChannel.MUSIC) == ClusterFeed.SENDING)
    rig.adapter.cluster.music(song.copy(playing = false)); rig.drain()
    rig.adapter.cluster.music(song); rig.drain()
    check(rig.gatt.written.count { IqubeCodec.kindOf(it) == IqubeKind.MUSIC } == 1) // same track resumed
    rig.adapter.cluster.music(MusicCue("Next", "Band", true, null, null)); rig.drain()
    check(rig.gatt.written.count { IqubeCodec.kindOf(it) == IqubeKind.MUSIC } == 2)

    // Call: on ring, every 2 s, stop on answer (K3).
    val before = rig.gatt.written.size
    rig.adapter.cluster.call(CallCue(CallState(CallPhase.RINGING, number = "+910000000000", name = "Asha"), "Asha")); rig.drain()
    rig.stream(SOC_RANGE, 6_100)
    val calls = rig.gatt.written.drop(before).filter { IqubeCodec.kindOf(it) == IqubeKind.CALL }
    check(calls.size in 3..4 && calls.all { it.contentEquals(IqubeCodec.call("Asha")) }) { "${calls.size}" }
    check(rig.adapter.cluster.feed(ClusterChannel.CALL) == ClusterFeed.SENDING)
    rig.adapter.cluster.call(CallCue(CallState(CallPhase.ACTIVE, name = "Asha"), "Asha")); rig.drain()
    val afterAnswer = rig.gatt.written.size
    rig.stream(SOC_RANGE, 5_000)
    check(rig.gatt.written.drop(afterAnswer).none { IqubeCodec.kindOf(it) == IqubeKind.CALL })
    check(rig.adapter.cluster.feed(ClusterChannel.CALL) == ClusterFeed.IDLE)
    // At most 60 s of ringing.
    rig.adapter.cluster.call(CallCue(CallState(CallPhase.RINGING, name = "Ravi"), "Ravi")); rig.drain()
    rig.stream(SOC_RANGE, 70_000, everyMs = 1_000)
    val ravi = rig.gatt.written.count { it.contentEquals(IqubeCodec.call("Ravi")) }
    check(ravi in 29..31) { "$ravi" }

    // Message card: sender only, once per unique card, repeats suppressed for 30 s (K4).
    rig.adapter.cluster.call(null)
    val m0 = rig.gatt.written.size
    rig.adapter.cluster.message(MessageCue("SMS", "Asha")); rig.drain()
    rig.adapter.cluster.message(MessageCue("SMS", "Asha")); rig.drain()
    rig.stream(SOC_RANGE, 2_000)
    var cards = rig.gatt.written.drop(m0).filter { IqubeCodec.kindOf(it) == IqubeKind.MESSAGE }
    check(cards.size == 1 && cards[0].contentEquals(IqubeCodec.message(MessageCue("SMS", "Asha"))))
    check(rig.events.logs.none { "Asha" in it }) // no names in the log
    rig.stream(SOC_RANGE, 30_000, everyMs = 1_000)
    rig.adapter.cluster.message(MessageCue("SMS", "Asha")); rig.drain()
    cards = rig.gatt.written.drop(m0).filter { IqubeCodec.kindOf(it) == IqubeKind.MESSAGE }
    check(cards.size == 2)
    // Messages off: nothing.
    rig.adapter.setFeatures(nav = true, music = true, calls = true, messages = false, handlebar = true)
    rig.adapter.cluster.message(MessageCue("SMS", "Kiran")); rig.drain()
    check(rig.gatt.written.none { it.contentEquals(IqubeCodec.message(MessageCue("SMS", "Kiran"))) })

    // K5: the track goes again after a reconnect.
    rig.adapter.setFeatures(nav = true, music = true, calls = true, messages = true, handlebar = true)
    rig.gatt.drop(); rig.drain()
    rig.advance(IqubeAdapter.RECONNECT_DELAYS_MS[0] + 10)
    check(rig.adapter.phase == LinkPhase.READY)
    rig.stream(SOC_RANGE, IqubeAdapter.LISTEN_MS + 1_000)
    check(rig.gatt.written.count { it.contentEquals(IqubeCodec.music("Next", "Band")) } == 1) { "${rig.gatt.kinds()}" }
    // Every frame written was an allowlisted, on-radio kind on G3.
    for (peer in rig.peers) {
        check(peer.writtenTo.all { it == IqubeProfile.WRITE })
        check(peer.written.all { IqubeProfile.writes.allows(IqubeProfile.WRITE, it) })
    }
}

/** Spec §0 / C13 / U6: nav and the arrow sweep send nothing until their rows are verified. */
private fun navAndSweepStayOff() {
    val rig = Rig()
    rig.connect()
    rig.adapter.setFeatures(nav = true, music = false, calls = false, messages = false, handlebar = true)
    rig.stream(IGN_OFF, IqubeAdapter.LISTEN_MS)
    rig.adapter.cluster.nav(NavCue(Maneuver.LEFT, 250, "Ring Rd", 3200, 7, null, null)); rig.drain()
    rig.stream(IGN_OFF, 10_000)
    check(rig.gatt.kinds().none { it == IqubeKind.NAV_TEXT || it == IqubeKind.NAV_CONTROL })
    check(rig.adapter.cluster.feed(ClusterChannel.NAV) == ClusterFeed.UNAVAILABLE)
    val refusal = rig.adapter.startArrowSweep()
    check(refusal != null && !rig.adapter.sweepRunning) { "sweep started" }
    rig.stream(IGN_OFF, 10_000)
    check(rig.gatt.kinds().none { it == IqubeKind.NAV_TEXT || it == IqubeKind.NAV_CONTROL })
    check(DiagTool.ARROW_SWEEP !in IqubeProfile.caps.diagnostics)
    // Even with encoders for W1 / W6-W8 passed in (the app passes none), off-radio kinds stay off:
    // no hello, no nav pair, no sweep (placeholder payloads; the real bytes are not needed here).
    val stub = object : IqubeUnverifiedFrames {
        override fun hello() = IqubeCodec.gate(IqubeKind.HELLO.start, IqubeKind.HELLO.dataId, ByteArray(0))
        override fun navText(text: String) = IqubeCodec.gate(IqubeKind.NAV_TEXT.start, IqubeKind.NAV_TEXT.dataId, IqubeCodec.text(text))
        override fun navControl(toTurnM: Int, minutesLeft: Int, remainingM: Int, arrow: Int, fits: Boolean) =
            IqubeCodec.gate(IqubeKind.NAV_CONTROL.start, IqubeKind.NAV_CONTROL.dataId, ByteArray(0))
        override fun place(name: String) = IqubeCodec.gate(IqubeKind.PLACE.start, IqubeKind.PLACE.dataId, IqubeCodec.text(name))
    }
    val wired = Rig(unverified = stub)
    wired.connect()
    wired.adapter.setFeatures(nav = true, music = false, calls = false, messages = false, handlebar = true)
    wired.advance(IqubeAdapter.LISTEN_MS + 1_000) // silent: the keepalive starts (S4)
    wired.adapter.cluster.nav(NavCue(Maneuver.LEFT, 250, "Ring Rd", 3200, 7, null, null)); wired.drain()
    wired.advance(10_000)
    check(wired.gatt.kinds().none { it == IqubeKind.HELLO || it == IqubeKind.NAV_TEXT || it == IqubeKind.NAV_CONTROL || it == IqubeKind.PLACE }) { "${wired.gatt.kinds()}" }
    check(wired.events.logs.any { "Hello not sent" in it })
    check(wired.adapter.startArrowSweep() != null && !wired.adapter.sweepRunning)
}

/** The WritePolicy is the runtime gate: never-send ids and off-radio kinds can't reach a transport. */
private fun allowlistRefusal() {
    val policy = IqubeProfile.writes
    for (id in IqubeCodec.NEVER_SEND) for (start in listOf(0x5A, 0x5B)) {
        val frame = ByteArray(20) { 0xEB.toByte() }.also { it[0] = start.toByte(); it[1] = id.toByte(); it[19] = 0xFF.toByte() }
        check(!policy.allows(IqubeProfile.WRITE, frame)) { "0x%02X".format(id) }
        check(runCatching { IqubeCodec.gate(start, id, ByteArray(0)) }.isFailure)
    }
    val allowedOnRadio = (0..255).flatMap { s -> (0..255).map { s to it } }.filter { (s, id) ->
        policy.allows(IqubeProfile.WRITE, ByteArray(20).also { it[0] = s.toByte(); it[1] = id.toByte(); it[19] = 0xFF.toByte() })
    }.toSet()
    check(allowedOnRadio == setOf(0x5B to 0x4A, 0x5B to 0x43, 0x5B to 0x53, 0x5B to 0x63)) { "$allowedOnRadio" }
}
