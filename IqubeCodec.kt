package dev.codesurgen.ruta

/*
 * TVS iQube frame codec. Pure Kotlin (no android.*), host-tested by tests/IqubeCodecTest.kt.
 * Clean room: the only protocol source is docs/protocols/tvs-iqube.md; comments cite its row IDs
 * (F1, T4, W3, ...) instead of restating it.
 *
 * Phone -> scooter frames are built only by the per-kind encoders below, and every encoder goes
 * through [IqubeCodec.gate], which throws for the never-send list (N1-N11) and for anything not on
 * the allowlist (N12). The radio applies a second, narrower rule ([IqubeKind.onRadio], enforced by
 * IqubeProfile.writes): kinds whose rows are vendor-app-derived (spec §0) have no encoder in the app
 * at all ([IqubeUnverifiedFrames]: tests only) until a tester's own capture or cluster test upgrades them.
 *
 * The payload masking (F5) is obfuscation with one fixed byte, not encryption.
 */

/**
 * The spec §10 allowlist, one entry per frame kind (W1-W8). Hello and message card share DataId 0x53
 * (§6), so a kind is its start byte and DataId together.
 *
 * [onRadio]: may this kind reach GATT? False for rows tagged upstream-source (vendor-app-derived)
 * that are not yet own-capture / own-cluster-test (spec §0): W1 (H1), W6-W8 (C6-C8). Flip one only
 * after its rows are upgraded in the spec, together with the test that pins it.
 */
enum class IqubeKind(val row: String, val start: Int, val dataId: Int, val onRadio: Boolean) {
    /** W1 / H1. Vendor-app-derived header bytes: no app encoder ([IqubeUnverifiedFrames]). */
    HELLO("W1", 0x5A, 0x53, onRadio = false),
    /** W2 / H3. */
    HEARTBEAT("W2", 0x5B, 0x4A, onRadio = true),
    /** W3 / C3. */
    CALL("W3", 0x5B, 0x43, onRadio = true),
    /** W4 / C4: sender only. */
    MESSAGE("W4", 0x5B, 0x53, onRadio = true),
    /** W5 / C5. */
    MUSIC("W5", 0x5B, 0x63, onRadio = true),
    /** W6 / C7. Vendor-app-derived: no app encoder ([IqubeUnverifiedFrames]). */
    NAV_TEXT("W6", 0x5B, 0x4F, onRadio = false),
    /** W7 / C8 (also gated by U6). Vendor-app-derived: no app encoder ([IqubeUnverifiedFrames]). */
    NAV_CONTROL("W7", 0x5A, 0x4E, onRadio = false),
    /** W8 / C6 (owner decision, off by default). Vendor-app-derived: no app encoder ([IqubeUnverifiedFrames]). */
    PLACE("W8", 0x5B, 0x5C, onRadio = false);

    companion object {
        fun of(start: Int, dataId: Int): IqubeKind? = entries.firstOrNull { it.start == start && it.dataId == dataId }
    }
}

/**
 * Encoders for the frame kinds whose spec rows are tagged upstream-source (vendor-app-derived): W1
 * hello (table H1), W6 nav text (C7), W7 nav control (table C8) and W8 place line (C6). None ships.
 * TODO(spec §0, "Vendor-app-derived rule"; docs/protocols/tvs-iqube.md): a kind may get a shipping
 * encoder (and [IqubeKind.onRadio] = true) only once its rows are upgraded to own-capture or
 * own-cluster-test. Until then these bytes live only under tests/ (IqubeCodecTest, SimEndToEndTest),
 * built through [IqubeCodec.gate]; the app passes no implementation to IqubeAdapter, so hello,
 * directions, the arrow sweep and the place line are never built on the phone (InvariantTest).
 */
