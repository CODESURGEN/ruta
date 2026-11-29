package dev.codesurgen.ruta

import java.time.LocalTime
import java.util.UUID

/*
 * The real iQube link (IqubeAdapter + IqubeCodec + IqubeProfile.writes) against the in-process
 * simulated scooter (SimIqube over SimTransport) on virtual time: advert -> registry -> connect ->
 * discovery -> G6 -> subscribe -> a scripted ride (telemetry snapshots, handlebar presses, ignition,
 * charging) -> cluster frames, with the exact frames the scooter received. Also the simulator's own
 * rules (one central, one operation at a time, violations flagged, hello acknowledged), the U2 and
 * S9 variants, the QA switch [Sim], and a simulated Hero peer on the same transport.
 * Synthetic identifiers and values only; expected wire bytes are the spec §12 examples.
 */

private const val OK = GattTransport.SUCCESS
private const val EPOCH = 1_700_000_000_000L

/** Virtual main-thread clock: [advance] runs due tasks in time order. */
private class Clock : IqubeTimers {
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
    fun advance(ms: Long) = advanceTo(time + ms)
    fun advanceTo(end: Long) {
        check(end >= time)
        while (true) {
            val next = tasks.filter { !it.cancelled && it.at <= end }.minWithOrNull(compareBy({ it.at }, { it.seq })) ?: break
            tasks.remove(next)
            time = next.at
            next.run()
        }
        time = end
    }
}

private class Events(val clock: Clock) : VehicleEvents {
    val statuses = ArrayList<String>()
    val statusAt = ArrayList<Long>()
    val logs = ArrayList<String>()
    val telemetry = ArrayList<Pair<Long, TelemetryEvent>>()
    var connectedAt = -1L
    val ended = ArrayList<Boolean>()
    override fun status(text: String) { statuses += text; statusAt += clock.now() }
    override fun log(line: String) { logs += line }
    override fun telemetry(event: TelemetryEvent) { telemetry += clock.now() to event }
    override fun connected() { connectedAt = clock.now() }
    override fun ended(linkLost: Boolean) { ended += linkLost }
    fun buttons() = telemetry.mapNotNull { (it.second as? TelemetryEvent.Button)?.action }
    fun odometers() = telemetry.mapNotNull { (it.second as? TelemetryEvent.OdometerKm)?.km }
}

private class Session(variant: SimIqubeVariant, time: LocalTime = LocalTime.of(9, 5, 30)) {
    val clock = Clock()
    val sim = SimIqube(clock, variant, keep = 10_000)
    val events = Events(clock)
    val adapter = IqubeAdapter(
        events = events,
        transportFor = { mac -> if (Sim.isSimAddress(mac)) SimTransport(sim, clock) else null },
        timers = clock,
        savedBrand = { Brand.TVS_IQUBE },
        localTime = { time },
        wallClock = { EPOCH + clock.now() }
    )
    fun snapshot() = adapter.snapshot!!
}

private fun hex(text: String): ByteArray = text.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()
private fun eb(n: Int) = List(n) { "EB" }.joinToString(" ")

fun main() {
    simulatorShape()
    rideScript()
    transportRules()
    fullRide()
    quietScooter()
    quietWithClockOff()
    chargerStorm()
    qaSwitch()
    heroPeer()
    println("SimEndToEndTest: all checks passed")
}

