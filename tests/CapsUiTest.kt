package dev.codesurgen.ruta

import java.io.File

/*
 * The screens' capability decisions (CapsUi.kt, MULTIBRAND-PLAN P0c): Hero Vida's profile gives
 * exactly the screens Ruta showed before multi-brand; a one-pack brand without directions (iQube)
 * loses what it can't do; Experimental off keeps a saved iQube listed but unusable (critic 13).
 */

private const val SEED = 1_763_370_000_000L // A fixed seed time (mid-November 2025), as in DemoDataTest.

fun main() {
    val root = repoRoot()
    vidaUnchanged()
    vidaScreensReadCaps(root)
    onePackBrand()
    experimentalOff()
    demoFollowsBrand()
    println("CapsUiTest: all checks passed")
}

private fun repoRoot(): File {
    var dir: File? = File(System.getProperty("user.dir")).absoluteFile
    while (dir != null) {
        if (File(dir, "test.sh").isFile && File(dir, "CapsUi.kt").isFile) return dir
        dir = dir.parentFile
    }
    error("CapsUiTest: run it from the repository (bash test.sh)")
}

/** Before multi-brand, what the Navigate preview did with the frame's road. */
private fun oldPreviewRoad(road: String): String {
    val text = road.trim()
    return if (text.length > RoadNames.TFT_CHARS) text.take(RoadNames.TFT_CHARS).trimEnd() + "…" else text
}

private fun vidaUnchanged() {
    val hero = HeroVidaProfile
    val caps = hero.caps
    // Cluster: front/rear arcs from packs 1 and 2; Insights charts packs 0..2.
    check(CapsUi.packs(caps) == listOf(1, 2) && CapsUi.chartPacks(caps) == listOf(0, 1, 2))
    val battery = BatterySnapshot(total = PackSnapshot(soc = 60.0), pack1 = PackSnapshot(soc = 62.0), pack2 = PackSnapshot(soc = 58.0))
    check(CapsUi.clusterPacks(caps, battery, 60.0) == ClusterPacks(split = true, front = 62.0, rear = 58.0))
    check(CapsUi.clusterPacks(caps, BatterySnapshot(), null) == ClusterPacks(split = true, front = null, rear = null))
    // Every reading the BMS decoder produces is shown.
    for (pack in 0..2) for (metric in Metric.entries) check(CapsUi.reports(caps, pack, metric)) { "$pack $metric" }
    check(!CapsUi.reports(caps, 3, Metric.SOC))
    // More › Features: all five switches in today's order; Alerts › Show who messaged; Change PIN.
    check(CapsUi.features(caps) == Feature.entries)
    check(Feature.entries.map { it.label } == listOf("Directions", "Music", "Calls", "Handlebar buttons", "Auto-connect"))
    check(CapsUi.messageAlerts(caps) && CapsUi.changePin(hero))
    // Onboarding: the PIN step is skipped only when Android is already paired (as before).
    check(CapsUi.skipsPin(hero, bonded = true) && !CapsUi.skipsPin(hero, bonded = false))
    // Navigate: the road cut exactly as before, for short, exact, long and padded names.
    for (road in listOf("", "MG Rd", "Riverside", "Riverside Garden Rd", "  Outer Ring Rd  ", "123456789", "1234567890", "Abc def gh i"))
        check(CapsUi.previewRoad(caps, road) == oldPreviewRoad(road)) { road }
    // Saved rows, scan rows, Welcome and About: the same words.
    check(CapsUi.usable(Brand.HERO_VIDA, experimentalOn = false) && CapsUi.usable(Brand.HERO_VIDA, experimentalOn = true))
    check(CapsUi.unnamed(Brand.HERO_VIDA) == "Hero scooter")
    check(CapsUi.welcomeLine(experimentalOn = false) == "Range, rides and directions for your Hero Vida.")
    val vidaOnly = listOf("Not affiliated with Hero MotoCorp or Vida.")
    check(CapsUi.notAffiliated(experimentalOn = false, saved = emptyList()) == vidaOnly)
    check(CapsUi.notAffiliated(experimentalOn = false, saved = listOf(Brand.HERO_VIDA, Brand.HERO_VIDA)) == vidaOnly)
    // About's app row keeps Vida's words with Experimental off and names the iQube once it is on.
    check(CapsUi.aboutBrands(experimentalOn = false) == "For Hero Vida scooters")
    check(CapsUi.aboutBrands(experimentalOn = true) == "For Hero Vida and TVS iQube (preview) scooters")
    check(CapsUi.welcomeLine(experimentalOn = true) == "Range, rides and directions for your electric scooter.\nWorks with Hero Vida, TVS iQube (preview).")
    // Find step: with Experimental off a Vida scan row has no brand chip (trailing bars and spoken
    // text as before); the chip's words, for when it is shown, stay "Vida".
    check(!CapsUi.showsBrandChip(Brand.HERO_VIDA, experimentalOn = false))
    check(CapsUi.showsBrandChip(Brand.HERO_VIDA, experimentalOn = true))
    check(ScanCandidate("AA:BB:CC:DD:EE:FF", "HMC_TEST00", -60, bonded = false).chip == "Vida")
}

