package dev.codesurgen.ruta

import java.util.UUID

/*
 * Brand profiles (MULTIBRAND-PLAN §3.2-3.4). Pure Kotlin, host-tested. A profile says how to find
 * and recognise a brand's scooter, how it pairs, what it can show, and what Ruta may write to it.
 * Experimental brands are matched only while the rider has turned their switch on.
 */

/** Hero Vida: today's behaviour, with every rule delegating to the code it came from. */
object HeroVidaProfile : BrandProfile {
    /** Prefix of the paired-device filter for the scooter picker (unchanged from ScooterConnection.bondedScooters). */
    private const val BONDED_PREFIX = "HMC"

    /** Characteristics Ruta writes on a Hero TCU (all plaintext). Hero service two is never among them. */
    val WRITABLE: Set<UUID> = setOf(
        Tcu.OS_INFO, Tcu.PHONE_HEARTBEAT, Tcu.STATS_REQUEST,
        Tcu.PHONE_STATE, Tcu.CALLER_INFO, Tcu.NAV_INFO, Tcu.MUSIC_INFO, Tcu.MUSIC_META
    )

    /** What ScooterConnection needs after discovery (in any service) before it goes on. */
    val REQUIRED: Set<UUID> = setOf(Tcu.TCU_HEARTBEAT, Tcu.PHONE_HEARTBEAT, Tcu.STATS_REQUEST, Tcu.STATS_UPDATE)

    override val brand = Brand.HERO_VIDA
    override val experimental = false
    override val pairing: PairingMethod = PairingMethod.Pin(PairingRules.PIN_MIN, PairingRules.PIN_MAX)
    override val nameIsConclusive = true
    override val defaultKmPerPercent = RangeModel.DEFAULT_KM_PER_PERCENT
    override val kmPerPercentRange = RangeModel.MIN_KM_PER_PERCENT..RangeModel.MAX_KM_PER_PERCENT
    override val writes = WritePolicy { characteristic, _ -> characteristic in WRITABLE }

    override val caps = Capabilities(
        packCount = 2, health = true, temperature = true, energy = true,
        rangeSource = RangeSource.ESTIMATED, odometer = false, charging = ChargingSource.INFERRED,
        ignition = true, handleLock = true, immobilised = true, speedLimit = true, rideMode = false,
        nav = NavLimits(RoadNames.TFT_CHARS, sendsEta = true, sendsNextTurn = true, maneuvers = Maneuver.heroSymbols()),
        callerName = true, handlebarAnswer = true, missedCounts = true,
        message = MessageStyle.SONG_LINE_OPT_IN, music = MusicStyle.TITLE_AND_ARTIST,
        buttons = HardControlEvent.entries.mapNotNull { it.toAction() }.toSet(),
        clusterClock = true,
        displaySetupSteps = listOf(
            DisplayStep("settings", "VX2 Go (including 3.4 kWh) has no widget menu. On VX2 Plus, hold the toggle and turn on Display › Widgets › Navigation."),
            DisplayStep("notifications", "Allow navigation notifications for Google Maps. Give Ruta notification access."),
            DisplayStep("electric_moped", "In Ruta, turn on Navigate › Scooter display."),
            DisplayStep("map", "Start navigation in Google Maps. Check the next turn in Ruta and on the scooter.")
        ),
        diagnostics = setOf(DiagTool.HERO_STATS_PROBE, DiagTool.HERO_DISPLAY_TEST, DiagTool.ROAD_WIDTH_TEST, DiagTool.HERO_UNIT_RESET),
        maxKmh = 80
    )

    override val copy = BrandCopy(
        officialAppName = "Vida app",
        closeOfficialApp = "Close the Vida app",
        pinHelp = "Your PIN is on the official Vida app's home screen (\"USE PIN\") while Bluetooth is disconnected.",
        notAffiliated = "Not affiliated with Hero MotoCorp or Vida.",
        chip = "Vida",
        unverifiedChip = "Vida"
    )