interface IqubeUnverifiedFrames {
    /** W1 / table H1. */
    fun hello(): ByteArray
    /** W6 / C7. */
    fun navText(text: String): ByteArray
    /** W7 / table C8; [arrow] from IqubeArrows (C13). */
    fun navControl(toTurnM: Int, minutesLeft: Int, remainingM: Int, arrow: Int, fits: Boolean): ByteArray
    /** W8 / C6. */
    fun place(name: String): ByteArray
}

/** One scooter -> phone frame after the F1-F3 checks. The payload is plain (F6). */
class IqubeFrame(val start: Int, val dataId: Int, payload: ByteArray) {
    private val data = payload.copyOf()
    val payload: ByteArray get() = data.copyOf()
    /** p[i] as 0..255. */
    fun p(i: Int): Int = data[i].toInt() and 0xFF
}

/** Decoded telemetry fields (spec §7), before the stateful rules in [IqubeDecoder]. */
sealed interface IqubeField {
    /** T1 (0x13) or T2 (0x11, [copy] = true). */
    data class Soc(val percent: Int, val copy: Boolean) : IqubeField
    /** T3. */
    data class RangeKm(val km: Double) : IqubeField
    /** T4. */
    data class OdometerKm(val km: Double) : IqubeField
    /** T5. */
    data class Ignition(val on: Boolean) : IqubeField
    /** T6: p[10] AND 7F (B7: bit 80 ignored). */
    data class Button(val code: Int) : IqubeField
    /** T7 (S6). */
    object HelloAck : IqubeField { override fun toString() = "HelloAck" }
    /** T8 / T11: logged in the frame log only. */
    data class Unknown(val dataId: Int) : IqubeField
}

object IqubeCodec {
    /** F1. */
    const val FRAME_BYTES = 20
    const val PAYLOAD_BYTES = 17
    /** F2. */
    const val TERMINATOR = 0xFF
    /** F5 / F7. */
    const val MASK = 0xEB
    /** C1 / C2. */
    const val TEXT_CHARS = 17
    /** F3: accepted scooter -> phone start bytes. */
    val INBOUND_STARTS: Set<Int> = setOf(0x5A, 0x5B)

    /** N1-N6 (control and identity) plus N7-N11 (not allowlisted). N12 (any other id) is the default deny in [gate]. */
    val NEVER_SEND: Set<Int> = IqubeProfile.NEVER_SEND_DATA_IDS + setOf(0x5D, 0x4C, 0x50, 0x60, 0x61, 0x62, 0x65, 0x6B)

    const val ID_TELEMETRY = 0x10 // T4, T6
    const val ID_STATUS = 0x11    // T2, T5
    const val ID_BATTERY = 0x13   // T1, T3
    const val ID_HELLO_ACK = 0x54 // T7

    // ------------------------------------------------------------ framing

    /**
     * The one gate every phone -> scooter frame is built through. Throws for a never-send id (N1-N11),
     * for any (start, DataId) pair not on the allowlist (N12) and for a payload longer than 17 bytes.
     * [plain] is zero-padded (F7) and masked (F5).
     */
    fun gate(start: Int, dataId: Int, plain: ByteArray): ByteArray {
        require(dataId !in NEVER_SEND) { "iQube DataId 0x%02X is never sent".format(dataId) }
        val kind = IqubeKind.of(start, dataId)
        requireNotNull(kind) { "iQube frame %02X %02X is not on the allowlist".format(start, dataId) }
        require(plain.size <= PAYLOAD_BYTES) { "payload of ${plain.size} bytes" }
        val frame = ByteArray(FRAME_BYTES)
        frame[0] = start.toByte()
        frame[1] = dataId.toByte()
        for (i in 0 until PAYLOAD_BYTES) frame[2 + i] = ((plain.getOrElse(i) { 0 }.toInt() and 0xFF) xor MASK).toByte()
        frame[FRAME_BYTES - 1] = TERMINATOR.toByte()
        return frame
    }

    private fun build(kind: IqubeKind, plain: ByteArray): ByteArray = gate(kind.start, kind.dataId, plain)

