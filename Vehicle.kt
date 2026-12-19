package dev.codesurgen.ruta

import java.util.UUID

/*
 * Brand-neutral vehicle model (MULTIBRAND-PLAN §3.2). Pure Kotlin (no android.*), so test.sh
 * compiles it on the host. Brand profiles are in Brands.kt; each brand's GATT code sits behind
 * [VehicleAdapter] (Hero Vida: HeroVidaAdapter.kt). Raw protocol codes never cross this file:
 * a driver turns them into these types.
 */

// ---------------------------------------------------------------- link and battery state
// Moved unchanged from ScooterConnection.kt and Host.kt so pure files can use them.

enum class LinkPhase { IDLE, CONNECTING, READY }

/**
 * What the UI may claim about the cluster's music (0x0304/0x0305) or call (0x0301/0x0302) lines.
 * A queued write proves nothing: SHOWING needs the TCU's acknowledgement of the latest completed
 * write; REJECTED means that write finally failed. IDLE = nothing to show (no music session, no
 * call, or music hidden during a call); OFF = turned off in Ruta.
 */
enum class ClusterFeed { UNAVAILABLE, OFF, IDLE, SENDING, SHOWING, REJECTED }

/** One pack (or the scooter total) as last reported; null = never reported. */
data class PackSnapshot(
    val soc: Double? = null,
    val health: Double? = null,
    val energy: Double? = null,
    val temperatureC: Double? = null,
    /** Raw BMS status word: 4 = Drive, 0/2 = Standby (show via [DriveState], never raw). */
    val status: Int? = null,
    /** Time of the newest reading in this pack (0 = none). */
    val updatedAt: Long = 0L
)

/**
 * Latest BMS values (last-known values survive a disconnect). [fresh] false = show them dimmed.
 * [pack1]/[pack2] are labelled "F"/"R" in the UI (DESIGN › Home).
 */
data class BatterySnapshot(
    val total: PackSnapshot = PackSnapshot(),
    val pack1: PackSnapshot = PackSnapshot(),
    val pack2: PackSnapshot = PackSnapshot(),
    /** Link READY and the total charge reading is at most 90 s old. */
    val fresh: Boolean = false,
    val updatedAt: Long = 0L
) {
    val hasData: Boolean get() = updatedAt > 0L
    /** |pack1 − pack2| charge in points, when both are known. */
    val imbalance: Double? get() {
        val a = pack1.soc ?: return null
        val b = pack2.soc ?: return null
        return kotlin.math.abs(a - b)
    }

    companion object {
        const val FRESH_MS = 90_000L

        /** Builds a snapshot from per-pack readings (pack 0 = total, 1, 2). */
        fun of(reading: (Int, Metric) -> Reading?, now: Long, linkReady: Boolean): BatterySnapshot {
            fun pack(n: Int): PackSnapshot {
                val values = Metric.entries.associateWith { reading(n, it) }
                return PackSnapshot(
                    soc = values[Metric.SOC]?.value,
                    health = values[Metric.HEALTH]?.value,
                    energy = values[Metric.ENERGY]?.value,
                    temperatureC = values[Metric.TEMPERATURE]?.value,
                    status = values[Metric.STATUS]?.value?.toInt(),
                    updatedAt = values.values.maxOfOrNull { it?.time ?: 0L } ?: 0L
                )
            }
            val total = pack(0)
            val socAt = reading(0, Metric.SOC)?.time ?: 0L
            val one = pack(1); val two = pack(2)
            return BatterySnapshot(
                total = total, pack1 = one, pack2 = two,
                fresh = linkReady && socAt > 0 && now - socAt in 0..FRESH_MS,
                updatedAt = maxOf(total.updatedAt, one.updatedAt, two.updatedAt)
            )
        }
    }
}

/** Scooter state glyph in the cluster centre: bolt / electric_moped / local_parking. */
enum class DriveState(val label: String, val icon: String) {
    UNKNOWN("—", "electric_moped"),
    STANDBY("Standby", "local_parking"),
    DRIVE("Drive", "electric_moped"),
    CHARGING("Charging", "bolt");

    companion object {
        /** DESIGN F8: status 4 = Drive, 0/2 = Standby; charging wins. */
        fun of(status: Int?, charging: Boolean): DriveState = when {
            charging -> CHARGING
            status == 4 -> DRIVE
            status == 0 || status == 2 -> STANDBY
            else -> UNKNOWN
        }
    }
}

// ---------------------------------------------------------------- brands and capabilities

/** A supported scooter brand. [id] is stored in prefs (and later the history); never rename it. */
enum class Brand(val id: String, val displayName: String) {
    HERO_VIDA("hero_vida", "Vida"),
    TVS_IQUBE("tvs_iqube", "iQube");