/** The simulator reads the spec on its own; its GATT layout and advert line up with IqubeProfile. */
private fun simulatorShape() {
    val sim = SimIqube(Clock())
    check(SimIqube.SERVICE == IqubeProfile.SERVICE && SimIqube.NOTIFY == IqubeProfile.NOTIFY && SimIqube.WRITE == IqubeProfile.WRITE) // G1-G3
    check(IqubeProfile.validate(sim.table.uuidTable()) && !HeroVidaProfile.validate(sim.table.uuidTable())) // G6
    // D1-D3: a synthetic "TVSiQUBE…" name, no service UUID: a name-only match, shown unverified.
    check(sim.advert.address == Sim.MAC && sim.advert.name == "TVSiQUBESIM00" && sim.advert.serviceUuids.isEmpty())
    val match = BrandRegistry.identify(sim.advert, experimentalOn = true)!!
    check(match.profile === IqubeProfile && match.strength == MatchStrength.NAME && !match.claimed && match.chip == "TVS (unverified)")
    check(BrandRegistry.identify(sim.advert, experimentalOn = false) == null) // Experimental off: not listed.
    // Its telemetry frames decode with Ruta's codec as the spec §12 examples say (T1, T3, T4, T5, T2).
    val s = SimRideState(SimPhase.PARKED, 60, 600, 12_345L, ignitionOn = true, button = 0x02)
    check(SimIqube.batteryFrame(s).contentEquals(hex("5A 13 3C 02 58 " + List(14) { "00" }.joinToString(" ") + " FF")))
    check(SimIqube.telemetryFrame(s).contentEquals(hex("5A 10 00 00 30 39 00 00 00 00 00 00 02 " + List(6) { "00" }.joinToString(" ") + " FF")))
    check(SimIqube.statusFrame(s).contentEquals(hex("5A 11 00 00 00 01 3C " + List(12) { "00" }.joinToString(" ") + " FF")))
    // B7: bit 80 rides along while the ignition is off; Ruta masks it.
    val parked = SimIqube.telemetryFrame(s.copy(ignitionOn = false, button = 0))
    check(parked[12] == 0x80.toByte())
}

private fun rideScript() {
    val start = SimRide.at(0)
    check(start.phase == SimPhase.PARKED && start.socPercent == 64 && start.odometerTenthsKm == 12_345L && start.rangeKm == 76.8 && !start.ignitionOn)
    check(SimRide.at(30_000).let { it.phase == SimPhase.RIDING && it.ignitionOn && it.socPercent == 64 })
    check(SimRide.at(209_999).let { it.socPercent == 56 && it.odometerTenthsKm == 12_362L })
    check(SimRide.at(210_000).let { it.phase == SimPhase.PARKED && !it.ignitionOn && it.socPercent == 55 && it.odometerTenthsKm == 12_363L })
    check(SimRide.at(250_000).let { it.phase == SimPhase.CHARGING && !it.ignitionOn && it.socPercent == 56 })
    check(SimRide.at(330_000).let { it.phase == SimPhase.PARKED && it.socPercent == 64 })
    check(SimRide.at(SimRide.CYCLE_MS + 60_000).odometerTenthsKm == 12_363L + 3)
    // B8: each press is held 0.4 s (rising edge once per press).
    check(SimRide.at(45_000).button == 0x01 && SimRide.at(45_399).button == 0x01 && SimRide.at(45_400).button == 0)
    check(SimRide.at(85_000).button == 0x05 && SimRide.at(10_000).button == 0)
    // T4: the odometer never decreases, across cycles too.
    var last = 0L
    for (t in 0L..3 * SimRide.CYCLE_MS step 1_000L) { val odo = SimRide.at(t).odometerTenthsKm; check(odo >= last); last = odo }
}

/** A raw central on the transport, for the simulator's own rules. */
private class RawCentral : GattListener {
    val lines = ArrayList<String>()
    val notified = ArrayList<ByteArray>()
    override fun onConnectionChanged(connected: Boolean, status: Int) { lines += "link ${if (connected) "up" else "down"} ($status)" }
    override fun onServicesDiscovered(status: Int) { lines += "discovered" }
    override fun onMtuChanged(mtu: Int, status: Int) { lines += "mtu $mtu" }
    override fun onNotificationsEnabled(characteristic: UUID, status: Int) { lines += "subscribed" }
    override fun onRead(characteristic: UUID, value: ByteArray, status: Int) { lines += "read" }
    override fun onWritten(characteristic: UUID, status: Int) { lines += "wrote ($status)" }
    override fun onNotified(characteristic: UUID, value: ByteArray) { notified += value }
}