    /** Same rule as [PairingRules.isScooter]: the TCU info service, else an "HMC_" name. */
    override fun match(ad: Advert): MatchStrength = when {
        PairingRules.isScooter(null, ad.serviceUuids.map { it.toString() }) -> MatchStrength.SERVICE
        PairingRules.isScooter(ad.name) -> MatchStrength.NAME
        else -> MatchStrength.NONE
    }

    override fun matchBondedName(name: String?): Boolean = name.orEmpty().startsWith(BONDED_PREFIX, ignoreCase = true)

    override fun validate(services: Map<UUID, Set<UUID>>): Boolean {
        val found = services.values.flatten().toSet()
        return REQUIRED.all { it in found }
    }
}

/**
 * TVS iQube (P1 telemetry + P2 cluster outputs), registered only behind the Experimental switch.
 * Facts from docs/protocols/tvs-iqube.md (row IDs cited); frames are built by IqubeCodec and the
 * link is IqubeAdapter.
 */
object IqubeProfile : BrandProfile {
    /** Spec G1. */
    val SERVICE: UUID = UUID.fromString("5456534d-5647-5341-5342-454e544f5251")
    /** Spec G2: scooter → phone frames (notify). */
    val NOTIFY: UUID = UUID.fromString("00005354-0000-1000-8000-00805f9b34fb")
    /** Spec G3: phone → scooter frames (write). */
    val WRITE: UUID = UUID.fromString("00005352-0000-1000-8000-00805f9b34fb")
    /** Spec N1-N6: vehicle, accessory or phone-identity control. Never sent, whatever P1/P2 allow. */
    val NEVER_SEND_DATA_IDS: Set<Int> = setOf(0xF1, 0x57, 0x12, 0x80, 0x81, 0x52)
    /** Spec C2: one 17-character text frame. */
    const val TEXT_CHARS = 17

    private val NAME_WORDS = listOf("TVS", "IQUBE")

    override val brand = Brand.TVS_IQUBE
    override val experimental = true
    override val pairing: PairingMethod = PairingMethod.Open
    /** Spec D2: "TVS" also names other TVS models with other GATT layouts. */
    override val nameIsConclusive = false
    /** Placeholder until P0b seeds it from the scooter's own range (rangeSource SCOOTER). */
    override val defaultKmPerPercent = RangeModel.DEFAULT_KM_PER_PERCENT
    override val kmPerPercentRange = RangeModel.MIN_KM_PER_PERCENT..RangeModel.MAX_KM_PER_PERCENT
    /**
     * Spec §10: only G3, only well-formed frames of an allowlisted kind that may reach the radio
     * ([IqubeKind.onRadio]); the never-send DataIds are denied first. Default deny otherwise.
     */
    override val writes = WritePolicy { characteristic, bytes -> characteristic == WRITE && allowedFrame(bytes) }

    private fun allowedFrame(bytes: ByteArray): Boolean {
        val dataId = bytes.getOrNull(1)?.toInt()?.and(0xFF) ?: return false
        if (dataId in NEVER_SEND_DATA_IDS) return false
        return IqubeCodec.radioAllows(bytes)
    }

    /** Turn-by-turn only once both nav frame kinds may reach the radio and at least one arrow is confirmed (C13, U6, U7). */
    private val nav: NavLimits? = IqubeArrows.confirmed().takeIf {
        it.isNotEmpty() && IqubeKind.NAV_TEXT.onRadio && IqubeKind.NAV_CONTROL.onRadio
    }?.let { NavLimits(TEXT_CHARS, sendsEta = false, sendsNextTurn = false, maneuvers = it) }