    companion object {
        /** Unknown or missing id (every scooter saved before multi-brand) → [HERO_VIDA]. */
        fun of(id: String?): Brand = entries.firstOrNull { it.id == id } ?: HERO_VIDA
    }
}

/** One BLE advertisement, without Android types so matching is host-testable. */
data class Advert(
    val address: String,
    val name: String?,
    val rssi: Int,
    val serviceUuids: List<UUID> = emptyList(),
    val manufacturerData: Map<Int, ByteArray> = emptyMap()
)

/** How strongly an advertisement matches a brand; SERVICE beats NAME. */
enum class MatchStrength { NONE, NAME, SERVICE }

/** How a brand's scooter pairs with the phone. */
sealed interface PairingMethod {
    /** Plain GATT: no bond and nothing to ask the rider. Ruta never answers a pairing request for it. */
    object Open : PairingMethod { override fun toString() = "Open" }

    /** Android bond answered with a PIN the rider supplies (never one extracted from a vendor app). */
    data class Pin(val minDigits: Int, val maxDigits: Int) : PairingMethod
}

enum class RangeSource { ESTIMATED, SCOOTER }
enum class ChargingSource { REPORTED, INFERRED }
enum class MessageStyle { NONE, SONG_LINE_OPT_IN, CARD }
enum class MusicStyle { NONE, TITLE_AND_ARTIST, ONE_LINE }
enum class HandlebarAction { PLAY_PAUSE, NEXT, PREVIOUS, VOLUME_UP, VOLUME_DOWN, MUTE, ANSWER, REJECT, ASSISTANT }
enum class DiagTool { HERO_STATS_PROBE, HERO_DISPLAY_TEST, ROAD_WIDTH_TEST, HERO_UNIT_RESET, FRAME_LOG, ARROW_SWEEP }

/** Turn-by-turn on the scooter display. [maneuvers]: only symbols verified on a real display. */
data class NavLimits(val roadChars: Int, val sendsEta: Boolean, val sendsNextTurn: Boolean, val maneuvers: Set<Maneuver>)

/** Static per brand (later per model). The UI decides what to show from this alone. */
data class Capabilities(
    /** 2 = Vida front/rear packs, 1 = one pack. Pack 0 (the total) is always reported. */
    val packCount: Int,
    val health: Boolean,
    val temperature: Boolean,
    val energy: Boolean,
    val rangeSource: RangeSource,
    val odometer: Boolean,
    val charging: ChargingSource,
    val ignition: Boolean,
    val handleLock: Boolean,
    val immobilised: Boolean,
    val speedLimit: Boolean,
    val rideMode: Boolean,
    /** Null = no turn-by-turn on this display. */
    val nav: NavLimits?,
    val callerName: Boolean,
    val handlebarAnswer: Boolean,
    val missedCounts: Boolean,
    val message: MessageStyle,
    val music: MusicStyle,
    val buttons: Set<HandlebarAction>,
    val clusterClock: Boolean,
    /** Display setup instructions. An empty list hides the setup page. */
    val displaySetupSteps: List<DisplayStep>,
    val diagnostics: Set<DiagTool>,
    /** Speed gauge scale. */
    val maxKmh: Int
) {
    /** True when Ruta sends anything to the scooter's display. */
    val clusterOutputs: Boolean
        get() = nav != null || callerName || message != MessageStyle.NONE || music != MusicStyle.NONE || clusterClock
}

data class DisplayStep(val icon: String, val text: String)

/** Per-brand copy, plain text only (no logos, vendor fonts or colours). */
data class BrandCopy(
    /** "Vida app", "TVS Connect". */
    val officialAppName: String,
    val closeOfficialApp: String,
    /** Where the rider finds the PIN; null when the brand pairs without one. */
    val pinHelp: String?,
    val notAffiliated: String,
    /** Scan-row chip once the brand is certain. */
    val chip: String,
    /** Scan-row chip for a name-only match that does not prove the brand. */
    val unverifiedChip: String
)

/**
 * What a brand allows on the radio. Default deny: anything not allowed must never be written.
 * Adapters built on [GattTransport] (P1 onwards) pass every outgoing frame through [checked]. Hero
 * Vida's ScooterConnection predates this and writes directly; its writes are pinned to this policy
 * statically by InvariantTest (and SimulatedGattTest), not checked at runtime.
 */
