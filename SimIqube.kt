package dev.codesurgen.ruta

import java.util.ArrayDeque
import java.util.UUID

/*
 * A simulated TVS iQube for QA and host tests. Pure Kotlin (no android.*), no radio, no network.
 * It follows docs/protocols/tvs-iqube.md and nothing else; comments cite its row IDs. It reads the
 * spec on its own (its own GATT constants, frame layout, masking and kind table) rather than calling
 * IqubeCodec, so a test of Ruta's codec against it is a real cross-check, not the codec agreeing with
 * itself.
 *
 * What it does:
 *  - Advertises a synthetic name (D1) without the service UUID (D3 unknown, D4 found by name).
 *  - Offers G1 with G2 (notify) and G3 (write) (G1-G4); accepts one central at a time (S8).
 *  - Streams 0x10 about 3 times a second (S11), plus 0x13 and 0x11 once a second and an undecoded
 *    0x7D now and then (T8), as a scripted ride ([SimRide]): parked, ignition on, riding (charge
 *    falling, odometer rising, handlebar presses B1-B4 and B6), ignition off, charger plugged in with
 *    the ignition off (charge rising, S10, T9), unplugged; then again.
 *  - Records every frame it receives, decoded per §5, §6, §9 and §10, and flags anything the spec
 *    does not allow (F1, F2, F4, C1, N1-N12). Answers a hello with 0x54 (S6, T7).
 *  - Variants: [SimIqubeVariant.QUIET] streams only after a clock frame (U2 answered "no");
 *    [SimIqubeVariant.CHARGER_STORM] drops each link 1.5 s after connect (S9).
 *
 * Synthetic values only (spec §1): the name, the address and the ride are made up.
 */

/** Which simulated scooter (MainActivity `--es sim <key>`). */
enum class SimIqubeVariant(val key: String, val label: String, val detail: String) {
    RIDE("iqube", "iQube ride", "Streams on its own: a scripted ride, park and charge"),
    QUIET("iqube_quiet", "iQube, needs the clock", "Streams only once the clock frame arrives (U2)"),
    CHARGER_STORM("iqube_storm", "iQube, charger + ignition", "Drops each link 1.5 s after connect (S9)");

    companion object {
        fun of(key: String?): SimIqubeVariant? = entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}

enum class SimPhase(val label: String) { PARKED("Parked"), RIDING("Riding"), CHARGING("Charging") }

/** The scooter's state at one moment (what its frames carry). Charging is no field on the wire (T9). */
data class SimRideState(
    val phase: SimPhase,
    val socPercent: Int,
    val rangeTenthsKm: Int,
    val odometerTenthsKm: Long,
    val ignitionOn: Boolean,
    /** Handlebar code held right now (§8), 0 = none. */
    val button: Int
) {
    val rangeKm: Double get() = rangeTenthsKm / 10.0
    val odometerKm: Double get() = odometerTenthsKm / 10.0
}

/** The scripted ride, a pure function of time since the simulator started (repeats every [CYCLE_MS]). */
object SimRide {
    const val CYCLE_MS = 360_000L
    const val RIDE_START_MS = 30_000L
    const val RIDE_END_MS = 210_000L
    const val CHARGE_START_MS = 240_000L
    const val CHARGE_END_MS = 330_000L
    const val START_SOC = 64
    /** 1234.5 km (the spec §12 example value). */
    const val START_ODOMETER_TENTHS = 12_345L
    /** Riding: one point of charge every 20 s, 0.1 km every 10 s (36 km/h). Charging: one point every 10 s. */
    const val SOC_DROP_MS = 20_000L
    const val ODOMETER_STEP_MS = 10_000L
    const val SOC_RISE_MS = 10_000L
    /** Range the scooter reports: 1.2 km per point of charge. */
    const val RANGE_TENTHS_PER_PERCENT = 12
    /** B8: a press is non-zero for about 0.3 s; 0.4 s here so a 3 Hz stream always carries it. */
    const val PRESS_MS = 400L
    /** Ride-relative press times and codes: B1, B2, B3, B4, then B6 (not mapped). */
    val PRESSES: List<Pair<Long, Int>> = listOf(15_000L to 0x01, 25_000L to 0x02, 35_000L to 0x03, 45_000L to 0x04, 55_000L to 0x05)
    const val RIDE_TENTHS = (RIDE_END_MS - RIDE_START_MS) / ODOMETER_STEP_MS
    private val SOC_USED = ((RIDE_END_MS - RIDE_START_MS) / SOC_DROP_MS).toInt()

