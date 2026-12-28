import dev.codesurgen.ruta.ChargerFilter
import dev.codesurgen.ruta.ChargerNetwork
import dev.codesurgen.ruta.ChargerPlanner
import dev.codesurgen.ruta.ChargerStation
import dev.codesurgen.ruta.DemoChargers

object ChargerFinderTest {
    @JvmStatic
    fun main(args: Array<String>) {
        // 1. Network classification
        check(
            ChargerPlanner.classifyNetwork("Vida Fast Hub", null, null, null) == ChargerNetwork.VIDA
        ) { "Vida name must classify as VIDA" }
        check(
            ChargerPlanner.classifyNetwork("Charging Point", "Hero MotoCorp", null, null) == ChargerNetwork.VIDA
        ) { "Hero operator must classify as VIDA" }
        check(
            ChargerPlanner.classifyNetwork("Ather Grid - Mall", "Ather Energy", null, null) == ChargerNetwork.ATHER
        ) { "Ather must classify as ATHER" }
        check(
            ChargerPlanner.classifyNetwork("Kazam Point", "Statiq", null, null) == ChargerNetwork.COMMUNITY
        ) { "Other operators must classify as COMMUNITY" }

        // 2. Fast charger detection and power parsing
        check(ChargerPlanner.parsePowerKw("7.4 kW") == 7.4) { "7.4 kW parse failed" }
        check(ChargerPlanner.parsePowerKw("3300 W") == 3.3) { "3300 W parse failed" }
        check(ChargerPlanner.isFastCharger("Ather Grid", null, null)) { "Ather Grid should be fast" }
        check(ChargerPlanner.isFastCharger("Street Point", null, 3.3)) { "3.3 kW should be fast" }
        check(!ChargerPlanner.isFastCharger("Slow 15A Socket", "socket:schuko=1", 1.5)) { "1.5 kW slow should not be fast" }

        // 3. Filtering & distance/ETA/battery estimation
        val lat = DemoChargers.DEFAULT_LAT
        val lng = DemoChargers.DEFAULT_LNG
        val demo = DemoChargers.around(lat, lng)

        val vidaOnly = ChargerPlanner.rank(demo, ChargerFilter.VIDA, lat, lng, 60.0, 1.12)
        check(vidaOnly.size == 2 && vidaOnly.all { it.station.network == ChargerNetwork.VIDA }) {
            "VIDA filter returned wrong items"
        }
        check(vidaOnly[0].distanceKm <= vidaOnly[1].distanceKm) { "Should be sorted closest first" }

        val atherOnly = ChargerPlanner.rank(demo, ChargerFilter.ATHER, lat, lng, 60.0, 1.12)
        check(atherOnly.size == 2 && atherOnly.all { it.station.network == ChargerNetwork.ATHER }) {
            "ATHER filter returned wrong items"
        }

        val communityOnly = ChargerPlanner.rank(demo, ChargerFilter.COMMUNITY, lat, lng, 60.0, 1.12)
        check(communityOnly.size == 2 && communityOnly.all { it.station.network == ChargerNetwork.COMMUNITY }) {
            "COMMUNITY filter returned wrong items"
        }

        val all = ChargerPlanner.rank(demo, ChargerFilter.ALL, lat, lng, 50.0, 1.0)
        check(all.size == 6) { "ALL filter should return 6 demo stations" }
        val first = all.first()
        check(first.distanceKm > 0.0 && first.etaMinutes >= 1) { "Distance and ETA must be positive" }
        check(first.batteryUsedPercent > 0.0 && first.arrivalSocPercent != null && first.arrivalSocPercent!! < 50.0) {
            "Battery usage and arrival SOC must be computed"
        }
        check(first.reachable) { "Nearest demo charger should be reachable at 50% SOC" }

        val lowSoc = ChargerPlanner.rank(
            listOf(
                ChargerStation("far", "Far Charger", ChargerNetwork.VIDA, lat + 0.5, lng + 0.5, isFast = true)
            ),
            ChargerFilter.ALL,
            lat,
            lng,
            5.0,
            1.0
        ).first()
        check(!lowSoc.reachable && lowSoc.arrivalSocPercent!! < 0.0) {
            "Unreachable charger must mark reachable = false"
        }

        val nearestFast = ChargerPlanner.nearestFast(all)
        check(nearestFast != null && nearestFast.station.isFast) { "nearestFast must pick a fast charger" }

        println("ChargerFinderTest: all checks passed")
    }
}