    /** Whether the radio may carry [frame] (IqubeProfile.writes): well formed, allowlisted and [IqubeKind.onRadio]. */
    fun radioAllows(frame: ByteArray): Boolean {
        if (frame.size != FRAME_BYTES || (frame[FRAME_BYTES - 1].toInt() and 0xFF) != TERMINATOR) return false
        val start = frame[0].toInt() and 0xFF
        val dataId = frame[1].toInt() and 0xFF
        if (dataId in NEVER_SEND) return false
        return IqubeKind.of(start, dataId)?.onRadio == true
    }

    /** The kind of an outgoing frame we built (for logs and feeds); null when it is not ours. */
    fun kindOf(frame: ByteArray): IqubeKind? =
        if (frame.size == FRAME_BYTES) IqubeKind.of(frame[0].toInt() and 0xFF, frame[1].toInt() and 0xFF) else null

    /** F5 reversed: the plain payload of an outgoing frame (tests and the frame log). */
    fun unmask(frame: ByteArray): ByteArray {
        require(frame.size == FRAME_BYTES)
        return ByteArray(PAYLOAD_BYTES) { ((frame[2 + it].toInt() and 0xFF) xor MASK).toByte() }
    }

    /** A scooter -> phone frame, or null when F1 (length), F2 (terminator) or F3 (start byte) fails. */
    fun parse(bytes: ByteArray): IqubeFrame? {
        if (bytes.size != FRAME_BYTES) return null
        if ((bytes[FRAME_BYTES - 1].toInt() and 0xFF) != TERMINATOR) return null
        val start = bytes[0].toInt() and 0xFF
        if (start !in INBOUND_STARTS) return null
        return IqubeFrame(start, bytes[1].toInt() and 0xFF, bytes.copyOfRange(2, 2 + PAYLOAD_BYTES))
    }

    // ------------------------------------------------------------ text (C1, C2)

    /** C1: printable ASCII kept, every other code point -> '?', cut to 17, zero padded. */
    fun text(value: String): ByteArray {
        val out = ByteArray(TEXT_CHARS)
        var n = 0
        var i = 0
        while (i < value.length && n < TEXT_CHARS) {
            val cp = value.codePointAt(i)
            out[n++] = (if (cp in 0x20..0x7E) cp else '?'.code).toByte()
            i += Character.charCount(cp)
        }
        return out
    }

    /** Whether [value] fits one text frame uncut (C8 text-length flag). */
    fun fits(value: String): Boolean = value.codePointCount(0, value.length) <= TEXT_CHARS

    // ------------------------------------------------------------ encoders, one per kind

    /**
     * W2 / table H3 for the phone's local time [hour24]:[minute]:[second]. H4: 12-hour values 1..12
     * (00:xx and 12:xx both 0x0C). H5: AM pattern before noon, PM pattern from noon. H6: PM p[9] = 04
     * (the conflict with 05 is open, U4).
     */
    fun heartbeat(hour24: Int, minute: Int, second: Int): ByteArray {
        require(hour24 in 0..23 && minute in 0..59 && second in 0..59) { "time $hour24:$minute:$second" }
        val hour12 = (hour24 % 12).let { if (it == 0) 12 else it }
        val pm = hour24 >= 12
        val p = ByteArray(PAYLOAD_BYTES)
        p[0] = (if (pm) 0x43 else 0x30).toByte()
        p[1] = 0x78; p[2] = 0x00; p[3] = 0x02
        p[4] = hour12.toByte(); p[5] = minute.toByte(); p[6] = second.toByte()
        if (pm) { p[7] = 0x01; p[8] = 0x10; p[9] = 0x04 } else { p[7] = 0x00; p[8] = 0x00; p[9] = 0x05 }
        return build(IqubeKind.HEARTBEAT, p)
    }

    /** W3 / C3: the caller's name (or number). */
    fun call(caller: String): ByteArray = build(IqubeKind.CALL, text(caller))

