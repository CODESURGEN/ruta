package dev.codesurgen.ruta

/** Every Hero turn symbol, listed by hand so a new NavTurn constant must be added here too. */
private val NAV_TURNS = listOf(
    NavTurn.WRONG_WAY, NavTurn.SLIGHT_LEFT, NavTurn.SLIGHT_RIGHT, NavTurn.SHARP_LEFT, NavTurn.SHARP_RIGHT,
    NavTurn.STRAIGHT, NavTurn.DESTINATION, NavTurn.LEFT, NavTurn.RIGHT, NavTurn.RAMP_LEFT, NavTurn.RAMP_RIGHT,
    NavTurn.ROUNDABOUT_RIGHT, NavTurn.U_TURN_LEFT, NavTurn.U_TURN_RIGHT, NavTurn.FORK_LEFT, NavTurn.FORK_RIGHT,
    NavTurn.FERRY_TRAIN, NavTurn.ROUNDABOUT_LEFT, NavTurn.MERGE, NavTurn.KEEP_RIGHT, NavTurn.FERRY, NavTurn.KEEP_LEFT
)

fun main() {
    roundTrip()
    everyManeuverHasASymbol()
    fallbacks()
    mapsCues()
    println("ManeuverTest: all checks passed")
}

private fun roundTrip() {
    check(NAV_TURNS.size == 22 && NAV_TURNS.distinct().size == 22)
    check(HERO_TURN_CODES.sorted() == NAV_TURNS.sorted()) { "Hero maneuver table and NavTurn differ" }
    val seen = HashSet<Maneuver>()
    for (code in NAV_TURNS) {
        val maneuver = Maneuver.fromHero(code)
        check(maneuver != Maneuver.UNKNOWN) { "0x%02X has no maneuver".format(code) }
        check(seen.add(maneuver)) { "0x%02X shares $maneuver".format(code) }
        check(maneuver.toHero() == code) { "0x%02X → $maneuver → 0x%02X".format(code, maneuver.toHero()) }
    }
    check(Maneuver.heroSymbols() == seen)
    check(HeroVidaProfile.caps.nav?.maneuvers == seen)
}

private fun everyManeuverHasASymbol() {
    for (maneuver in Maneuver.entries) check(maneuver.toHero() in NAV_TURNS) { "$maneuver → 0x%02X".format(maneuver.toHero()) }
}

private fun fallbacks() {
    // Roundabout exits ride on the clockwise symbol (India); the rest fall back to straight.
    for (exit in listOf(Maneuver.ROUNDABOUT_1, Maneuver.ROUNDABOUT_2, Maneuver.ROUNDABOUT_3, Maneuver.ROUNDABOUT_4,
        Maneuver.ROUNDABOUT_5, Maneuver.ROUNDABOUT_6, Maneuver.ROUNDABOUT_7)) check(exit.toHero() == NavTurn.ROUNDABOUT_LEFT)
    check(Maneuver.ROUNDABOUT_OTHER.toHero() == NavTurn.ROUNDABOUT_LEFT)
    check(Maneuver.ROUNDABOUT_COUNTERCLOCKWISE.toHero() == NavTurn.ROUNDABOUT_RIGHT)
    check(Maneuver.DEPART.toHero() == NavTurn.STRAIGHT && Maneuver.UNKNOWN.toHero() == NavTurn.STRAIGHT)
    // Unknown codes, and the blinking variants Ruta never sends, are UNKNOWN.
    check(Maneuver.fromHero(0x00) == Maneuver.UNKNOWN && Maneuver.fromHero(0xFF) == Maneuver.UNKNOWN)
    check(Maneuver.fromHero(NavTurn.LEFT or 0x20) == Maneuver.UNKNOWN)
}

/** The parser's Hero code and the derived maneuver agree (MapsCue.turn stays the source of truth). */
private fun mapsCues() {
    val phrases = mapOf(
        "turn left onto mg road" to Maneuver.LEFT,
        "turn right" to Maneuver.RIGHT,
        "make a u-turn" to Maneuver.U_TURN_RIGHT,
        "at the roundabout, take the 2nd exit" to Maneuver.ROUNDABOUT_OTHER,
        "at the roundabout, go counterclockwise" to Maneuver.ROUNDABOUT_COUNTERCLOCKWISE,
        "keep left" to Maneuver.KEEP_LEFT,
        "slight right" to Maneuver.SLIGHT_RIGHT,
        "sharp left" to Maneuver.SHARP_LEFT
    )
    for ((phrase, expected) in phrases) {
        val turn = MapsNavigationParser.turnFor(phrase) ?: error("no turn for '$phrase'")
        val cue = MapsCue(turn, 200, phrase, "Test Road", null, null, null, rerouting = false)
        check(cue.maneuver == expected) { "'$phrase' → ${cue.maneuver}, expected $expected" }
        check(cue.maneuver.toHero() == cue.turn)
    }
}