private fun transportRules() {
    val clock = Clock()
    val sim = SimIqube(clock, keep = 1_000)
    val link = SimTransport(sim, clock)
    val central = RawCentral()
    check(link.connect(central))
    check(!link.discoverServices()) // Not connected yet.
    clock.advance(SimTransport.CONNECT_MS)
    check(central.lines == listOf("link up (0)") && sim.connected)
    // S8: a second central is refused while the first is connected.
    val second = RawCentral()
    SimTransport(sim, clock).connect(second)
    clock.advance(SimTransport.CONNECT_MS)
    check(second.lines == listOf("link down (133)")) { second.lines }
    // One operation at a time, as BluetoothGatt.
    check(link.services.isEmpty() && !link.write(SimIqube.SERVICE, SimIqube.WRITE, ByteArray(20)))
    check(link.discoverServices() && !link.discoverServices())
    clock.advance(SimTransport.LATENCY_MS)
    check(link.services == sim.table && link.requestMtu(247))
    clock.advance(SimTransport.LATENCY_MS)
    check(central.lines.last() == "mtu 23") // S7: the default MTU fits a frame.
    check(!link.enableNotifications(SimIqube.SERVICE, SimIqube.WRITE)) // G3 is not notifiable.
    check(central.notified.isEmpty() && !sim.streaming) // Nothing streams before the CCCD write.
    check(link.enableNotifications(SimIqube.SERVICE, SimIqube.NOTIFY))
    clock.advance(SimTransport.LATENCY_MS)
    check(sim.streaming)
    clock.advance(2_000)
    // S11: 0x10 about 3 times a second; 0x13 and 0x11 too.
    val ids = central.notified.map { it[1].toInt() and 0xFF }
    check(ids.count { it == 0x10 } in 5..7 && 0x13 in ids && 0x11 in ids) { ids }
    // S6 / T7: a hello (the test-only encoder, written straight to the transport) is acknowledged.
    // Test-only W1 bytes (table H1; spec §0: no app encoder until own captures upgrade H1).
    val hello = IqubeCodec.gate(IqubeKind.HELLO.start, IqubeKind.HELLO.dataId,
        ByteArray(17) /* placeholder: real H1 bytes withheld (spec table H1) */)
    check(link.write(SimIqube.SERVICE, SimIqube.WRITE, hello))
    clock.advance(200)
    check(sim.received.last().kind == SimIqubeKind.HELLO && sim.received.last().problem == null)
    val decoder = IqubeDecoder()
    central.notified.forEach { decoder.accept(it, 0L) }
    check(decoder.helloAcks == 1 && decoder.dropped == 0)
    // The simulator flags what the spec does not allow, so an empty violation list means something.
    fun write(bytes: ByteArray) { check(link.write(SimIqube.SERVICE, SimIqube.WRITE, bytes)); clock.advance(SimTransport.LATENCY_MS) }
    write(ByteArray(20) { 0xEB.toByte() }.also { it[0] = 0x5B; it[1] = 0xF1.toByte(); it[19] = 0xFF.toByte() })
    write(ByteArray(19))
    write(ByteArray(20) { 0xEB.toByte() }.also { it[0] = 0x5A; it[1] = 0x4A; it[19] = 0xFF.toByte() })
    write(ByteArray(20) { 0xEB.toByte() }.also { it[0] = 0x5B; it[1] = 0x43; it[19] = 0x00 })
    write(ByteArray(20) { 0xEB.toByte() }.also { it[0] = 0x5B; it[1] = 0x77; it[19] = 0xFF.toByte() })
    val problems = sim.violations.map { it.problem!!.substringBefore(':') }
    check(problems == listOf("N1", "F1", "F4", "F2", "N12")) { problems }
    // Closing ends everything: the peer forgets the central and no answer follows.
    val before = central.lines.size
    link.close(); link.close()
    clock.advance(5_000)
    check(!sim.connected && !sim.streaming && central.lines.size == before)
}

