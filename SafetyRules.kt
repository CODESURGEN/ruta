package dev.codesurgen.ruta

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure-Kotlin domain models and math for SOS, Geo-fencing, Crash detection, Service reminders, Savings, and Ride tags. */

data class SosConfig(
    val contacts: List<String> = emptyList(),
    val message: String = "SOS: I need help with my scooter ride.",
    val crashDetectionEnabled: Boolean = false
)

object SosFormatter {
    fun buildMessage(
        baseMessage: String,
        scooterName: String?,
        lat: Double?,
        lng: Double?
    ): String = buildString {
        append(baseMessage.trim().ifEmpty { "SOS: I need help." })
        if (!scooterName.isNullOrBlank()) {
            append("\nScooter: ").append(scooterName.trim())
        }
        if (lat != null && lng != null && (lat != 0.0 || lng != 0.0)) {
            append("\nLocation: https://maps.google.com/?q=").append(lat).append(',').append(lng)
        }
    }
}

data class GeoZone(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Int = 500,
    val enabled: Boolean = true,
    val alertOnEnter: Boolean = true,
    val alertOnExit: Boolean = true
)

enum class GeoEventType { ENTERED, EXITED }

data class GeoTransition(
    val zone: GeoZone,
    val type: GeoEventType,
    val distanceM: Double
)

object GeoFenceMath {
    private const val EARTH_RADIUS_M = 6_371_000.0
    val RADIUS_OPTIONS_M = listOf(200, 500, 1000, 2000)

    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_M * c
    }

    fun evaluate(
        zones: List<GeoZone>,
        lat: Double,
        lng: Double,
        previouslyInside: MutableSet<String>
    ): List<GeoTransition> {
        if (lat == 0.0 && lng == 0.0) return emptyList()
        val transitions = ArrayList<GeoTransition>()
        for (z in zones) {
            if (!z.enabled) {
                previouslyInside.remove(z.id)
                continue
            }
            val dist = distanceMeters(lat, lng, z.lat, z.lng)
            val insideNow = dist <= z.radiusM
            val wasInside = z.id in previouslyInside
            if (insideNow && !wasInside) {
                previouslyInside.add(z.id)
                if (z.alertOnEnter) transitions += GeoTransition(z, GeoEventType.ENTERED, dist)
            } else if (!insideNow && wasInside) {
                previouslyInside.remove(z.id)
                if (z.alertOnExit) transitions += GeoTransition(z, GeoEventType.EXITED, dist)
            }
        }
        return transitions
    }
}

class CrashHeuristic(
    private val impactThresholdG: Double = 3.2,
    private val minPriorSpeedKmh: Double = 12.0,
    private val stopSpeedKmh: Double = 3.0,
    private val settleWindowMs: Long = 3_000L
) {
    private var impactAtMs: Long = 0L
    private var hadPriorSpeed = false

    fun reset() {
        impactAtMs = 0L
        hadPriorSpeed = false
    }

    fun onSample(gForce: Double, speedKmh: Double, nowMs: Long): Boolean {
        if (speedKmh >= minPriorSpeedKmh) {
            hadPriorSpeed = true
        }
        if (gForce >= impactThresholdG && hadPriorSpeed) {
            impactAtMs = nowMs
        }
        if (impactAtMs > 0L) {
            val elapsed = nowMs - impactAtMs
            if (elapsed in 800L..settleWindowMs && speedKmh <= stopSpeedKmh) {
                reset()
                return true
            }
            if (elapsed > settleWindowMs) {
                reset()
            }
        }
        return false
    }
}

data class ServiceReminder(
    val id: String,
    val title: String,
    val intervalKm: Int,
    val lastDoneOdoKm: Double
) {
    fun nextDueKm(): Double = lastDoneOdoKm + intervalKm
    fun remainingKm(currentOdoKm: Double): Double = nextDueKm() - currentOdoKm
    fun isDue(currentOdoKm: Double): Boolean = currentOdoKm > 0.0 && remainingKm(currentOdoKm) <= 0.0
    fun isSoon(currentOdoKm: Double, warnWindowKm: Double = 100.0): Boolean =
        currentOdoKm > 0.0 && remainingKm(currentOdoKm) in 0.0001..warnWindowKm
}

data class SavingsConfig(
    val electricityRatePerKwh: Double = 8.0,
    val batteryCapacityKwh: Double = 3.94,
    val petrolPricePerLitre: Double = 102.0,
    val petrolKmPerLitre: Double = 45.0
)

data class RideEconomics(
    val electricityCost: Double,
    val petrolCost: Double,
    val saved: Double
)

object SavingsMath {
    fun compute(distanceKm: Double, batteryUsedPct: Double?, config: SavingsConfig): RideEconomics {
        val d = distanceKm.coerceAtLeast(0.0)
        val kwh = if (batteryUsedPct != null && batteryUsedPct > 0.0) {
            (batteryUsedPct / 100.0) * config.batteryCapacityKwh
        } else {
            // Fallback estimate ~ 0.035 kWh/km when pack delta wasn't captured
            d * 0.035
        }
        val elecCost = (kwh * config.electricityRatePerKwh).coerceAtLeast(0.0)
        val petrolCost = if (config.petrolKmPerLitre > 0.0) {
            ((d / config.petrolKmPerLitre) * config.petrolPricePerLitre).coerceAtLeast(0.0)
        } else 0.0
        return RideEconomics(
            electricityCost = elecCost,
            petrolCost = petrolCost,
            saved = (petrolCost - elecCost).coerceAtLeast(0.0)
        )
    }

    fun formatInr(amount: Double): String = "₹${amount.roundToInt()}"
}

enum class RideTag(val id: String, val label: String) {
    NONE("", "Untagged"),
    COMMUTE("commute", "Commute"),
    ERRAND("errand", "Errand"),
    LEISURE("leisure", "Leisure"),
    TOURING("touring", "Touring"),
    SERVICE("service", "Service"),
    OTHER("other", "Other");

    companion object {
        fun of(id: String?): RideTag = entries.firstOrNull { it.id == id } ?: NONE
        val selectable: List<RideTag> get() = entries
    }
}

data class RideAnnotation(
    val tag: RideTag = RideTag.NONE,
    val note: String = ""
)