fun interface WritePolicy {
    fun allows(characteristic: UUID, bytes: ByteArray): Boolean

    /** [frame] when allowed; throws otherwise, before anything reaches the radio. */
    fun checked(frame: OutFrame): OutFrame {
        require(allows(frame.characteristic, frame.bytes)) { "Write to ${frame.characteristic} is not allowed for this brand" }
        return frame
    }

    companion object {
        val NONE = WritePolicy { _, _ -> false }
    }
}

interface BrandProfile {
    val brand: Brand
    /** Shown and matched only while the rider has turned the brand's Experimental switch on. */
    val experimental: Boolean
    val pairing: PairingMethod
    val caps: Capabilities
    val copy: BrandCopy
    val defaultKmPerPercent: Double
    val kmPerPercentRange: ClosedFloatingPointRange<Double>
    /** A NAME match alone proves the brand (a prefix only this brand uses); else it needs SERVICE or [validate]. */
    val nameIsConclusive: Boolean
    val writes: WritePolicy
    fun match(ad: Advert): MatchStrength
    /** Android's paired-device list (name only) for the scooter picker. */
    fun matchBondedName(name: String?): Boolean
    /** After discovery: does this GATT table (service → characteristics) belong to this brand? */
    fun validate(services: Map<UUID, Set<UUID>>): Boolean
}

/** One advertisement matched to [profile]. */
data class BrandMatch(val profile: BrandProfile, val strength: MatchStrength) {
    /** The match proves the brand (critic 11: a name-only "TVS" match does not prove an iQube). */
    val claimed: Boolean
        get() = strength == MatchStrength.SERVICE || (strength == MatchStrength.NAME && profile.nameIsConclusive)

    /** Scan-row chip text. */
    val chip: String get() = if (claimed) profile.copy.chip else profile.copy.unverifiedChip
}

// ---------------------------------------------------------------- telemetry

/** Nullable everywhere: null = unknown or unsupported (check caps to tell them apart). */
data class VehicleStatus(
    val ignitionOn: Boolean? = null,
    val handleLocked: Boolean? = null,
    val immobilised: Boolean? = null,
    val rideMode: String? = null,
    val speedLimitKmh: Int? = null
)

/** Never VIN, IMEI or other identifiers. */
data class ScooterInfo(val firmware: String?, val hardware: String?, val protocol: String?, val extra: Map<String, String> = emptyMap())

/** What a driver reports; raw codes and unit guesses never leave the driver. */
sealed interface TelemetryEvent {
    /** Pack 0 (the total) always; packs 1..n only when caps.packCount > 1. */
    data class Battery(val reading: Reading) : TelemetryEvent
    data class Status(val status: VehicleStatus) : TelemetryEvent
    data class Info(val info: ScooterInfo) : TelemetryEvent
    /** Only with RangeSource.SCOOTER. */
    data class RangeKm(val km: Double) : TelemetryEvent
    data class OdometerKm(val km: Double) : TelemetryEvent
    /** Only with ChargingSource.REPORTED. */
    data class Charging(val charging: Boolean) : TelemetryEvent
    data class Button(val action: HandlebarAction) : TelemetryEvent
    data class DriveStateChanged(val state: DriveState) : TelemetryEvent
}

/** UI model: everything optional; null = unknown or unsupported (check caps to tell them apart). */
data class VehicleSnapshot(
    val brand: Brand,
    val socPercent: Double?,
    /** Size == caps.packCount. */
    val packs: List<PackSnapshot>,
    val rangeKm: Double?,
    val rangeSource: RangeSource,
    val odometerKm: Double?,
    val healthPercent: Double?,
    val temperatureC: Double?,
    val charging: Boolean?,
    val drive: DriveState,
    val status: VehicleStatus,
    val time: Long
) {
    /** The state screens show: charging (when known, e.g. iQube T9 inferred) wins over [drive], like DriveState.of. */
    val shownDrive: DriveState get() = if (charging == true) DriveState.CHARGING else drive
}

// ---------------------------------------------------------------- cluster outputs

/**
 * Turn symbols, brand-neutral. Each brand maps them to its own codes (Hero: Maneuver.fromHero /
 * toHero in TcuProtocol.kt). ROUNDABOUT_1..7 carry the exit; ROUNDABOUT_OTHER is clockwise with
 * the exit unknown (India drives on the left).
 */
enum class Maneuver {
    STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT,
    U_TURN_LEFT, U_TURN_RIGHT, KEEP_LEFT, KEEP_RIGHT, MERGE, FORK_LEFT, FORK_RIGHT, RAMP_LEFT, RAMP_RIGHT,
    ROUNDABOUT_1, ROUNDABOUT_2, ROUNDABOUT_3, ROUNDABOUT_4, ROUNDABOUT_5, ROUNDABOUT_6, ROUNDABOUT_7,
    ROUNDABOUT_OTHER, ROUNDABOUT_COUNTERCLOCKWISE,
    FERRY, FERRY_TRAIN, WRONG_WAY, DESTINATION, DEPART, UNKNOWN;