/** The screens take these decisions from caps (not from Hero constants) and keep Vida's defaults. */
private fun vidaScreensReadCaps(root: File) {
    fun source(name: String) = File(root, name).readText()
    check(Regex("""var packCount = 2\b""") in source("InstrumentCluster.kt"))
    val home = source("HomeScreen.kt")
    for (needle in listOf("CapsUi.clusterPacks", "cluster.packCount = caps.packCount", "caps.health", "caps.temperature",
            "caps.ignition", "caps.handleLock", "caps.immobilised", "caps.speedLimit", "!caps.temperature && caps.odometer", "host.odometerKm")) check(needle in home) { "HomeScreen: $needle" }
    val insights = source("InsightsScreen.kt")
    for (needle in listOf("CapsUi.chartPacks", "caps.temperature", "caps.health", "caps.packCount > 1")) check(needle in insights) { "InsightsScreen: $needle" }
    check("(0..2)" !in insights.substringAfter("private fun packSeries").substringBefore("\n\n")) { "InsightsScreen: packSeries still loops packs 0..2" }
    val navigate = source("NavigateScreen.kt")
    for (needle in listOf("CapsUi.previewRoad", "displaySetupSteps", "sendsNextTurn")) check(needle in navigate) { "NavigateScreen: $needle" }
    check("RoadNames.TFT_CHARS) + " !in navigate)
    val more = source("MoreScreen.kt")
    for (needle in listOf("CapsUi.supports", "CapsUi.messageAlerts", "CapsUi.changePin", "CapsUi.usable", "caps.diagnostics")) check(needle in more) { "MoreScreen: $needle" }
    val onboarding = source("Onboarding.kt")
    for (needle in listOf("CapsUi.skipsPin", "CapsUi.welcomeLine", "statusChip(candidate.chip)", "displaySetupSteps")) check(needle in onboarding) { "Onboarding: $needle" }
    // The scan row builds its chip only behind showsBrandChip, keeps the old trailing view (the bars), and puts
    // the chip under the name so a long name keeps one line (setFooter(null) adds nothing).
    val row = onboarding.substringAfter("inner class CandidateRow").substringBefore("inner class PinPage")
    for (needle in listOf("CapsUi.showsBrandChip(candidate.brand, host.experimentalOn)", "setTrailing(bars)", "setFooter(brandChip)", "brandChip?.let { next.chip }"))
        check(needle in row) { "Onboarding CandidateRow: $needle" }
}