private fun fullRide() {
    val s = Session(SimIqubeVariant.RIDE)
    val clock = s.clock
    val sim = s.sim
    val events = s.events
    val adapter = s.adapter
    adapter.setFeatures(nav = true, music = true, calls = true, messages = true, handlebar = true)
    adapter.connect(Sim.MAC, pin = null)
    clock.advance(1_000)
    check(adapter.phase == LinkPhase.READY && events.connectedAt > 0) { events.statuses }
    val readyAt = events.connectedAt
    check(sim.connects == 1 && sim.streaming)
    // S4 / U2: the scooter streams, so nothing is written at all (no hello, no clock).
    clock.advanceTo(readyAt + 8_000)
    check(adapter.writesThisLink == 0 && sim.receivedCount == 0)
    check(events.logs.none { it.startsWith("No iQube telemetry") })
    clock.advanceTo(20_000)
    s.snapshot().let {
        check(it.brand == Brand.TVS_IQUBE && it.socPercent == 64.0 && it.rangeKm == 76.8 && it.odometerKm == 1234.5) { it }
        check(it.status.ignitionOn == false && it.drive == DriveState.STANDBY && it.packs.size == 1 && it.rangeSource == RangeSource.SCOOTER)
    }
    // Ignition on at 30 s: riding.
    clock.advanceTo(31_000)
    check(s.snapshot().status.ignitionOn == true && s.snapshot().drive == DriveState.DRIVE)
    // §8: B1-B4 once each on the rising edge (bit 80 masked); B6 logged, not mapped.
    clock.advanceTo(90_000)
    check(events.buttons() == listOf(HandlebarAction.NEXT, HandlebarAction.PREVIOUS, HandlebarAction.VOLUME_UP, HandlebarAction.ASSISTANT)) { events.buttons() }
    check(events.logs.any { it == "iQube button code 0x05: not mapped (B6)" })
    clock.advanceTo(91_500) // Charge and odometer change on the 90 s mark; the next frames carry it.
    check(s.snapshot().socPercent == 61.0 && s.snapshot().odometerKm == 1235.1 && s.snapshot().rangeKm == 73.2) { s.snapshot() }

    // Cluster outputs, injected right after an adapter tick so the K3 cadence is exact.
    val t0 = readyAt + 100_000
    clock.advanceTo(t0)
    adapter.cluster.music(MusicCue("Blue Sky", "Nila", playing = true, volumePercent = 40, progress = null))
    adapter.cluster.call(CallCue(CallState(CallPhase.RINGING, number = "5550100", name = "Asha"), "Asha"))
    check(adapter.cluster.feed(ClusterChannel.CALL) == ClusterFeed.SENDING)
    clock.advanceTo(t0 + 5_000)
    adapter.cluster.call(null)                                                       // K3: answered / ended.
    clock.advanceTo(t0 + 6_000)
    adapter.cluster.message(MessageCue("SMS", "Asha"))
    clock.advanceTo(t0 + 7_000)
    adapter.cluster.message(MessageCue("SMS", "Asha"))                               // K4: repeat within 30 s.
    adapter.cluster.music(MusicCue("Blue Sky", "Nila", playing = true, volumePercent = 40, progress = null)) // K5: same track.
    // Directions: no confirmed arrow and W6/W7 not on the radio, so nothing at all reaches the scooter.
    adapter.cluster.nav(NavCue(Maneuver.LEFT, 250, "Ring Rd", 3200, 7, null, null))
    check(adapter.cluster.feed(ClusterChannel.NAV) == ClusterFeed.UNAVAILABLE)
    clock.advanceTo(t0 + 8_000)
    adapter.cluster.music(MusicCue("Night Drive", "", playing = true, volumePercent = 40, progress = null))
    clock.advanceTo(t0 + 12_000)
    val got = sim.received.map { it.kind to it.text }
    val expected = listOf(
        SimIqubeKind.MUSIC to "Blue Sky - Nila",
        SimIqubeKind.CALL to "Asha", SimIqubeKind.CALL to "Asha", SimIqubeKind.CALL to "Asha",
        SimIqubeKind.MESSAGE to "SMS: Asha",
        SimIqubeKind.MUSIC to "Night Drive"
    )
    check(got == expected) { sim.frameLog().joinToString("\n") }
    check(sim.violations.isEmpty() && adapter.writesThisLink == expected.size)
    // K3: on ring, then every 2 s.
    val callTimes = sim.received.filter { it.kind == SimIqubeKind.CALL }.map { it.atMs - t0 }
    check(callTimes.map { it / 1_000 } == listOf(0L, 2L, 4L)) { callTimes }
    // Exact wire bytes (spec §12 examples) as the scooter received them.
    check(sim.received[0].bytes.contentEquals(hex("5B 63 A9 87 9E 8E CB B8 80 92 CB C6 CB A5 82 87 8A EB EB FF")))
    check(sim.received[1].bytes.contentEquals(hex("5B 43 AA 98 83 8A ${eb(13)} FF")))
    check(sim.received[4].bytes.contentEquals(hex("5B 53 B8 A6 B8 D1 CB AA 98 83 8A ${eb(8)} FF")))
    check(sim.received.none { it.kind == SimIqubeKind.HELLO || it.kind == SimIqubeKind.HEARTBEAT || it.kind == SimIqubeKind.NAV_TEXT || it.kind == SimIqubeKind.NAV_CONTROL })
    check(sim.display == SimCluster(call = "Asha", message = "SMS: Asha", music = "Night Drive"))

    // Ignition off at 210 s, charger plugged in at 240 s (ignition off, S10): charge rises, charging is inferred (T9).
    clock.advanceTo(215_000)
    s.snapshot().let { check(it.status.ignitionOn == false && it.drive == DriveState.STANDBY && it.socPercent == 55.0 && it.rangeKm == 66.0 && it.odometerKm == 1236.3) { it } }
    clock.advanceTo(265_000)
    check(s.snapshot().charging == true && s.snapshot().socPercent == 57.0) { s.snapshot() }
    check(s.snapshot().shownDrive == DriveState.CHARGING) { s.snapshot() } // Home shows the bolt, not P.
    clock.advanceTo(335_000)
    check(s.snapshot().socPercent == 64.0 && s.snapshot().rangeKm == 76.8)
    // T4 and K9: odometer only ever rose; the link never went quiet; no write beyond the cluster frames.
    val odo = events.odometers()
    check(odo.first() == 1234.5 && odo.last() == 1236.3 && odo.zipWithNext().all { (a, b) -> b > a }) { odo }
    check(adapter.phase == LinkPhase.READY && events.ended.isEmpty() && sim.connects == 1 && sim.receivedCount == expected.size)
    check(events.telemetry.none { (_, e) -> e is TelemetryEvent.Charging }) // ChargingSource.INFERRED: no Charging event.
    // Rider disconnects: the scooter sees the link end; nothing more is sent.
    adapter.disconnect()
    clock.advance(5_000)
    check(!sim.connected && !sim.streaming && adapter.phase == LinkPhase.IDLE && events.ended == listOf(false))
}