    /** W4 / C4: "App: Sender". Takes a [MessageCue], which has no message text, so none can be sent. */
    fun message(cue: MessageCue): ByteArray = build(IqubeKind.MESSAGE, text(messageLine(cue)))

    fun messageLine(cue: MessageCue): String = "${cue.appLabel.trim()}: ${cue.sender.trim()}"

    /** W5 / C5: "Title - Artist" (either part alone when the other is blank). */
    fun music(title: String?, artist: String?): ByteArray = build(IqubeKind.MUSIC, text(musicLine(title, artist)))

    fun musicLine(title: String?, artist: String?): String =
        listOfNotNull(title?.trim()?.takeIf { it.isNotEmpty() }, artist?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" - ")

    // W1 (H1 hello), W6 (C7 nav text), W7 (C8 nav control) and W8 (C6 place) have no encoder here:
    // see [IqubeUnverifiedFrames].

    // ------------------------------------------------------------ telemetry (§7)

    /** The fields of one frame (validity rules per row); state-dependent rules live in [IqubeDecoder]. */
    fun fields(frame: IqubeFrame): List<IqubeField> = when (frame.dataId) {
        ID_BATTERY -> {
            val soc = frame.p(0)
            val range = ((frame.p(1) shl 8) or frame.p(2)) / 10.0
            // T1: a charge outside 0..100 means the frame is not what we think: drop all of it.
            if (soc > 100) emptyList()
            else listOfNotNull(IqubeField.Soc(soc, copy = false), IqubeField.RangeKm(range).takeIf { range in 0.0..MAX_RANGE_KM })
        }
        ID_STATUS -> listOfNotNull(
            when (frame.p(3)) { 1 -> IqubeField.Ignition(true); 0 -> IqubeField.Ignition(false); else -> null }, // T5
            frame.p(4).takeIf { it <= 100 }?.let { IqubeField.Soc(it, copy = true) }                            // T2
        )
        ID_TELEMETRY -> {
            val odometer = ((frame.p(0).toLong() shl 24) or (frame.p(1).toLong() shl 16) or (frame.p(2).toLong() shl 8) or frame.p(3).toLong()) / 10.0
            listOf(IqubeField.OdometerKm(odometer), IqubeField.Button(frame.p(10) and 0x7F)) // T4, T6 (B7 mask)
        }
        ID_HELLO_ACK -> listOf(IqubeField.HelloAck)
        else -> listOf(IqubeField.Unknown(frame.dataId))
    }

    /** T3 plausibility. */
    const val MAX_RANGE_KM = 300.0

    /** §8: B1-B5. Code 5 (B6) and anything else are logged, not mapped. */
    fun buttonAction(code: Int): HandlebarAction? = when (code) {
        0x01 -> HandlebarAction.NEXT
        0x02 -> HandlebarAction.PREVIOUS
        0x03 -> HandlebarAction.VOLUME_UP
        0x04 -> HandlebarAction.ASSISTANT
        else -> null
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
}

/** B8: a press is non-zero for about 0.3 s; act once, on the change from 00 to non-zero. */
class IqubeButtonEdge {
    private var last = 0

    /** The pressed code on a rising edge, else null. */
    fun accept(code: Int): Int? {
        val value = code and 0x7F
        val rising = last == 0 && value != 0
        last = value
        return if (rising) value else null
    }

    fun reset() { last = 0 }
}

/**
 * Frames -> neutral telemetry with the stateful §7 rules: T2 only until a T1 frame was seen, T4
 * never decreases, buttons on rising edges only. Counts what it drops (F1-F3, T1) for the log.
 * The scooter repeats its frames about 3 times a second (S11): a value is reported when it changes
 * (charge also every [SOC_REPEAT_MS], so the reading stays fresh).
 */
class IqubeDecoder {
    var dropped = 0; private set
    var unknown = 0; private set
    var helloAcks = 0; private set
    /** Last rising-edge button code with no mapping (B6), for the log. */
    var unmappedButton: Int? = null; private set
    var ignitionOn: Boolean? = null; private set
    var socPercent: Int? = null; private set
    var odometerKm: Double? = null; private set
    var rangeKm: Double? = null; private set
    private var primarySocSeen = false
    private var socAt = 0L
    private val buttons = IqubeButtonEdge()