private fun onePackBrand() {
    val iq = IqubeProfile
    val caps = iq.caps
    check(CapsUi.packs(caps).isEmpty() && CapsUi.chartPacks(caps) == listOf(0))
    // One arc for the total on both halves, whatever stale pack values the snapshot holds.
    val battery = BatterySnapshot(total = PackSnapshot(soc = 64.0), pack1 = PackSnapshot(soc = 10.0))
    check(CapsUi.clusterPacks(caps, battery, 64.0) == ClusterPacks(split = false, front = 64.0, rear = 64.0))
    check(CapsUi.reports(caps, 0, Metric.SOC) && CapsUi.reports(caps, 0, Metric.STATUS))
    for (metric in listOf(Metric.HEALTH, Metric.ENERGY, Metric.TEMPERATURE)) check(!CapsUi.reports(caps, 0, metric)) { "$metric" }
    for (pack in 1..2) for (metric in Metric.entries) check(!CapsUi.reports(caps, pack, metric)) { "$pack $metric" }
    // P2: music, calls, buttons and sender cards, but no directions yet (spec §0, C13); no PIN anywhere.
    check(CapsUi.features(caps) == listOf(Feature.MUSIC, Feature.CALLS, Feature.HANDLEBAR, Feature.AUTO_CONNECT))
    check(CapsUi.messageAlerts(caps) && !CapsUi.changePin(iq))
    check(CapsUi.skipsPin(iq, bonded = false))
    check(CapsUi.previewRoad(caps, "  Riverside Garden Rd ") == "Riverside Garden Rd")
    check(CapsUi.unnamed(Brand.TVS_IQUBE) == "iQube scooter")
}

private fun experimentalOff() {
    // Critic 13: a saved iQube stays (its row and About line) but can't be used while the switch is off.
    check(!CapsUi.usable(Brand.TVS_IQUBE, experimentalOn = false) && CapsUi.usable(Brand.TVS_IQUBE, experimentalOn = true))
    check(CapsUi.showsBrandChip(Brand.TVS_IQUBE, experimentalOn = false) && CapsUi.showsBrandChip(Brand.TVS_IQUBE, experimentalOn = true))
    check(CapsUi.DISABLED_NOTE.isNotBlank())
    val both = listOf(HeroVidaProfile.copy.notAffiliated, IqubeProfile.copy.notAffiliated)
    check(CapsUi.notAffiliated(experimentalOn = false, saved = listOf(Brand.TVS_IQUBE)) == both)
    check(CapsUi.notAffiliated(experimentalOn = true, saved = emptyList()) == both)
    // Welcome names the brands only once there is more than one to name; never "official".
    val on = CapsUi.welcomeLine(experimentalOn = true)
    check("Hero Vida" in on && "TVS iQube (preview)" in on && "electric scooter" in on && "official" !in on.lowercase())
}

private fun demoFollowsBrand() {
    // Every existing scenario simulates a Hero Vida (DemoDataTest pins their values).
    check(DemoScenario.entries.all { it.profile === HeroVidaProfile })
    val vida = DemoData.history(SEED)
    check(vida.profile === HeroVidaProfile)
    val again = DemoData.history(SEED, HeroVidaProfile)
    val a = ArrayList<Reading>(); vida.forEachReading { a += it }
    val b = ArrayList<Reading>(); again.forEachReading { b += it }
    check(a == b && a.map { it.pack }.toSet() == setOf(0, 1, 2) && a.map { it.metric }.toSet() == Metric.entries.toSet())
    // Another brand's month: the same rides and charge curve, only the readings that brand reports.
    val iq = DemoData.history(SEED, IqubeProfile)
    check(iq.rides.map { it.ride } == vida.rides.map { it.ride } && iq.socNow == vida.socNow)
    val readings = ArrayList<Reading>(); iq.forEachReading { readings += it }
    check(readings.isNotEmpty() && readings.all { it.pack == 0 && (it.metric == Metric.SOC || it.metric == Metric.STATUS) })
    check(readings == a.filter { it.pack == 0 && (it.metric == Metric.SOC || it.metric == Metric.STATUS) })
}
