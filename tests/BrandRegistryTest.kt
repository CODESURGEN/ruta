package dev.codesurgen.ruta

import java.util.UUID

// Synthetic identifiers only (open-source rule): HMC_000000, TVSiQUBETEST00, 00:11:22:33:44:55.

private val INFO = UUID.fromString(PairingRules.INFO_SERVICE_UUID)
private val BATTERY = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
private const val MAC = "00:11:22:33:44:55"

fun main() {
    brandIds()
    heroMatchesOldFilter()
    heroBondedMatchesOldFilter()
    strengths()
    experimentalGate()
    nameOnlyTvsIsNotIqube()
    aggregatorKeepsProof()
    pinGuard()
    autoConnect()
    println("BrandRegistryTest: all checks passed")
}

private fun brandIds() {
    // Stored in prefs: never renamed.
    check(Brand.HERO_VIDA.id == "hero_vida" && Brand.TVS_IQUBE.id == "tvs_iqube")
    check(Brand.of(null) == Brand.HERO_VIDA && Brand.of("") == Brand.HERO_VIDA && Brand.of("other") == Brand.HERO_VIDA)
    check(Brand.of("tvs_iqube") == Brand.TVS_IQUBE && Brand.of("hero_vida") == Brand.HERO_VIDA)
    for (brand in Brand.entries) check(BrandRegistry.of(brand).brand == brand)
    check(BrandRegistry.profiles(experimentalOn = false) == listOf(HeroVidaProfile))
    check(BrandRegistry.profiles(experimentalOn = true) == listOf(HeroVidaProfile, IqubeProfile))
}

private val NAMES = listOf(
    null, "", "HMC_000000", " hmc_000000", "HMC_", "hmc_x", "HMC", "hmc", "HMC000000", "xHMC_000000",
    "Galaxy Buds", "Mi Band", "\tHMC_000000 "
)
private val UUID_SETS = listOf(emptyList(), listOf(INFO), listOf(BATTERY), listOf(BATTERY, INFO))

/** Experimental off, the registry lists exactly what PairingRules.isScooter accepted before. */
private fun heroMatchesOldFilter() {
    for (name in NAMES) for (uuids in UUID_SETS) {
        val old = PairingRules.isScooter(name, uuids.map { it.toString() })
        val match = BrandRegistry.identify(Advert(MAC, name, -60, uuids), experimentalOn = false)
        check((match != null) == old) { "'$name' $uuids: registry ${match != null}, old $old" }
        if (match != null) check(match.profile === HeroVidaProfile && match.claimed && match.chip == "Vida")
        // Turning Experimental on never changes a Hero-only result.
        val on = BrandRegistry.identify(Advert(MAC, name, -60, uuids), experimentalOn = true)
        check(on == match) { "'$name' $uuids: experimental changed the match" }
    }
}

/** The paired-device picker keeps ScooterConnection's old "HMC" prefix rule. */
private fun heroBondedMatchesOldFilter() {
    for (name in NAMES + listOf("TVSiQUBETEST00", "HMCX")) {
        val old = name.orEmpty().startsWith("HMC", ignoreCase = true)
        check((BrandRegistry.bondedBrand(name, experimentalOn = false) === HeroVidaProfile) == old) { "bonded '$name'" }
        check((BrandRegistry.bondedBrand(name, experimentalOn = true) != null) == old) { "bonded '$name', experimental" }
    }
}

private fun strengths() {
    check(HeroVidaProfile.match(Advert(MAC, "HMC_000000", -50)) == MatchStrength.NAME)
    check(HeroVidaProfile.match(Advert(MAC, null, -50, listOf(INFO))) == MatchStrength.SERVICE)
    check(HeroVidaProfile.match(Advert(MAC, "HMC_000000", -50, listOf(INFO))) == MatchStrength.SERVICE)
    check(HeroVidaProfile.match(Advert(MAC, "TVSiQUBETEST00", -50)) == MatchStrength.NONE)
    check(IqubeProfile.match(Advert(MAC, "TVSiQUBETEST00", -50)) == MatchStrength.NAME)
    check(IqubeProfile.match(Advert(MAC, "my iqube", -50)) == MatchStrength.NAME)
    check(IqubeProfile.match(Advert(MAC, null, -50, listOf(IqubeProfile.SERVICE))) == MatchStrength.SERVICE)
    check(IqubeProfile.match(Advert(MAC, "HMC_000000", -50)) == MatchStrength.NONE)
    check(IqubeProfile.match(Advert(MAC, null, -50)) == MatchStrength.NONE)
    // SERVICE beats NAME across brands.
    val mixed = BrandRegistry.identify(Advert(MAC, "HMC_000000", -50, listOf(IqubeProfile.SERVICE)), experimentalOn = true)
    check(mixed?.profile === IqubeProfile && mixed.strength == MatchStrength.SERVICE)
    // Unknown devices match nothing.
    check(BrandRegistry.identify(Advert(MAC, "Galaxy Buds", -50, listOf(BATTERY)), experimentalOn = true) == null)
}

