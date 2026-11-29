package dev.codesurgen.ruta.scootersim

import dev.codesurgen.ruta.IqubeTimers
import dev.codesurgen.ruta.SimPhase
import dev.codesurgen.ruta.SimRide
import dev.codesurgen.ruta.SimRideState
import java.util.UUID

/*
 * A simulated Hero Vida TCU for Ruta's real ScooterConnection, from docs/protocols/hero-vida.md.
 * It decodes on its own (no TcuProtocol.kt), so tests/VidaPeerTest.kt cross-checks Ruta's encoders
 * and parsers against it.
 *
 * Offered: service one (0x0101-0x0105), service three "ICBT" (0x0301-0x0307) and a stats service
 * (0x0401/0x0402). Service two (AES commands, 0x0201-0x0203) is NOT offered at all, and nothing here
 * knows its UUIDs. 0x0106 (ESYNC) is optional and absent, like on the VX2.
 *
 * The ride (parked, ignition on, riding, parked, charging) is Ruta's pure SimRide script, so both
 * modes share one timeline. Synthetic values only: IMEI/VIN are placeholders.
 */
class VidaPeer(
    private val timers: IqubeTimers,
    private val log: (String) -> Unit,
    override val name: String = NAME
) : ScooterPeer {
    override val mode: String = "vida"
    /** Ruta matches HMC_ by name, and this service UUID in the advert (SERVICE match). */
    override val advertisedService: UUID = INFO_SERVICE

    override val services: List<SimService> = listOf(
        SimService(INFO_SERVICE, listOf(
            SimChar(TCU_INFO, Prop.READ),
            SimChar(OS_INFO, Prop.WRITE),
            SimChar(PHONE_HEARTBEAT, Prop.WRITE),
            SimChar(TCU_HEARTBEAT, Prop.NOTIFY),
            SimChar(VEHICLE_STATE, Prop.READ or Prop.NOTIFY)
        )),
        SimService(ICBT_SERVICE, listOf(
            SimChar(PHONE_STATE, Prop.WRITE), SimChar(CALLER, Prop.WRITE), SimChar(NAV, Prop.WRITE),
            SimChar(MUSIC_STATE, Prop.WRITE), SimChar(SONG, Prop.WRITE),
            SimChar(BUTTONS, Prop.READ or Prop.INDICATE),
            SimChar(VOICE, Prop.WRITE)
        )),
        SimService(STATS_SERVICE, listOf(SimChar(STATS_REQUEST, Prop.WRITE), SimChar(STATS_UPDATE, Prop.NOTIFY)))
    )

    private val bornAt = timers.now()
    private var link: PeerLink? = null
    private val subscribed = HashSet<UUID>()
    private val cancels = ArrayList<() -> Unit>()
    private var statsCancel: (() -> Unit)? = null
    private var heartbeat = 0
    private var heartbeatsOk = 0
    /** No phone heartbeat yet on this link: Ruta's stage A sends a fixed 1 (hero-vida.md "Connect sequence"). */
    private var firstReply = true
    private var lastState: ByteArray? = null
    private var lastButtons = NO_ACTION.copyOf()
    private var pressesSent = -1L
    private var mtu = 23
    private val recent = Recent()

    // What the display shows, from the last accepted frames.
    private var clock: String? = null
    private var phoneLine: String? = null
    private var caller: String? = null
    private var nav: String? = null
    private var musicState: String? = null
    private var song: String? = null
    private var voice: String? = null
    var writes = 0; private set
    var problems = 0; private set

    fun elapsed(): Long = timers.now() - bornAt
    fun state(): SimRideState = SimRide.at(elapsed())
    val connected: Boolean get() = link != null

    // ------------------------------------------------------------ link

    override fun onConnect(link: PeerLink): Boolean {
        if (this.link != null) { log("Refused a second central (one phone at a time)"); return false }
        this.link = link
        subscribed.clear(); heartbeat = 0; heartbeatsOk = 0; firstReply = true; lastState = null; mtu = 23
        tick()
        return true
    }

    override fun onMtu(mtu: Int) { this.mtu = mtu }

    override fun onSubscribed(characteristic: UUID, enabled: Boolean) {
        if (enabled) subscribed += characteristic else subscribed -= characteristic
        log("CCCD ${short(characteristic)} ${if (enabled) "on" else "off"}")
        if (enabled && characteristic == TCU_HEARTBEAT) sendHeartbeat()
        if (enabled && characteristic == VEHICLE_STATE) { lastState = null; pushState() }
    }

    override fun onRead(characteristic: UUID): ByteArray? = when (characteristic) {
        TCU_INFO -> tcuInfo()
        VEHICLE_STATE -> vehicleState(state())
        BUTTONS -> lastButtons.copyOf()
        else -> null
    }

    override fun onDisconnected() {
        link = null
        subscribed.clear()
        cancelAll()
    }

    override fun stop() { link = null; cancelAll() }

    private fun cancelAll() {
        cancels.forEach { it() }; cancels.clear()
        statsCancel?.invoke(); statsCancel = null
    }

    private fun later(ms: Long, task: () -> Unit) {
        var cancel: (() -> Unit)? = null
        cancel = timers.schedule(ms) { cancels.remove(cancel); task() }
        cancels += cancel
    }

    private fun send(characteristic: UUID, value: ByteArray) {
        val out = link ?: return
        if (characteristic in subscribed) out.send(characteristic, value)
    }

    /** 1 Hz: vehicle state on change, scripted handlebar presses while riding. */
    private fun tick() {
        if (link == null) return
        pushState()
        val s = state()
        // Same ride-relative times as SimRide.PRESSES; Hero has its own codes for them.
        if (s.phase == SimPhase.RIDING) {
            val rideMs = (elapsed() % SimRide.CYCLE_MS) - SimRide.RIDE_START_MS
            val slot = SCRIPTED.indexOfFirst { (at, _) -> rideMs - at in 0 until TICK_MS }
            val cycle = elapsed() / SimRide.CYCLE_MS
            if (slot >= 0 && pressesSent != cycle * 10 + slot) { pressesSent = cycle * 10 + slot; press(SCRIPTED[slot].second) }
        }
        later(TICK_MS) { tick() }
    }

    private fun pushState() {
        val bytes = vehicleState(state())
        if (lastState?.contentEquals(bytes) == true) return
        lastState = bytes
        send(VEHICLE_STATE, bytes)
    }

    /** 0x0104: the TCU's counter; Ruta answers on 0x0103 with counter + 1. */
    private fun sendHeartbeat() {
        if (link == null) return
        heartbeat = (heartbeat + 1) and 0xFFFF
        send(TCU_HEARTBEAT, byteArrayOf((heartbeat shr 8).toByte(), heartbeat.toByte()))
        later(HEARTBEAT_MS) { sendHeartbeat() }
    }

    override val pressNames: List<String> get() = PRESSES.keys.toList()

    /** One 0x0306 indication (hero-vida.md "Handlebar buttons"). */
    override fun press(name: String): Boolean {
        val frame = PRESSES[name.lowercase()] ?: return false
        if (link == null || BUTTONS !in subscribed) { log("Press $name: no central subscribed to 0x0306"); return false }
        lastButtons = frame.copyOf()
        send(BUTTONS, frame)
        log("TX 0x0306 press $name · ${hex(frame)}")
        return true
    }

    // ------------------------------------------------------------ writes

    override fun onWrite(characteristic: UUID, value: ByteArray): Int {
        val spec = WRITABLE[characteristic]
        if (spec == null) {
            problems++
            note("!! write to ${short(characteristic)} (not writable) · ${hex(value)}")
            return Att.WRITE_NOT_PERMITTED
        }
        writes++
        val (label, length) = spec
        val lengthProblem = if (length != null && value.size != length) " !! expected $length bytes, got ${value.size}" else ""
        if (lengthProblem.isNotEmpty()) problems++
        val decoded = runCatching { decode(characteristic, value) }.getOrElse { "undecodable (${it.message})" }
        note("RX ${short(characteristic)} $label: $decoded$lengthProblem · ${hex(value)}")
        return Att.SUCCESS
    }

    private fun note(line: String) {
        recent.add("+%.1f s  %s".format(elapsed() / 1000.0, line))
        log(line)
    }

    private fun decode(c: UUID, v: ByteArray): String = when (c) {
        OS_INFO -> if (v.size == 1 && v[0].toInt() == 1) "Android" else "OS code ${hex(v)}"
        PHONE_HEARTBEAT -> {
            val value = u16(v, 0)
            val stageA = firstReply && value == 1
            firstReply = false
            val ok = stageA || value == ((heartbeat + 1) and 0xFFFF)
            if (ok) heartbeatsOk++ else problems++
            "reply $value" + when { stageA -> " (stage A, ok)"; ok -> " (ok)"; else -> " !! expected ${(heartbeat + 1) and 0xFFFF}" }
        }
        PHONE_STATE -> phoneStatus(v)
        CALLER -> text(v, 0, v.size).also { caller = it }.let { "\"$it\"" }
        NAV -> navFrame(v)
        MUSIC_STATE -> musicStateOf(v)
        SONG -> {
            val title = text(v, 0, 14); val artist = text(v, 14, 14)
            song = if (title.isEmpty() && artist.isEmpty()) null else "$title · $artist"
            if (song == null) "cleared" else "\"$title\" / \"$artist\""
        }
        VOICE -> (VOICE_STATES.getOrNull(v[0].toInt() and 0xFF) ?: "code ${v[0].toInt() and 0xFF}").also { voice = it }
        STATS_REQUEST -> statsRequest(v)
        else -> "?"
    }

    /** 0x0301, 8 bytes. */
    private fun phoneStatus(v: ByteArray): String {
        val b0 = u8(v, 0); val b1 = u8(v, 1); val b2 = u8(v, 2)
        val headset = b0 and 1; val missedAlert = b0 shr 1 and 1; val phone = b0 shr 2 and 1; val bars = b0 shr 3 and 7
        val signal = b1 and 7; val call = b1 shr 3 and 7; val unreadFlag = b1 shr 6 and 1
        val sync = b2 and 1; val seconds = b2 shr 1 and 63
        val minute = u8(v, 3); val hour = u8(v, 4)
        val unread = u8(v, 5) and 15; val missed = u8(v, 5) shr 4
        val duration = u16(v, 6)
        clock = "%02d:%02d:%02d".format(hour, minute, seconds) + if (sync == 1) "" else " (no sync)"
        phoneLine = "phone ${if (phone == 1) "connected" else "NOT connected"}, battery $bars/4, signal $signal/4, " +
            "call ${CALL_STATES.getOrElse(call) { "code $call" }}, unread $unread, missed $missed"
        if (call == 0 || call == 4) caller = null
        return "$clock, ${phoneLine}, headset $headset, missed alert $missedAlert, unread flag $unreadFlag" +
            (if (duration > 0) ", call ${duration}s" else "")
    }

    /** 0x0303, 27 bytes. */
    private fun navFrame(v: ByteArray): String {
        val b0 = u8(v, 0)
        val metres = b0 and 1 == 1; val active = b0 shr 2 and 1 == 1; val hour = b0 shr 4
        val minute = u8(v, 1); val distance = u16(v, 2); val turn = u8(v, 4); val pm = u8(v, 5) shr 4 and 1 == 1
        val leftH = u8(v, 6); val next = u8(v, 7); val leftKm = u16(v, 8) / 10.0; val leftMin = u8(v, 10)
        val road = text(v, 13, 14)
        val dist = if (metres) "$distance m" else "%.1f km".format(distance / 10.0)
        val line = "${if (active) "" else "END "}${turnName(turn)} in $dist onto \"$road\", then ${turnName(next)}, " +
            "%.1f km / %dh%02d left, arrive %d:%02d %s".format(leftKm, leftH, leftMin, hour, minute, if (pm) "PM" else "AM")
        nav = if (active) line else null
        return line
    }

    /** 0x0304, 3 bytes. */
    private fun musicStateOf(v: ByteArray): String {
        val b0 = u8(v, 0)
        val volume = b0 shr 3 and 15; val paused = b0 shr 7 and 1 == 1
        val progress = u8(v, 1); val active = u8(v, 2) and 1 == 1
        val line = if (!active) "no media session" else "${if (paused) "paused" else "playing"}, volume $volume/10, $progress %"
        musicState = line
        return line
    }

    /** 0x0401: [tag, enable, 0, period]. Tag 1 streams BMS frames; other tags answer once (raw). */
    private fun statsRequest(v: ByteArray): String {
        if (v.size < 4) return "too short"
        val tag = u8(v, 0); val enable = u8(v, 1) == 1; val period = u8(v, 3)
        if (tag == TAG_BMS) {
            statsCancel?.invoke(); statsCancel = null
            if (enable) {
                if (period == 0) sendBms() else streamBms()
            }
        } else if (enable) {
            later(STATS_FIRST_MS) { send(STATS_UPDATE, ByteArray(20).also { it[0] = tag.toByte() }) }
        }
        val problem = if (period % 100 != 0) " !! period not a multiple of 100" else ""
        return "tag $tag ${if (enable) "on" else "off"}, period $period ms$problem"
    }

    private fun streamBms() {
        statsCancel = timers.schedule(STATS_FIRST_MS) {
            statsCancel = null
            if (link == null) return@schedule
            sendBms()
            streamBms()
        }
    }

    private fun sendBms() {
        val frame = bmsFrame(state())
        if (mtu - 3 < frame.size) log("Note: MTU $mtu cuts the ${frame.size}-byte BMS frame (Ruta requests 247)")
        send(STATS_UPDATE, frame)
    }

    // ------------------------------------------------------------ frames the TCU sends

    /** 0x0101, 53 bytes: IMEI 15, VIN 17, firmware 3, (1), BLE protocol 3, hardware 1, part number 13. */
    fun tcuInfo(): ByteArray {
        val out = ByteArray(53)
        ascii(IMEI, 15).copyInto(out, 0)
        ascii(VIN, 17).copyInto(out, 15)
        out[32] = 0; out[33] = 2; out[34] = 88
        out[36] = 1; out[37] = 0; out[38] = 0
        out[39] = 'S'.code.toByte()
        ascii(PART, 13).copyInto(out, 40)
        return out
    }

    /** 0x0105, 6 bytes. */
    fun vehicleState(s: SimRideState): ByteArray {
        val locked = s.phase == SimPhase.PARKED && !s.ignitionOn
        val b0 = (if (s.ignitionOn) 0x80 else 0) or (if (locked) 1 shl 2 else 0)
        return byteArrayOf(b0.toByte(), 0, (2 shl 4).toByte(), ((2 shl 4) or 3).toByte(), 0, 0)
    }

    /** Stats tag 1, 26 bytes: % x 100, (degrees C + 40) x 100; pack 1 and 2 average to the scooter's charge, SOE = SOC. */
    fun bmsFrame(s: SimRideState): ByteArray {
        val status = when (s.phase) { SimPhase.RIDING -> 4; SimPhase.CHARGING -> 2; SimPhase.PARKED -> 0 }
        val soc = s.socPercent
        val p1 = (soc + 1).coerceAtMost(100); val p2 = (2 * soc - p1).coerceAtLeast(0)
        val out = ByteArray(26)
        out[0] = TAG_BMS.toByte()
        put16(out, 1, 9650); put16(out, 3, soc * 100); put16(out, 5, (31 + 40) * 100)
        out[7] = 0; out[8] = status.toByte()
        out[9] = ((status shl 4) or status).toByte()
        // SOE (energy) tracks SOC: Ruta's sleeping-pack rule (ReadingRules.asleep, SOC - SOE > 25) drops a pack otherwise.
        put16(out, 10, 9700); put16(out, 12, p1 * 100); put16(out, 14, p1 * 100); put16(out, 16, (30 + 40) * 100)
        put16(out, 18, 9600); put16(out, 20, p2 * 100); put16(out, 22, p2 * 100); put16(out, 24, (32 + 40) * 100)
        return out
    }

    // ------------------------------------------------------------ screen

    override val status: String
        get() {
            val s = state()
            val l = if (link == null) "not connected" else "connected, MTU $mtu, ${subscribed.size} subscriptions, heartbeat replies ok $heartbeatsOk"
            return "${s.phase.label} · ${s.socPercent} % · ignition ${if (s.ignitionOn) "on" else "off"} · $l · $writes writes · $problems problems"
        }

    override val display: List<String>
        get() = listOfNotNull(
            clock?.let { "Clock $it" }, phoneLine, caller?.let { "Caller: $it" }, nav?.let { "Nav: $it" },
            musicState?.let { "Music: $it" }, song?.let { "Song: $it" }, voice?.let { "Voice: $it" }
        ).ifEmpty { listOf("(nothing received yet)") }

    override fun frames(): List<String> = recent.all()

    companion object {
        /** HMC_ prefix like a real TCU; synthetic digits. */
        const val NAME = "HMC_SIM0001"
        const val IMEI = "000000000000001"
        const val VIN = "SIMVIDA0000000001"
        const val PART = "SIM-TCU-00001"

        val INFO_SERVICE: UUID = UUID.fromString("1e5af1a3-fab3-4e33-aafb-331e781ed789")
        val ICBT_SERVICE: UUID = UUID.fromString("76f2f660-db96-4e05-a871-53d0e4524e50")
        /**
         * hero-vida.md gives only the prefix of the real stats service ("f453986a-…"); Ruta finds
         * 0x0401/0x0402 by characteristic UUID in any service, so this synthetic UUID is enough.
         */
        val STATS_SERVICE: UUID = UUID.fromString("f453986a-0000-4000-8000-53494d000004")

        val TCU_INFO = uuid16(0x0101)
        val OS_INFO = uuid16(0x0102)
        val PHONE_HEARTBEAT = uuid16(0x0103)
        val TCU_HEARTBEAT = uuid16(0x0104)
        val VEHICLE_STATE = uuid16(0x0105)
        val PHONE_STATE = uuid16(0x0301)
        val CALLER = uuid16(0x0302)
        val NAV = uuid16(0x0303)
        val MUSIC_STATE = uuid16(0x0304)
        val SONG = uuid16(0x0305)
        val BUTTONS = uuid16(0x0306)
        val VOICE = uuid16(0x0307)
        val STATS_REQUEST = uuid16(0x0401)
        val STATS_UPDATE = uuid16(0x0402)

        const val TAG_BMS = 1
        const val TICK_MS = 1_000L
        const val HEARTBEAT_MS = 5_000L
        /** VX2: period 200 streams about twice a second. */
        const val STATS_FIRST_MS = 500L

        /** Writable characteristic -> (label, exact length or null). */
        val WRITABLE: Map<UUID, Pair<String, Int?>> = mapOf(
            OS_INFO to ("os" to 1), PHONE_HEARTBEAT to ("heartbeat" to 2),
            PHONE_STATE to ("phone status" to 8), CALLER to ("caller" to 14), NAV to ("turn-by-turn" to 27),
            MUSIC_STATE to ("music state" to 3), SONG to ("song" to 28), VOICE to ("voice" to 1),
            STATS_REQUEST to ("stats request" to 4)
        )

        /** 0x0306 frames; every other field at its no-action value (F0 38 00 = none). */
        val NO_ACTION: ByteArray = bytes(0xF0, 0x38, 0x00)
        val PRESSES: Map<String, ByteArray> = linkedMapOf(
            "next" to bytes(0xF0, 0x08, 0x00),
            "previous" to bytes(0xF0, 0x10, 0x00),
            "play" to bytes(0xF0, 0x00, 0x00),
            "mute" to bytes(0xF0, 0x18, 0x00),
            "volup" to bytes(0x30, 0x38, 0x00),
            "voldown" to bytes(0x70, 0x38, 0x00),
            "accept" to bytes(0xF1, 0x38, 0x00),
            "reject" to bytes(0xF2, 0x38, 0x00),
            "voice" to bytes(0xF0, 0x38, 0x01),
            "none" to NO_ACTION
        )
        /** Ride-relative scripted presses (no voice or call keys, so the phone is not driven unexpectedly). */
        val SCRIPTED: List<Pair<Long, String>> = listOf(15_000L to "next", 25_000L to "previous", 35_000L to "volup", 45_000L to "play")

        val CALL_STATES = listOf("none", "incoming", "outgoing", "active", "ended", "conference")
        val VOICE_STATES = listOf("idle", "listening", "processing", "responding", "cancelled", "negative response")
        private val TURNS = mapOf(
            0x42 to "wrong way", 0x43 to "slight left", 0x44 to "slight right", 0x45 to "sharp left", 0x46 to "sharp right",
            0x47 to "straight", 0x48 to "destination", 0x49 to "left", 0x4A to "right", 0x4B to "ramp left", 0x4C to "ramp right",
            0x4E to "roundabout right", 0x4F to "U-turn left", 0x50 to "U-turn right", 0x51 to "fork left", 0x52 to "fork right",
            0x54 to "car train", 0x55 to "roundabout left", 0x56 to "merge", 0x58 to "keep right", 0x59 to "ferry", 0x5A to "keep left"
        )

        fun turnName(code: Int): String = TURNS[code] ?: "symbol 0x%02X".format(code)
        fun short(uuid: UUID): String = "0x" + uuid.toString().substring(4, 8).uppercase()

        private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        private fun u8(v: ByteArray, i: Int) = v.getOrElse(i) { 0 }.toInt() and 0xFF
        private fun u16(v: ByteArray, i: Int) = (u8(v, i) shl 8) or u8(v, i + 1)
        private fun put16(out: ByteArray, i: Int, value: Int) { out[i] = (value shr 8).toByte(); out[i + 1] = value.toByte() }
        private fun ascii(text: String, length: Int) = ByteArray(length) { if (it < text.length) text[it].code.toByte() else 0 }
        private fun text(v: ByteArray, from: Int, length: Int): String {
            val sb = StringBuilder()
            for (i in from until minOf(v.size, from + length)) {
                val b = u8(v, i)
                if (b == 0) break
                sb.append(if (b in 0x20..0x7E) b.toChar() else '?')
            }
            return sb.toString()
        }
    }
}