    override val caps = Capabilities(
        packCount = 1, health = false, temperature = false, energy = false,
        rangeSource = RangeSource.SCOOTER, odometer = true, charging = ChargingSource.INFERRED,
        ignition = true, handleLock = false, immobilised = false, speedLimit = false, rideMode = false,
        nav = nav,
        callerName = IqubeKind.CALL.onRadio, handlebarAnswer = false, missedCounts = false,
        message = if (IqubeKind.MESSAGE.onRadio) MessageStyle.CARD else MessageStyle.NONE,
        music = if (IqubeKind.MUSIC.onRadio) MusicStyle.ONE_LINE else MusicStyle.NONE,
        // Spec B1-B5 (B4: volume down sends nothing; B6 is not mapped).
        buttons = setOf(HandlebarAction.NEXT, HandlebarAction.PREVIOUS, HandlebarAction.VOLUME_UP, HandlebarAction.ASSISTANT),
        // H3: the heartbeat sets the cluster clock; sent only when the scooter needs it (S4/S5).
        clusterClock = IqubeKind.HEARTBEAT.onRadio,
        displaySetupSteps = emptyList(),
        // C13 ARROW_SWEEP sends nav control frames, so it exists only once those may reach the radio.
        diagnostics = if (IqubeKind.NAV_CONTROL.onRadio && IqubeKind.NAV_TEXT.onRadio) setOf(DiagTool.ARROW_SWEEP) else emptySet(),
        maxKmh = 80
    )

    override val copy = BrandCopy(
        officialAppName = "TVS Connect",
        closeOfficialApp = "Close TVS Connect first",
        pinHelp = null,
        notAffiliated = "Not affiliated with TVS Motor Company.",
        chip = "iQube · Preview",
        unverifiedChip = "TVS (unverified)"
    )

    /** Spec D2/D3: the G1 service in the advert, else a name containing "TVS" or "IQUBE". */
    override fun match(ad: Advert): MatchStrength {
        if (SERVICE in ad.serviceUuids) return MatchStrength.SERVICE
        val name = ad.name.orEmpty().uppercase()
        return if (NAME_WORDS.any { it in name }) MatchStrength.NAME else MatchStrength.NONE
    }

    /** Spec S12: an iQube is never bonded. */
    override fun matchBondedName(name: String?) = false

    /** Spec G6: G1 with both G2 and G3. */
    override fun validate(services: Map<UUID, Set<UUID>>): Boolean =
        services[SERVICE]?.let { NOTIFY in it && WRITE in it } == true
}

object BrandRegistry {
    /** Order breaks ties between equal matches. */
    private val ALL: List<BrandProfile> = listOf(HeroVidaProfile, IqubeProfile)

    /** The brands Ruta may show and match; experimental ones only when [experimentalOn]. */
    fun profiles(experimentalOn: Boolean): List<BrandProfile> = ALL.filter { experimentalOn || !it.experimental }

    /** The best match for [ad] (highest [MatchStrength]); null when no brand matches. */
    fun identify(ad: Advert, experimentalOn: Boolean): BrandMatch? {
        var best: BrandMatch? = null
        for (profile in profiles(experimentalOn)) {
            val strength = profile.match(ad)
            if (strength != MatchStrength.NONE && (best == null || strength > best.strength)) best = BrandMatch(profile, strength)
        }
        return best
    }

    /** The brand of a device in Android's paired list (name only); null when none claims it. */
    fun bondedBrand(name: String?, experimentalOn: Boolean): BrandProfile? = profiles(experimentalOn).firstOrNull { it.matchBondedName(name) }

    /** Every brand has a profile, experimental or not (saved scooters keep theirs). */
    fun of(brand: Brand): BrandProfile = ALL.first { it.brand == brand }
}

/**
 * Critic 1 / spec S12: may Ruta connect to a saved scooter without a tap (launch, Bluetooth on)?
 * PIN brands: only when Android is paired with it ([bonded], asked first, as before) or its PIN is
 * saved. Open brands: always (they are never bonded and have no PIN).
 */
fun BrandProfile.mayAutoConnect(bonded: () -> Boolean, hasPin: Boolean): Boolean = when (pairing) {
    PairingMethod.Open -> true
    is PairingMethod.Pin -> bonded() || hasPin
}