    fun at(elapsedMs: Long): SimRideState {
        val t = elapsedMs.coerceAtLeast(0L)
        val cycle = t / CYCLE_MS
        val c = t % CYCLE_MS
        val rideMs = (c - RIDE_START_MS).coerceIn(0L, RIDE_END_MS - RIDE_START_MS)
        val odometer = START_ODOMETER_TENTHS + cycle * RIDE_TENTHS + rideMs / ODOMETER_STEP_MS
        val phase = when (c) {
            in RIDE_START_MS until RIDE_END_MS -> SimPhase.RIDING
            in CHARGE_START_MS until CHARGE_END_MS -> SimPhase.CHARGING
            else -> SimPhase.PARKED
        }
        val soc = when {
            c < RIDE_START_MS -> START_SOC
            c < RIDE_END_MS -> START_SOC - ((c - RIDE_START_MS) / SOC_DROP_MS).toInt()
            c < CHARGE_START_MS -> START_SOC - SOC_USED
            c < CHARGE_END_MS -> START_SOC - SOC_USED + ((c - CHARGE_START_MS) / SOC_RISE_MS).toInt()
            else -> START_SOC
        }
        val button = if (phase != SimPhase.RIDING) 0
        else PRESSES.firstOrNull { (at, _) -> rideMs - at in 0 until PRESS_MS }?.second ?: 0
        return SimRideState(phase, soc, soc * RANGE_TENTHS_PER_PERCENT, odometer, ignitionOn = phase == SimPhase.RIDING, button = button)
    }