private fun experimentalGate() {
    for (ad in listOf(Advert(MAC, "TVSiQUBETEST00", -50), Advert(MAC, null, -50, listOf(IqubeProfile.SERVICE)))) {
        check(BrandRegistry.identify(ad, experimentalOn = false) == null) { "iQube matched with Experimental off: $ad" }
        check(BrandRegistry.identify(ad, experimentalOn = true)?.profile === IqubeProfile)
    }
}

/** Critic 11 / spec D2: "TVS" alone names other TVS models too; only the service proves an iQube. */
private fun nameOnlyTvsIsNotIqube() {
    for (name in listOf("TVSiQUBETEST00", "TVS NTORQ TEST", "tvs test")) {
        val match = BrandRegistry.identify(Advert(MAC, name, -50), experimentalOn = true)!!
        check(match.profile === IqubeProfile && match.strength == MatchStrength.NAME)
        check(!match.claimed && match.chip == "TVS (unverified)") { name }
        val row = ScanCandidate(MAC, name, -50, false, match.profile.brand, match.claimed)
        check(row.claimedBrand == null && row.chip == "TVS (unverified)")
    }
    val proven = BrandRegistry.identify(Advert(MAC, "TVSiQUBETEST00", -50, listOf(IqubeProfile.SERVICE)), experimentalOn = true)!!
    check(proven.claimed && proven.chip == "iQube · Preview")
    check(ScanCandidate(MAC, "TVSiQUBETEST00", -50, false, Brand.TVS_IQUBE, true).claimedBrand == Brand.TVS_IQUBE)
    // Defaults keep every existing Hero row as it was.
    val hero = ScanCandidate(MAC, "HMC_000000", -50, true)
    check(hero.brand == Brand.HERO_VIDA && hero.claimed && hero.claimedBrand == Brand.HERO_VIDA && hero.chip == "Vida")
}

private fun aggregatorKeepsProof() {
    val agg = ScanAggregator(throttleMs = 1_000)
    check(agg.offer(ScanCandidate(MAC, "TVSiQUBETEST00", -50, false, Brand.TVS_IQUBE, claimed = false), 0))
    // The service is heard: a structural change, published at once.
    check(agg.offer(ScanCandidate(MAC, "TVSiQUBETEST00", -50, false, Brand.TVS_IQUBE, claimed = true), 10))
    // A later name-only advert does not take the proof away (and is not a change).
    check(!agg.offer(ScanCandidate(MAC, "TVSiQUBETEST00", -50, false, Brand.TVS_IQUBE, claimed = false), 20))
    check(agg.snapshot().single().claimed)
    // Hero rows behave as before: same row, no republish for an identical advert.
    val hero = ScanAggregator(throttleMs = 1_000)
    check(hero.offer(ScanCandidate("00:11:22:33:44:66", "HMC_000000", -50, false), 0))
    check(!hero.offer(ScanCandidate("00:11:22:33:44:66", "HMC_000000", -51, false), 10))
}

/** Critic 5 / spec S1: never answer a pairing request for an Open-pairing brand's scooter. */
private fun pinGuard() {
    val guard = PinGuard()
    check(guard.mayAnswer(MAC, null)) // Saved before multi-brand: Hero, as today.
    check(guard.mayAnswer(MAC, Brand.HERO_VIDA))
    check(!guard.mayAnswer(MAC, Brand.TVS_IQUBE))
    check(!guard.mayAnswer("not a mac", Brand.HERO_VIDA))
    // Heard advertising as an Open brand: refused whatever was saved, in any MAC spelling.
    guard.noteOpen("00-11-22-33-44-55")
    check(!guard.mayAnswer(MAC, Brand.HERO_VIDA) && !guard.mayAnswer("001122334455", null))
    check(guard.mayAnswer("00:11:22:33:44:66", Brand.HERO_VIDA)) // Other scooters are unaffected.
    for (profile in BrandRegistry.profiles(experimentalOn = true)) {
        check(PinGuard().mayAnswer(MAC, profile.brand) == (profile.pairing is PairingMethod.Pin)) { profile.brand }
    }
}

/** Critic 1: auto-connect gating comes from the brand's pairing method. */
private fun autoConnect() {
    var asked = 0
    val bonded = { asked++; true }
    val notBonded = { asked++; false }
    // Hero: exactly the old `isBonded(mac) || hasPin`, with the bond asked first as before.
    check(!HeroVidaProfile.mayAutoConnect(notBonded, hasPin = false) && asked == 1)
    check(HeroVidaProfile.mayAutoConnect(notBonded, hasPin = true) && asked == 2)
    check(HeroVidaProfile.mayAutoConnect(bonded, hasPin = false) && asked == 3)
    // Open brands are never bonded and have no PIN; they connect without asking.
    asked = 0
    check(IqubeProfile.mayAutoConnect(notBonded, hasPin = false) && asked == 0)
}
