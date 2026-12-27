package dev.codesurgen.ruta

import kotlin.system.exitProcess

object SafetyRulesTest {
    private fun check(ok: Boolean, msg: String) {
        if (!ok) {
            System.err.println("FAIL SafetyRulesTest: $msg")
            exitProcess(1)
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        // 1. SOS formatting
        val msg = SosFormatter.buildMessage("Need help", "Vida V1", 12.9716, 77.5946)
        check("Need help" in msg && "Vida V1" in msg && "maps.google.com/?q=12.9716,77.5946" in msg, "SOS message format")
        val noCoords = SosFormatter.buildMessage("", null, 0.0, 0.0)
        check("maps.google.com" !in noCoords && "SOS:" in noCoords, "SOS without coordinates")

        // 2. Geo-fence evaluation
        val home = GeoZone("home", "Home", 12.9716, 77.5946, radiusM = 500)
        val inside = mutableSetOf<String>()
        val enter = GeoFenceMath.evaluate(listOf(home), 12.9717, 77.5947, inside)
        check(enter.size == 1 && enter[0].type == GeoEventType.ENTERED, "Expected ENTERED transition")
        val stay = GeoFenceMath.evaluate(listOf(home), 12.9718, 77.5948, inside)
        check(stay.isEmpty(), "Staying inside should not re-trigger")
        val exit = GeoFenceMath.evaluate(listOf(home), 13.0100, 77.5946, inside)
        check(exit.size == 1 && exit[0].type == GeoEventType.EXITED, "Expected EXITED transition")

        // 3. Crash heuristic
        val crash = CrashHeuristic()
        check(!crash.onSample(1.0, 30.0, 1000L), "Normal riding should not trigger")
        check(!crash.onSample(4.1, 25.0, 2000L), "Impact alone waits for settle")
        check(crash.onSample(1.0, 0.0, 3200L), "Impact followed by stop within window must trigger")

        // 4. Service reminder
        val rem = ServiceReminder("srv1", "Periodic service", intervalKm = 3000, lastDoneOdoKm = 1000.0)
        check(rem.remainingKm(3500.0) == 500.0 && !rem.isDue(3500.0), "Not due yet at 3500 km")
        check(rem.isDue(4000.0), "Due at 4000 km")

        // 5. Savings math
        val econ = SavingsMath.compute(distanceKm = 45.0, batteryUsedPct = 50.0, config = SavingsConfig())
        check(econ.petrolCost > econ.electricityCost && econ.saved > 50.0, "EV savings must be positive")

        // 6. Ride tags
        check(RideTag.of("commute") == RideTag.COMMUTE, "RideTag lookup")
        check(RideTag.of("invalid") == RideTag.NONE, "Invalid RideTag fallback")

        println("SafetyRulesTest: all checks passed")
    }
}
