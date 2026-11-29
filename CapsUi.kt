package dev.codesurgen.ruta

/*
 * What the screens show for a brand, decided from its [Capabilities] and [BrandProfile] alone
 * (MULTIBRAND-PLAN §4, P0c). Pure Kotlin (no android.*), host-tested by tests/CapsUiTest.kt:
 * Hero Vida's profile gives exactly the screens Ruta had before multi-brand.
 */

/** User toggles (More › Features, Navigate). Moved unchanged from Host.kt so pure code can filter them. */
enum class Feature(val label: String, val icon: String) {
    DIRECTIONS("Directions", "navigation"),
    MUSIC("Music", "music_note"),
    CALLS("Calls", "call"),
    HANDLEBAR("Handlebar buttons", "sports_motorsports"),
    AUTO_CONNECT("Auto-connect", "bluetooth_searching")
}

/**
 * The cluster's inner arcs. [split]: two packs, the left arc front ("F") and the right arc rear
 * ("R"), each tappable. Otherwise one arc across both halves showing the total, with no labels.
 */
data class ClusterPacks(val split: Boolean, val front: Double?, val rear: Double?)

object CapsUi {
    /** Battery packs a brand reports beyond the total (pack 0): 1..n when split, else none. */
    fun packs(caps: Capabilities): List<Int> = if (caps.packCount > 1) (1..caps.packCount).toList() else emptyList()

    /** Pack numbers charts and history read: the total (0), then each pack. */
    fun chartPacks(caps: Capabilities): List<Int> = listOf(0) + packs(caps)

    /** Whether a scooter with [caps] reports [metric] for [pack] (0 = total). Demo data follows this. */
    fun reports(caps: Capabilities, pack: Int, metric: Metric): Boolean {
        if (pack != 0 && pack !in packs(caps)) return false
        return when (metric) {
            Metric.HEALTH -> caps.health
            Metric.ENERGY -> caps.energy
            Metric.TEMPERATURE -> caps.temperature
            Metric.SOC, Metric.STATUS -> true
        }
    }

    /** Values for [InstrumentCluster]'s inner arcs. One pack: both halves show [total]. */
    fun clusterPacks(caps: Capabilities, battery: BatterySnapshot, total: Double?): ClusterPacks =
        if (caps.packCount > 1) ClusterPacks(true, battery.pack1.soc, battery.pack2.soc)
        else ClusterPacks(false, total, total)

    /** A More › Features switch is shown only when the scooter can do what it turns on. */
    fun supports(caps: Capabilities, feature: Feature): Boolean = when (feature) {
        Feature.DIRECTIONS -> caps.nav != null
        Feature.MUSIC -> caps.music != MusicStyle.NONE
        Feature.CALLS -> caps.callerName
        Feature.HANDLEBAR -> caps.buttons.isNotEmpty()
        Feature.AUTO_CONNECT -> true
    }

    fun features(caps: Capabilities): List<Feature> = Feature.entries.filter { supports(caps, it) }

    /** More › Alerts › "Show who messaged": only when the display can show a sender. */
    fun messageAlerts(caps: Capabilities): Boolean = caps.message != MessageStyle.NONE

    /** The Navigate preview's road, cut where the scooter display cuts it (Vida: RoadNames.TFT_CHARS, then "…"). */
    fun previewRoad(caps: Capabilities, roadText: String): String {
        val text = roadText.trim()
        val chars = caps.nav?.roadChars ?: return text
        return if (text.length > chars) text.take(chars).trimEnd() + "…" else text
    }

    /** "Change PIN" in a saved scooter's options: only for brands that pair with a PIN. */
    fun changePin(profile: BrandProfile): Boolean = profile.pairing is PairingMethod.Pin

    /**
     * Onboarding skips the PIN step for a scooter Android is already paired with ([bonded], as
     * before) and for every scooter of a brand that pairs without a PIN (critic 1).
     */
    fun skipsPin(profile: BrandProfile, bonded: Boolean): Boolean = bonded || profile.pairing !is PairingMethod.Pin

    /**
     * Critic 13: may Ruta use a saved scooter of [brand]? An experimental brand's scooters stay
     * saved (nickname, history) while Experimental is off, shown as disabled rows that never connect.
     */
    fun usable(brand: Brand, experimentalOn: Boolean): Boolean = experimentalOn || !BrandRegistry.of(brand).experimental

    /** Supporting text of a disabled saved scooter (More › Scooters). */
    const val DISABLED_NOTE = "Turn on the TVS iQube preview in More to use it"

    /**
     * Whether a Find-step scan row shows the brand chip (and speaks it). Only when it tells the rider
     * something: another brand, or Experimental on. A Vida row with Experimental off keeps today's
     * trailing signal bars and spoken text exactly.
     */
    fun showsBrandChip(brand: Brand, experimentalOn: Boolean): Boolean = experimentalOn || brand != Brand.HERO_VIDA

    /** What a scan or saved row calls a scooter whose Bluetooth name is unknown ("Hero scooter" for Vida, as before). */
    fun unnamed(brand: Brand): String = if (brand == Brand.HERO_VIDA) "Hero scooter" else "${brand.displayName} scooter"

    /**
     * Onboarding Welcome line. Experimental off: today's Vida line, unchanged. On: neutral, plus the
     * plain-text list of the brands Ruta works with (no logos).
     */
    fun welcomeLine(experimentalOn: Boolean): String {
        if (!experimentalOn) return "Range, rides and directions for your Hero Vida."
        return "Range, rides and directions for your electric scooter.\nWorks with ${brandList().joinToString(", ")}."
    }

    /** About's app row, spoken: "For Hero Vida scooters", naming the experimental brands once they are on. */
    fun aboutBrands(experimentalOn: Boolean): String =
        if (!experimentalOn) "For Hero Vida scooters" else "For ${brandList().joinToString(" and ")} scooters"

    private fun brandList(): List<String> = BrandRegistry.profiles(experimentalOn = true).map {
        when (it.brand) {
            Brand.HERO_VIDA -> "Hero Vida"
            Brand.TVS_IQUBE -> "TVS iQube"
        } + if (it.experimental) " (preview)" else ""
    }

    /**
     * About's non-affiliation lines: one per brand Ruta shows ([experimentalOn]) or a saved scooter
     * uses ([saved]), in registry order. Hero Vida only today, so the line is unchanged.
     */
    fun notAffiliated(experimentalOn: Boolean, saved: Collection<Brand>): List<String> {
        val shown = BrandRegistry.profiles(experimentalOn).map { it.brand }.toSet() + saved
        return BrandRegistry.profiles(experimentalOn = true).filter { it.brand in shown }.map { it.copy.notAffiliated }
    }
}
