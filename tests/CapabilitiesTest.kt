package dev.codesurgen.ruta

import java.io.File

/*
 * Capabilities reproduce what the screens decided before multi-brand for Hero Vida (the screens read
 * caps since P0c; the source checks below keep the constants and the copy in step), and every
 * profile is consistent. CapsUiTest covers the screen decisions made from caps.
 */

fun main() {
    val root = repoRoot()
    heroMatchesToday(root)
    iqube()
    consistency()
    println("CapabilitiesTest: all checks passed")
}

private fun repoRoot(): File {
    var dir: File? = File(System.getProperty("user.dir")).absoluteFile
    while (dir != null) {
        if (File(dir, "test.sh").isFile && File(dir, "TcuProtocol.kt").isFile) return dir
        dir = dir.parentFile
    }
    error("CapabilitiesTest: run it from the repository (bash test.sh)")
}

private fun heroMatchesToday(root: File) {
    val hero = HeroVidaProfile
    val caps = hero.caps
    check(!hero.experimental && hero.pairing == PairingMethod.Pin(PairingRules.PIN_MIN, PairingRules.PIN_MAX))
    // Battery: total + front/rear packs, each with health, energy and temperature (BmsDecoder's metrics).
    check(caps.packCount == 2 && caps.health && caps.energy && caps.temperature)
    check(Metric.entries.containsAll(listOf(Metric.SOC, Metric.HEALTH, Metric.ENERGY, Metric.TEMPERATURE)))
    // Range is Ruta's estimate (no range field is decoded), charging is inferred, no odometer.
    check(caps.rangeSource == RangeSource.ESTIMATED && caps.charging == ChargingSource.INFERRED && !caps.odometer)
    check(hero.defaultKmPerPercent == RangeModel.DEFAULT_KM_PER_PERCENT)
    check(hero.kmPerPercentRange == RangeModel.MIN_KM_PER_PERCENT..RangeModel.MAX_KM_PER_PERCENT)
    // Home's chips: ignition, handle lock, immobilised, speed limit; ride mode is only logged.
    check(caps.ignition && caps.handleLock && caps.immobilised && caps.speedLimit && !caps.rideMode)
    val home = File(root, "HomeScreen.kt").readText()
    for (field in listOf("state.ignitionOn", "state.handleLocked", "state.immobilised", "state.speedLimit")) check(field in home) { field }
    check("rideMode" !in home)
    // Gauge scale = InstrumentCluster.MAX_KMH.
    val maxKmh = Regex("""MAX_KMH\s*=\s*(\d+)f""").find(File(root, "InstrumentCluster.kt").readText())?.groupValues?.get(1)?.toInt()
    check(caps.maxKmh == maxKmh) { "maxKmh ${caps.maxKmh}, InstrumentCluster $maxKmh" }
    // Turn-by-turn: the TFT road width, ETA and "Then …" hints, every Hero symbol.
    val nav = caps.nav ?: error("Hero has turn-by-turn")
    check(nav.roadChars == RoadNames.TFT_CHARS && nav.sendsEta && nav.sendsNextTurn)
    check(nav.maneuvers == Maneuver.heroSymbols())
    // The Go has no widget menu. Only the Plus instructions should require Widgets.
    val steps = caps.displaySetupSteps.map { it.text }
    check(steps.any { "VX2 Go" in it && "no widget" in it })
    check(steps.single { "Widgets" in it }.contains("VX2 Plus"))
    check(steps.any { "Google Maps" in it && "notification access" in it })
    for (screen in listOf("NavigateScreen.kt", "Onboarding.kt")) {
        check(Regex("""DisplaySetup.stepsView\(ctx, .*displaySetupSteps\)""").containsMatchIn(File(root, screen).readText()))
    }
    // Cluster features: caller, counts, music, sender alerts on the song line, clock, buttons.
    check(caps.callerName && caps.missedCounts && caps.clusterClock && caps.handlebarAnswer)
    check(caps.music == MusicStyle.TITLE_AND_ARTIST && caps.message == MessageStyle.SONG_LINE_OPT_IN && caps.clusterOutputs)
    check(caps.buttons == HardControlEvent.entries.mapNotNull { it.toAction() }.toSet())
    check(caps.buttons == HandlebarAction.entries.toSet()) // The Hero handlebar can do all of them.
    check(HandlebarAction.ANSWER in caps.buttons && HardControlEvent.VOICE_CANCEL.toAction() == null)
    // More › Diagnostics: probe, display test, road-name test, unit reset.
    check(caps.diagnostics == setOf(DiagTool.HERO_STATS_PROBE, DiagTool.HERO_DISPLAY_TEST, DiagTool.ROAD_WIDTH_TEST, DiagTool.HERO_UNIT_RESET))
    val more = File(root, "MoreScreen.kt").readText()
    for (label in listOf("Probe data", "Road-name test", "resetUnits", "startDisplayTest")) check(label in more) { label }
    // Copy: the words the screens showed before multi-brand; the screens now take them from the profile.
    check(hero.copy.pinHelp == "Your PIN is on the official Vida app's home screen (\"USE PIN\") while Bluetooth is disconnected.")
    check("copy.pinHelp" in File(root, "Onboarding.kt").readText())
    check(hero.copy.notAffiliated == "Not affiliated with Hero MotoCorp or Vida.")
    check("CapsUi.notAffiliated" in more)
    check(hero.copy.chip == "Vida" && hero.nameIsConclusive)
}