/** U2 the other way: the scooter waits for the clock frame (H3) before it streams. */
private fun quietScooter() {
    val s = Session(SimIqubeVariant.QUIET, time = LocalTime.of(9, 5, 30))
    s.adapter.connect(Sim.MAC, pin = null)
    s.clock.advance(1_000)
    val readyAt = s.events.connectedAt
    check(s.adapter.phase == LinkPhase.READY && !s.sim.streaming)
    s.clock.advanceTo(readyAt + 4_900)
    check(s.sim.receivedCount == 0) // S4: 5 s with no writes at all.
    s.clock.advanceTo(readyAt + 6_000)
    val first = s.sim.received.first()
    check(first.kind == SimIqubeKind.HEARTBEAT && first.atMs >= readyAt + IqubeAdapter.LISTEN_MS && first.decoded == "clock 9:05:30 AM")
    check(first.bytes.contentEquals(hex("5B 4A DB 93 EB E9 E2 EE F5 EB EB EE ${eb(7)} FF"))) // Spec §12 heartbeat 09:05:30.
    check(s.events.logs.any { it == "Hello not sent: spec H1 is not confirmed on a tester's scooter yet" })
    check(s.sim.streaming && s.sim.display.clock == "9:05:30 AM")
    s.clock.advanceTo(readyAt + 16_000)
    // K1: every 2 s; only clock frames; telemetry now flows.
    check(s.sim.received.all { it.kind == SimIqubeKind.HEARTBEAT && it.problem == null })
    check(s.sim.received.size in 5..6) { s.sim.frameLog() }
    check(s.snapshot().socPercent == 64.0 && s.adapter.phase == LinkPhase.READY)
}