    /** Pressed buttons are reported only by [accept]'s result; this decoder holds no ride state. */
    fun accept(bytes: ByteArray, time: Long): List<TelemetryEvent> {
        val frame = IqubeCodec.parse(bytes) ?: run { dropped++; return emptyList() }
        val fields = IqubeCodec.fields(frame)
        if (fields.isEmpty()) { dropped++; return emptyList() }
        val out = ArrayList<TelemetryEvent>()
        for (field in fields) when (field) {
            is IqubeField.Soc -> {
                if (!field.copy) primarySocSeen = true
                if (field.copy && primarySocSeen) continue // T2: only while no 0x13 was seen.
                if (socPercent == field.percent && time - socAt in 0 until SOC_REPEAT_MS) continue
                socPercent = field.percent
                socAt = time
                out += TelemetryEvent.Battery(Reading(0, Metric.SOC, field.percent.toDouble(), time))
            }
            is IqubeField.RangeKm -> {
                if (rangeKm == field.km) continue
                rangeKm = field.km
                out += TelemetryEvent.RangeKm(field.km)
            }
            is IqubeField.OdometerKm -> {
                val last = odometerKm
                if (last != null && field.km <= last) continue // T4: never decreases (an equal value is no news).
                odometerKm = field.km
                out += TelemetryEvent.OdometerKm(field.km)
            }
            is IqubeField.Ignition -> {
                if (ignitionOn == field.on) continue
                ignitionOn = field.on
                out += TelemetryEvent.Status(VehicleStatus(ignitionOn = field.on))
                out += TelemetryEvent.DriveStateChanged(if (field.on) DriveState.DRIVE else DriveState.STANDBY)
            }
            is IqubeField.Button -> {
                val code = buttons.accept(field.code) ?: continue
                val action = IqubeCodec.buttonAction(code)
                if (action == null) unmappedButton = code else out += TelemetryEvent.Button(action)
            }
            IqubeField.HelloAck -> helloAcks++
            is IqubeField.Unknown -> unknown++
        }
        return out
    }

    /** A new link to the same scooter: keep the odometer floor (T4); report everything else again on its first frame. */
    fun newLink() {
        buttons.reset()
        ignitionOn = null; socPercent = null; rangeKm = null; socAt = 0L
    }

    /** Another scooter (another address): no T4 floor and no T2 "primary seen" carried over from the last one. */
    fun newScooter() {
        newLink()
        odometerKm = null
        primarySocSeen = false
        unmappedButton = null
    }