private fun iqube() {
    val iq = IqubeProfile
    val caps = iq.caps
    check(iq.experimental && iq.pairing == PairingMethod.Open && iq.copy.pinHelp == null && !iq.nameIsConclusive)
    check(caps.packCount == 1 && !caps.health && !caps.temperature && !caps.energy)
    check(caps.rangeSource == RangeSource.SCOOTER && caps.odometer && caps.ignition)
    check(!caps.handleLock && !caps.immobilised && !caps.speedLimit && !caps.rideMode)
    // P2: call, message card (sender only) and music on the display (spec W3-W5); B1-B5 buttons.
    check(caps.callerName && caps.message == MessageStyle.CARD && caps.music == MusicStyle.ONE_LINE && caps.clusterOutputs)
    check(caps.buttons == setOf(HandlebarAction.NEXT, HandlebarAction.PREVIOUS, HandlebarAction.VOLUME_UP, HandlebarAction.ASSISTANT))
    // Directions and the arrow sweep wait for W6/W7 to be verified (spec §0) and own-tested arrows (C13).
    check(caps.nav == null && caps.diagnostics.isEmpty())
    check(caps.displaySetupSteps.isEmpty() && !caps.handlebarAnswer && !caps.missedCounts)
}

private fun consistency() {
    for (profile in BrandRegistry.profiles(experimentalOn = true)) {
        val caps = profile.caps
        val name = profile.brand.name
        check(caps.packCount in 1..2) { name }
        check((profile.pairing is PairingMethod.Pin) == (profile.copy.pinHelp != null)) { "$name: PIN help iff PIN pairing" }
        caps.nav?.let { check(it.roadChars > 0 && it.maneuvers.isNotEmpty()) { name } }
        check(caps.displaySetupSteps.isEmpty() || caps.nav != null) { "$name: display setup without turn-by-turn" }
        check(caps.handlebarAnswer == (HandlebarAction.ANSWER in caps.buttons)) { name }
        check(profile.defaultKmPerPercent in profile.kmPerPercentRange) { name }
        check(caps.maxKmh in 40..150) { name }
        check(profile.copy.officialAppName.isNotBlank() && profile.copy.notAffiliated.startsWith("Not affiliated")) { name }
        // Every brand reports pack 0 (the total), so the snapshot always has at least one pack.
        check(BatterySnapshot().total == PackSnapshot())
    }
}