/** The rider's "Scooter clock" off (S5): nothing is ever written, so this scooter never streams; K9 ends the link. */
private fun quietWithClockOff() {
    val s = Session(SimIqubeVariant.QUIET)
    s.adapter.heartbeatAllowed = false
    s.adapter.connect(Sim.MAC, pin = null)
    s.clock.advance(1_000)
    s.clock.advanceTo(s.events.connectedAt + IqubeAdapter.LIVENESS_MS + 500)
    check(s.sim.receivedCount == 0 && s.adapter.writesThisLink == 0)
    check(s.events.logs.any { it == "Scooter clock is off: no heartbeat is sent (S5)" })
    check("Scooter link lost · reconnecting…" in s.events.statuses && s.events.ended == listOf(true)) { s.events.statuses }
    // K9 + K10: every retry stays silent, so the first window is not renewed: it ends with "Couldn't reconnect".
    val lostAt = s.clock.now()
    s.clock.advanceTo(lostAt + IqubeAdapter.RECONNECT_WINDOW_MS + 30_000)
    check(s.adapter.phase == LinkPhase.IDLE && !s.adapter.reconnecting) { s.events.statuses.takeLast(3) }
    check(s.events.statuses.last() == IqubeAdapter.RECONNECT_FAILED && s.events.ended.last() == false) { s.events.statuses.takeLast(3) }
    val connects = s.events.logs.count { it.startsWith("— Connecting to iQube") }
    s.clock.advance(300_000)
    check(s.events.logs.count { it.startsWith("— Connecting to iQube") } == connects && s.sim.receivedCount == 0)
}

/** S9 / K10: charger in with the ignition on drops every link ~1.5 s after connect; three drops back off 60 s. */
private fun chargerStorm() {
    val s = Session(SimIqubeVariant.CHARGER_STORM)
    s.adapter.connect(Sim.MAC, pin = null)
    s.clock.advance(20_000)
    check(s.sim.drops == 3 && s.sim.connects == 3) { "${s.sim.drops} drops, ${s.sim.connects} connects" }
    check(s.events.statuses.last() == IqubeAdapter.STORM) { s.events.statuses }
    check(s.sim.receivedCount == 0) // Every link ended inside the 5 s listen: nothing was written.
    val stormDropAt = s.events.statusAt.last() // The third drop, when the hint shows.
    s.clock.advanceTo(stormDropAt + IqubeAdapter.STORM_BACKOFF_MS - 1)
    check(s.sim.connects == 3) { "${s.sim.connects}" } // Backing off: no new attempt for 60 s.
    s.clock.advanceTo(stormDropAt + IqubeAdapter.STORM_BACKOFF_MS + SimTransport.CONNECT_MS)
    check(s.sim.connects == 4) { "${s.sim.connects}" }
    s.adapter.disconnect()
    s.clock.advance(5_000)
    check(!s.sim.connected)
}