    companion object
}

data class NavCue(
    val maneuver: Maneuver,
    val toTurnM: Int?,
    val road: String?,
    val remainingM: Int?,
    val remainingMin: Int?,
    val arrivalMinuteOfDay: Int?,
    val next: Maneuver?
)
data class CallCue(val state: CallState, val callerName: String?)
data class MusicCue(val title: String?, val artist: String?, val playing: Boolean, val volumePercent: Int?, val progress: Float?)
/** Sender only, never the message text. */
data class MessageCue(val appLabel: String, val sender: String)
data class PhoneCue(val missedCalls: Int?, val unread: Int?, val batteryPercent: Int?, val clockMs: Long)

enum class ClusterChannel { NAV, CALL, MUSIC, MESSAGE }

/** Phone-side cues to the scooter display. The adapter decides when to send; null clears a channel. */
interface ClusterSink {
    fun phone(cue: PhoneCue)
    fun nav(cue: NavCue?)
    fun call(cue: CallCue?)
    fun music(cue: MusicCue?)
    fun message(cue: MessageCue?)
    fun feed(channel: ClusterChannel): ClusterFeed
}

data class TextLimits(val road: Int, val callerName: Int, val musicLine: Int, val message: Int, val asciiOnly: Boolean)

/** One write for the radio. Built only by a brand's [ClusterCodec] and passed through its [WritePolicy]. */
class OutFrame(val characteristic: UUID, bytes: ByteArray, val delayMs: Long = 0) {
    private val data = bytes.copyOf()
    val bytes: ByteArray get() = data.copyOf()

    override fun equals(other: Any?) =
        other is OutFrame && other.characteristic == characteristic && other.data.contentEquals(data) && other.delayMs == delayMs
    override fun hashCode() = (characteristic.hashCode() * 31 + data.contentHashCode()) * 31 + delayMs.hashCode()
    override fun toString() = "OutFrame(${characteristic.toString().substring(4, 8)}, ${data.hex()}, +${delayMs} ms)"
}

/** Pure per-brand encoders: what bytes a cue becomes (the adapter owns when to send them). */
interface ClusterCodec {
    val limits: TextLimits
    fun nav(cue: NavCue): List<OutFrame>
    fun call(cue: CallCue): List<OutFrame>
    fun music(cue: MusicCue): List<OutFrame>
    fun message(cue: MessageCue): List<OutFrame>
    fun phone(cue: PhoneCue): List<OutFrame>
}

// ---------------------------------------------------------------- adapters

/** Callbacks from a [VehicleAdapter] into the shell; main thread. Same shape as ScooterConnection's. */
interface VehicleEvents {
    fun status(text: String)
    fun log(line: String)
    fun telemetry(event: TelemetryEvent)
    fun connected()
    /** [linkLost]: dropped by itself and the adapter is reconnecting; false: the link is over. */
    fun ended(linkLost: Boolean)
    /** Frame-log diagnostics only; [direction] '>' (to the scooter) or '<'. */
    fun frame(direction: Char, bytes: ByteArray) {}
}

/** One live connection to one scooter of [profile]'s brand. Main thread only. */
interface VehicleAdapter {
    val profile: BrandProfile
    val phase: LinkPhase
    val reconnecting: Boolean
    /** MAC of the scooter being connected or last connected; null before the first connect. */
    val address: String?
    /** Null when the brand has no display outputs. */
    val cluster: ClusterSink?
    /** [pin] only for PairingMethod.Pin brands, from SecureStore; null = the adapter reads the saved one. */
    fun connect(mac: String, pin: String?)
    /** User-initiated (Disconnect, notification, app closing): ends the link and any reconnection. */
    fun disconnect() = disconnect(showStatus = true)
    /** As [disconnect]; [showStatus] false skips the "Disconnected" status line (switching scooters, cancel). */
    fun disconnect(showStatus: Boolean)
    /** Asks the scooter for fresh telemetry when the brand supports it. */
    fun refresh()
    fun setFeatures(nav: Boolean, music: Boolean, calls: Boolean, messages: Boolean, handlebar: Boolean)
}

/**
 * Whether an adapter built for [profile] may connect to a scooter of [brand]: only its own brand.
 * The shell picks the adapter by brand (MainActivity.adapterFor); this stays as the second line in
 * the shell and in each adapter's connect (docs/ARCHITECTURE.md, "Adding a brand").
 */
fun adapterDrives(profile: BrandProfile, brand: Brand): Boolean = profile.brand == brand