    /** CHARGER_STORM: plugged in with the ignition on (S9), standing still. */
    fun storm(): SimRideState = SimRideState(SimPhase.CHARGING, 48, 48 * RANGE_TENTHS_PER_PERCENT, START_ODOMETER_TENTHS, ignitionOn = true, button = 0)
}

/** Spec §10 frame kinds as the scooter would tell them apart (start byte + DataId, F4). */
enum class SimIqubeKind(val row: String, val start: Int, val dataId: Int, val label: String) {
    HELLO("W1", 0x5A, 0x53, "hello"),
    HEARTBEAT("W2", 0x5B, 0x4A, "clock"),
    CALL("W3", 0x5B, 0x43, "call"),
    MESSAGE("W4", 0x5B, 0x53, "message"),
    MUSIC("W5", 0x5B, 0x63, "music"),
    NAV_TEXT("W6", 0x5B, 0x4F, "nav text"),
    NAV_CONTROL("W7", 0x5A, 0x4E, "nav"),
    PLACE("W8", 0x5B, 0x5C, "place")
}

/** One frame the simulated scooter received. [atMs] is time since the simulator started. */
class SimIqubeFrame(
    val atMs: Long,
    bytes: ByteArray,
    val kind: SimIqubeKind?,
    /** Payload after undoing F5 (null when the frame is not 20 bytes). */
    plain: ByteArray?,
    /** C1 text of a text frame (up to the first zero byte). */
    val text: String?,
    /** Human-readable meaning, e.g. `call "Asha"` or `clock 9:05:30 AM`. */
    val decoded: String,
    /** The spec rule it breaks, null when it is a well-formed allowlisted frame. */
    val problem: String?
) {
    private val raw = bytes.copyOf()
    private val payload = plain?.copyOf()
    val bytes: ByteArray get() = raw.copyOf()
    val plain: ByteArray? get() = payload?.copyOf()

    fun line(): String {
        val head = "+%.1f s  %s %s".format(atMs / 1000.0, kind?.row ?: "--", decoded)
        return if (problem == null) head else "$head  !! $problem"
    }

    override fun toString() = line()
}

/** What the simulated cluster shows, from the frames it accepted. */
data class SimCluster(
    val clock: String? = null,
    val call: String? = null,
    val message: String? = null,
    val music: String? = null,
    val navText: String? = null,
    val nav: String? = null,
    val place: String? = null
)

class SimIqube(
    private val timers: IqubeTimers,
    val variant: SimIqubeVariant = SimIqubeVariant.RIDE,
    address: String = Sim.MAC,
    name: String = NAME,
    /** Frames kept for [received] / [frameLog] (oldest dropped first). */
    private val keep: Int = 500
) : SimPeripheral {
    private val bornAt = timers.now()
    private var link: SimLink? = null
    private var subscribed = false
    private var tickCancel: (() -> Unit)? = null
    private var dropCancel: (() -> Unit)? = null
    private var ticks = 0L
    private val frames = ArrayDeque<SimIqubeFrame>()

    override val advert = Advert(address, name, RSSI)

    /** G1-G3 with G5's write-with-response. */
    override val table: Map<UUID, List<GattCharacteristic>> = mapOf(
        SERVICE to listOf(
            GattCharacteristic(NOTIFY, GattTransport.PROPERTY_NOTIFY),
            GattCharacteristic(WRITE, GattTransport.PROPERTY_WRITE)
        )
    )

    /** A central is connected. */
    val connected: Boolean get() = link != null
    /** Telemetry is flowing on this link. */
    var streaming = false; private set
    var connects = 0; private set
    /** Links the scooter dropped itself (S9). */
    var drops = 0; private set
    /** Notifications sent, all links. */
    var sent = 0; private set
    /** Frames received, all links (also those no longer kept). */
    var receivedCount = 0; private set
    var display = SimCluster(); private set

    val received: List<SimIqubeFrame> get() = frames.toList()
    val violations: List<SimIqubeFrame> get() = frames.filter { it.problem != null }

    fun elapsed(): Long = timers.now() - bornAt

    /** The scooter's state now. */
    fun state(): SimRideState = if (variant == SimIqubeVariant.CHARGER_STORM) SimRide.storm() else SimRide.at(elapsed())

    override val summary: String
        get() {
            val s = state()
            val link = if (connected) (if (streaming) "streaming" else "connected, silent") else "not connected"
            return "${s.phase.label} · ${s.socPercent} % · ignition ${if (s.ignitionOn) "on" else "off"} · $link · $receivedCount frames received"
        }

    override fun frameLog(): List<String> = frames.map { it.line() }

    // ------------------------------------------------------------ link

    override fun onConnect(link: SimLink): Int? {
        if (this.link != null) return GATT_ERROR // S8: one central at a time.
        this.link = link
        connects++
        ticks = 0
        if (variant == SimIqubeVariant.CHARGER_STORM) {
            dropCancel = timers.schedule(STORM_DROP_MS) { dropCancel = null; drops++; link.drop(REMOTE_TERMINATED) }
        }
        return GattTransport.SUCCESS
    }

    override fun onSubscribed(characteristic: UUID) {
        if (characteristic != NOTIFY) return
        subscribed = true
        // U2: this scooter streams without any write, unless it is the QUIET variant.
        if (variant != SimIqubeVariant.QUIET) startStream()
    }

    override fun onWrite(characteristic: UUID, value: ByteArray): Int {
        if (characteristic != WRITE) return WRITE_NOT_PERMITTED
        val frame = decode(elapsed(), value)
        record(frame)
        if (frame.problem == null) when (frame.kind) {
            SimIqubeKind.HELLO -> {
                // S6 / T7: acknowledged with 0x54 (payload unknown: zeros).
                timers.schedule(ACK_DELAY_MS) { link?.let { sent++; it.notify(NOTIFY, inbound(ID_HELLO_ACK, ByteArray(PAYLOAD))) } }
                if (variant == SimIqubeVariant.QUIET) startStream()
            }
            SimIqubeKind.HEARTBEAT -> if (variant == SimIqubeVariant.QUIET) startStream()
            else -> {}
        }
        return GattTransport.SUCCESS
    }

    override fun onDisconnected() {
        link = null
        subscribed = false
        streaming = false
        tickCancel?.invoke(); tickCancel = null
        dropCancel?.invoke(); dropCancel = null
    }

    private fun startStream() {
        if (streaming || !subscribed || link == null) return
        streaming = true
        tick()
    }

    private fun tick() {
        val out = link ?: return
        if (!streaming) return
        val s = state()
        send(out, telemetryFrame(s)) // S11: about 3 times a second.
        when (ticks % 3) {
            1L -> send(out, batteryFrame(s))
            2L -> send(out, statusFrame(s))
        }
        if (ticks % UNKNOWN_EVERY == UNKNOWN_EVERY / 2) send(out, inbound(ID_UNKNOWN, ByteArray(PAYLOAD))) // T8
        ticks++
        tickCancel = timers.schedule(STREAM_MS) { tickCancel = null; tick() }
    }

    private fun send(out: SimLink, frame: ByteArray) { sent++; out.notify(NOTIFY, frame) }

    private fun record(frame: SimIqubeFrame) {
        receivedCount++
        frames.addLast(frame)
        while (frames.size > keep) frames.removeFirst()
        if (frame.problem != null || frame.kind == null) return
        display = when (frame.kind) {
            SimIqubeKind.HELLO -> display
            SimIqubeKind.HEARTBEAT -> display.copy(clock = frame.decoded.removePrefix("clock "))
            SimIqubeKind.CALL -> display.copy(call = frame.text)
            SimIqubeKind.MESSAGE -> display.copy(message = frame.text)
            SimIqubeKind.MUSIC -> display.copy(music = frame.text)
            SimIqubeKind.NAV_TEXT -> display.copy(navText = frame.text)
            SimIqubeKind.NAV_CONTROL -> display.copy(nav = frame.decoded.removePrefix("nav "))
            SimIqubeKind.PLACE -> display.copy(place = frame.text)
        }
    }

    companion object {
        /** D1: "TVSiQUBE" + a synthetic suffix. */
        const val NAME = "TVSiQUBESIM00"
        const val RSSI = -58
        /** G1-G3. */
        val SERVICE: UUID = UUID.fromString("5456534d-5647-5341-5342-454e544f5251")
        val NOTIFY: UUID = UUID.fromString("00005354-0000-1000-8000-00805f9b34fb")
        val WRITE: UUID = UUID.fromString("00005352-0000-1000-8000-00805f9b34fb")

        /** F1, F2, F3 (scooter frames start with 5A), F5 / F7. */
        const val FRAME = 20
        const val PAYLOAD = 17
        const val END = 0xFF
        const val START_IN = 0x5A
        const val MASK = 0xEB

        const val ID_TELEMETRY = 0x10 // T4, T6
        const val ID_STATUS = 0x11    // T2, T5
        const val ID_BATTERY = 0x13   // T1, T3
        const val ID_HELLO_ACK = 0x54 // T7
        const val ID_UNKNOWN = 0x7D   // T8

        /** N1-N11 (N12: anything else not in §10 is refused too). */
        val NEVER_SEND: Map<Int, String> = mapOf(
            0xF1 to "N1", 0x57 to "N2", 0x12 to "N3", 0x80 to "N4", 0x81 to "N5", 0x52 to "N6",
            0x5D to "N7", 0x4C to "N8", 0x50 to "N9", 0x60 to "N10", 0x61 to "N10", 0x62 to "N10", 0x65 to "N10", 0x6B to "N11"
        )

        const val STREAM_MS = 333L
        const val UNKNOWN_EVERY = 15L
        const val ACK_DELAY_MS = 60L
        /** S9: about 1.5 s after connect. */
        const val STORM_DROP_MS = 1_500L
        const val GATT_ERROR = 133
        const val REMOTE_TERMINATED = 19
        const val WRITE_NOT_PERMITTED = 3

        // -------------------------------------------------------- scooter -> phone (plain, F6)

        fun inbound(dataId: Int, payload: ByteArray): ByteArray {
            val frame = ByteArray(FRAME)
            frame[0] = START_IN.toByte()
            frame[1] = dataId.toByte()
            payload.copyInto(frame, 2, 0, minOf(payload.size, PAYLOAD))
            frame[FRAME - 1] = END.toByte()
            return frame
        }

        /** T4 odometer (BE /10) and T6 button (B7: bit 80 set while the ignition is off). */
        fun telemetryFrame(s: SimRideState): ByteArray {
            val p = ByteArray(PAYLOAD)
            val odo = s.odometerTenthsKm
            p[0] = (odo shr 24).toByte(); p[1] = (odo shr 16).toByte(); p[2] = (odo shr 8).toByte(); p[3] = odo.toByte()
            p[10] = (s.button or (if (s.ignitionOn) 0 else 0x80)).toByte()
            return inbound(ID_TELEMETRY, p)
        }

        /** T1 charge, T3 range (BE /10). */
        fun batteryFrame(s: SimRideState): ByteArray {
            val p = ByteArray(PAYLOAD)
            p[0] = s.socPercent.toByte()
            p[1] = (s.rangeTenthsKm shr 8).toByte(); p[2] = s.rangeTenthsKm.toByte()
            return inbound(ID_BATTERY, p)
        }

        /** T5 ignition, T2 charge copy. */
        fun statusFrame(s: SimRideState): ByteArray {
            val p = ByteArray(PAYLOAD)
            p[3] = (if (s.ignitionOn) 1 else 0).toByte()
            p[4] = s.socPercent.toByte()
            return inbound(ID_STATUS, p)
        }

        // -------------------------------------------------------- phone -> scooter

        /** One received frame, checked and decoded per §5, §6, §9 and §10. */
        fun decode(atMs: Long, bytes: ByteArray): SimIqubeFrame {
            if (bytes.size != FRAME) return SimIqubeFrame(atMs, bytes, null, null, null, "${bytes.size} bytes", "F1: not 20 bytes")
            val start = bytes[0].toInt() and 0xFF
            val dataId = bytes[1].toInt() and 0xFF
            val plain = ByteArray(PAYLOAD) { ((bytes[2 + it].toInt() and 0xFF) xor MASK).toByte() } // F5
            val id = "%02X %02X".format(start, dataId)
            if ((bytes[FRAME - 1].toInt() and 0xFF) != END) return SimIqubeFrame(atMs, bytes, null, plain, null, id, "F2: no FF terminator")
            NEVER_SEND[dataId]?.let { row -> return SimIqubeFrame(atMs, bytes, null, plain, null, id, "$row: DataId on the never-send list") }
            val exact = SimIqubeKind.entries.firstOrNull { it.start == start && it.dataId == dataId }
            val kind = exact ?: SimIqubeKind.entries.firstOrNull { it.dataId == dataId && it.start != start }
                ?: return SimIqubeFrame(atMs, bytes, null, plain, null, id, "N12: not on the allowlist")
            // 0x53 with the wrong start byte is ambiguous (hello vs message); report it as such.
            if (exact == null) return SimIqubeFrame(atMs, bytes, kind, plain, null, "${kind.label} ($id)", "F4: start byte %02X, expected %02X".format(start, kind.start))
            return when (kind) {
                // TODO(spec §0, vendor-app-derived rule): H1's payload and C8's layout are vendor-app-derived,
                // so the app carries neither; these two kinds are recognised by start byte and DataId only
                // (their payload is not checked or decoded) until own captures upgrade those rows.
                SimIqubeKind.HELLO -> SimIqubeFrame(atMs, bytes, kind, plain, null, "hello", null)
                SimIqubeKind.NAV_CONTROL -> SimIqubeFrame(atMs, bytes, kind, plain, null, "nav (payload not decoded)", null)
                SimIqubeKind.HEARTBEAT -> clock(atMs, bytes, plain)
                else -> {
                    val (text, problem) = text(plain)
                    SimIqubeFrame(atMs, bytes, kind, plain, text, "${kind.label} \"$text\"", problem)
                }
            }
        }

        /** C1: printable ASCII up to the first zero byte; after it only zeros (F7). */
        private fun text(plain: ByteArray): Pair<String, String?> {
            val end = plain.indexOfFirst { it.toInt() == 0 }.let { if (it < 0) plain.size else it }
            val text = String(CharArray(end) { (plain[it].toInt() and 0xFF).toChar() })
            val problem = when {
                text.any { it.code !in 0x20..0x7E } -> "C1: byte outside printable ASCII"
                (end until plain.size).any { plain[it].toInt() != 0 } -> "F7: padding is not zero"
                else -> null
            }
            return text to problem
        }

        /** Table H3 (H4-H6). */
        private fun clock(atMs: Long, bytes: ByteArray, plain: ByteArray): SimIqubeFrame {
            fun u(i: Int) = plain[i].toInt() and 0xFF
            val pm = u(0) == 0x43
            val hour = u(4); val minute = u(5); val second = u(6)
            val pattern = if (pm) u(0) == 0x43 && u(7) == 0x01 && u(8) == 0x10 && (u(9) == 0x04 || u(9) == 0x05)
            else u(0) == 0x30 && u(7) == 0x00 && u(8) == 0x00 && u(9) == 0x05
            val decoded = "clock %d:%02d:%02d %s".format(hour, minute, second, if (pm) "PM" else "AM")
            val problem = when {
                u(1) != 0x78 || u(2) != 0x00 || u(3) != 0x02 || !pattern -> "H3: bytes outside the AM/PM pattern"
                hour !in 1..12 || minute !in 0..59 || second !in 0..59 -> "H4: time out of range"
                (10 until PAYLOAD).any { u(it) != 0 } -> "F7: padding is not zero"
                else -> null
            }
            return SimIqubeFrame(atMs, bytes, SimIqubeKind.HEARTBEAT, plain, null, decoded, problem)
        }
    }
}