/** The QA switch: off unless started, and a simulator address never gets a radio transport. */
private fun qaSwitch() {
    val clock = Clock()
    check(!Sim.active && Sim.advert() == null && Sim.transport(Sim.MAC, clock) == null && !Sim.owns(Sim.MAC))
    val first = Sim.MAC.substringBefore(':').toInt(16)
    check(first and 0x02 != 0 && first and 0x01 == 0) // Locally administered, unicast.
    check(Sim.isSimAddress("02-51-4d-00-00-01") && !Sim.isSimAddress("00:11:22:33:44:56") && !Sim.isSimAddress(null))
    check(PairingRules.normalizeMac(Sim.MAC) == Sim.MAC)
    var changes = 0
    val listener: () -> Unit = { changes++ }
    Sim.addListener(listener)
    val sim = SimIqube(clock)
    Sim.start(sim, SimIqubeVariant.RIDE.key)
    check(Sim.active && Sim.key == "iqube" && Sim.advert() == sim.advert && Sim.owns("02:51:4d:00:00:01"))
    check(Sim.transport("00:11:22:33:44:56", clock) == null && Sim.transport(Sim.MAC, clock) is SimTransport)
    check(sim.summary.startsWith("Parked · 64 % · ignition off · not connected"))
    Sim.end(); Sim.end()
    check(!Sim.active && Sim.advert() == null && changes == 2)
    Sim.removeListener(listener)
    check(SimIqubeVariant.of(" IQUBE ") == SimIqubeVariant.RIDE && SimIqubeVariant.of("iqube_storm") == SimIqubeVariant.CHARGER_STORM && SimIqubeVariant.of("x") == null)
}

/** A simulated Hero peer on the same transport: Hero's WritePolicy keeps service two off it (host only). */
private class SimHero : SimPeripheral {
    val written = ArrayList<UUID>()
    override val advert = Advert("00:11:22:33:44:55", "HMC_000000", -55)
    override val table = mapOf(
        Tcu.INFO_SERVICE to listOf(GattCharacteristic(Tcu.PHONE_HEARTBEAT, GattTransport.PROPERTY_WRITE), GattCharacteristic(Tcu.TCU_HEARTBEAT, GattTransport.PROPERTY_NOTIFY)),
        UUID.fromString("00000000-0000-4000-8000-0000000000f4") to listOf(GattCharacteristic(Tcu.STATS_REQUEST, GattTransport.PROPERTY_WRITE), GattCharacteristic(Tcu.STATS_UPDATE, GattTransport.PROPERTY_NOTIFY)),
        Tcu.COMMAND_SERVICE to (0x0201..0x0203).map { GattCharacteristic(Tcu.uuid16(it), GattTransport.PROPERTY_WRITE) }
    )
    override val summary = "Hero"
    override fun frameLog() = written.map { it.toString() }
    override fun onConnect(link: SimLink): Int = OK
    override fun onSubscribed(characteristic: UUID) {}
    override fun onWrite(characteristic: UUID, value: ByteArray): Int { written += characteristic; return OK }
    override fun onDisconnected() {}
}

private fun heroPeer() {
    val clock = Clock()
    val hero = SimHero()
    check(BrandRegistry.identify(hero.advert, experimentalOn = false)?.profile === HeroVidaProfile)
    val link = SimTransport(hero, clock)
    link.connect(RawCentral()); clock.advance(SimTransport.CONNECT_MS)
    link.discoverServices(); clock.advance(SimTransport.LATENCY_MS)
    check(HeroVidaProfile.validate(link.services.uuidTable()) && !IqubeProfile.validate(link.services.uuidTable()))
    val tries = listOf(Tcu.INFO_SERVICE to Tcu.PHONE_HEARTBEAT) + (0x0201..0x0203).map { Tcu.COMMAND_SERVICE to Tcu.uuid16(it) }
    for ((service, characteristic) in tries) {
        val frame = runCatching { HeroVidaProfile.writes.checked(OutFrame(characteristic, byteArrayOf(1))) }.getOrNull() ?: continue
        check(link.write(service, frame.characteristic, frame.bytes)); clock.advance(SimTransport.LATENCY_MS)
    }
    check(hero.written == listOf(Tcu.PHONE_HEARTBEAT)) { hero.written }
    link.close()
}