    companion object {
        const val SOC_REPEAT_MS = 5_000L
    }
}

/**
 * C13: Ruta's own Maneuver -> arrow code table. Every slot is null until a tester confirms its code
 * on a real cluster with the ARROW_SWEEP diagnostics (own-cluster-test, U7); a null code means the
 * nav pair is not sent at all rather than guessed. No third-party table is used.
 */
object IqubeArrows {
    /** TODO(U7): fill each slot from own cluster tests only; do not assume runs of roundabout codes. */
    val CONFIRMED: Map<Maneuver, Int?> = mapOf(
        Maneuver.STRAIGHT to null,
        Maneuver.SLIGHT_LEFT to null, Maneuver.LEFT to null, Maneuver.SHARP_LEFT to null,
        Maneuver.SLIGHT_RIGHT to null, Maneuver.RIGHT to null, Maneuver.SHARP_RIGHT to null,
        Maneuver.U_TURN_LEFT to null, Maneuver.U_TURN_RIGHT to null,
        Maneuver.KEEP_LEFT to null, Maneuver.KEEP_RIGHT to null, Maneuver.MERGE to null,
        Maneuver.FORK_LEFT to null, Maneuver.FORK_RIGHT to null, Maneuver.RAMP_LEFT to null, Maneuver.RAMP_RIGHT to null,
        Maneuver.ROUNDABOUT_1 to null, Maneuver.ROUNDABOUT_2 to null, Maneuver.ROUNDABOUT_3 to null, Maneuver.ROUNDABOUT_4 to null,
        Maneuver.ROUNDABOUT_5 to null, Maneuver.ROUNDABOUT_6 to null, Maneuver.ROUNDABOUT_7 to null,
        Maneuver.ROUNDABOUT_OTHER to null, Maneuver.ROUNDABOUT_COUNTERCLOCKWISE to null,
        Maneuver.FERRY to null, Maneuver.FERRY_TRAIN to null, Maneuver.WRONG_WAY to null,
        Maneuver.DESTINATION to null, Maneuver.DEPART to null, Maneuver.UNKNOWN to null
    )

    /** C13 fallback: the nearest maneuver to try next; the chain ends at STRAIGHT. */
    private val NEAREST: Map<Maneuver, Maneuver> = mapOf(
        Maneuver.SLIGHT_LEFT to Maneuver.LEFT, Maneuver.SHARP_LEFT to Maneuver.LEFT, Maneuver.U_TURN_LEFT to Maneuver.SHARP_LEFT,
        Maneuver.KEEP_LEFT to Maneuver.SLIGHT_LEFT, Maneuver.FORK_LEFT to Maneuver.KEEP_LEFT, Maneuver.RAMP_LEFT to Maneuver.SLIGHT_LEFT,
        Maneuver.SLIGHT_RIGHT to Maneuver.RIGHT, Maneuver.SHARP_RIGHT to Maneuver.RIGHT, Maneuver.U_TURN_RIGHT to Maneuver.SHARP_RIGHT,
        Maneuver.KEEP_RIGHT to Maneuver.SLIGHT_RIGHT, Maneuver.FORK_RIGHT to Maneuver.KEEP_RIGHT, Maneuver.RAMP_RIGHT to Maneuver.SLIGHT_RIGHT,
        Maneuver.ROUNDABOUT_1 to Maneuver.ROUNDABOUT_OTHER, Maneuver.ROUNDABOUT_2 to Maneuver.ROUNDABOUT_OTHER,
        Maneuver.ROUNDABOUT_3 to Maneuver.ROUNDABOUT_OTHER, Maneuver.ROUNDABOUT_4 to Maneuver.ROUNDABOUT_OTHER,
        Maneuver.ROUNDABOUT_5 to Maneuver.ROUNDABOUT_OTHER, Maneuver.ROUNDABOUT_6 to Maneuver.ROUNDABOUT_OTHER,
        Maneuver.ROUNDABOUT_7 to Maneuver.ROUNDABOUT_OTHER
    )

    /** The code to send for [maneuver], following C13's fallbacks; null = send no nav pair. */
    fun code(maneuver: Maneuver, table: Map<Maneuver, Int?> = CONFIRMED): Int? {
        var current: Maneuver? = maneuver
        val seen = HashSet<Maneuver>()
        while (current != null && seen.add(current)) {
            table[current]?.let { return it }
            current = NEAREST[current] ?: if (current != Maneuver.STRAIGHT) Maneuver.STRAIGHT else null
        }
        return null
    }

    /** The maneuvers a confirmed code exists for (Capabilities.nav). */
    fun confirmed(table: Map<Maneuver, Int?> = CONFIRMED): Set<Maneuver> = table.filterValues { it != null }.keys

    /** C13 ARROW_SWEEP: codes 0..63 only. */
    val SWEEP_CODES: IntRange = 0..63
}
