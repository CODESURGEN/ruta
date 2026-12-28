package dev.codesurgen.ruta

import kotlin.math.roundToInt

enum class ChargerFilter(val label: String) {
    ALL("All chargers"),
    VIDA("Vida charger"),
    ATHER("Ather charger"),
    COMMUNITY("Community chargers")
}

enum class ChargerNetwork(val label: String) {
    VIDA("Vida"),
    ATHER("Ather"),
    COMMUNITY("Community")
}

data class ChargerStation(
    val id: String,
    val name: String,
    val network: ChargerNetwork,
    val lat: Double,
    val lng: Double,
    val address: String? = null,
    val isFast: Boolean = false,
    val powerKw: Double? = null,
    val availableSlots: Int? = null,
    val totalSlots: Int? = null,
    val connectorSummary: String? = null
)

data class ChargerEstimate(
    val station: ChargerStation,
    val distanceKm: Double,
    val etaMinutes: Int,
    val batteryUsedPercent: Double,
    val arrivalSocPercent: Double?,
    val reachable: Boolean
)

object ChargerPlanner {
    private const val ROAD_FACTOR = 1.25
    private const val DEFAULT_CITY_SPEED_KMH = 28.0
    private const val MIN_SPEED_KMH = 20.0
    private const val MAX_SPEED_KMH = 45.0

    fun classifyNetwork(
        name: String?,
        operator: String?,
        brand: String?,
        network: String?
    ): ChargerNetwork {
        val combined = listOfNotNull(name, operator, brand, network)
            .joinToString(" ")
            .lowercase()
        return when {
            "vida" in combined || "hero" in combined -> ChargerNetwork.VIDA
            "ather" in combined -> ChargerNetwork.ATHER
            else -> ChargerNetwork.COMMUNITY
        }
    }

    fun isFastCharger(
        name: String?,
        tagsText: String?,
        powerKw: Double?
    ): Boolean {
        if (powerKw != null && powerKw.isFinite() && powerKw >= 3.0) return true
        val combined = listOfNotNull(name, tagsText).joinToString(" ").lowercase()
        return "fast" in combined ||
            "rapid" in combined ||
            "dc" in combined ||
            "ccs" in combined ||
            "chademo" in combined ||
            "ather grid" in combined ||
            "supercharger" in combined
    }

    fun parsePowerKw(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val match = Regex("""(\d+(?:\.\d+)?)""").find(raw) ?: return null
        val num = match.groupValues[1].toDoubleOrNull() ?: return null
        if (!num.isFinite() || num <= 0.0) return null
        return if ("w" in raw.lowercase() && "kw" !in raw.lowercase() && num >= 500.0) {
            num / 1000.0
        } else {
            num
        }
    }

    fun estimate(
        station: ChargerStation,
        userLat: Double,
        userLng: Double,
        currentSoc: Double?,
        kmPerPercent: Double,
        movingSpeedKmh: Double = 0.0
    ): ChargerEstimate {
        val straightM = GeoFenceMath.distanceMeters(userLat, userLng, station.lat, station.lng)
        val distanceKm = ((straightM * ROAD_FACTOR) / 1000.0).coerceAtLeast(0.05)
        val speedKmh = if (movingSpeedKmh >= 15.0 && movingSpeedKmh.isFinite()) {
            movingSpeedKmh.coerceIn(MIN_SPEED_KMH, MAX_SPEED_KMH)
        } else {
            DEFAULT_CITY_SPEED_KMH
        }
        val etaMinutes = ((distanceKm / speedKmh) * 60.0).roundToInt().coerceAtLeast(1)
        val safeEfficiency = if (kmPerPercent.isFinite() && kmPerPercent > 0.1) {
            kmPerPercent
        } else {
            RangeModel.DEFAULT_KM_PER_PERCENT
        }
        val usedPercent = distanceKm / safeEfficiency
        val arrivalSoc = currentSoc?.takeIf { it.isFinite() }?.let { it - usedPercent }
        val reachable = arrivalSoc == null || arrivalSoc >= 0.0
        return ChargerEstimate(
            station = station,
            distanceKm = distanceKm,
            etaMinutes = etaMinutes,
            batteryUsedPercent = usedPercent,
            arrivalSocPercent = arrivalSoc,
            reachable = reachable
        )
    }

    fun rank(
        stations: List<ChargerStation>,
        filter: ChargerFilter,
        userLat: Double,
        userLng: Double,
        currentSoc: Double?,
        kmPerPercent: Double,
        movingSpeedKmh: Double = 0.0
    ): List<ChargerEstimate> {
        val filtered = when (filter) {
            ChargerFilter.ALL -> stations
            ChargerFilter.VIDA -> stations.filter { it.network == ChargerNetwork.VIDA }
            ChargerFilter.ATHER -> stations.filter { it.network == ChargerNetwork.ATHER }
            ChargerFilter.COMMUNITY -> stations.filter { it.network == ChargerNetwork.COMMUNITY }
        }
        return filtered
            .map { estimate(it, userLat, userLng, currentSoc, kmPerPercent, movingSpeedKmh) }
            .sortedBy { it.distanceKm }
    }

    fun nearestFast(estimates: List<ChargerEstimate>): ChargerEstimate? =
        estimates.firstOrNull { it.station.isFast } ?: estimates.firstOrNull()
}

object DemoChargers {
    const val DEFAULT_LAT = 12.9716
    const val DEFAULT_LNG = 77.5946

    fun around(lat: Double, lng: Double): List<ChargerStation> = listOf(
        ChargerStation(
            id = "demo-vida-1",
            name = "Vida Fast Charger · Indiranagar",
            network = ChargerNetwork.VIDA,
            lat = lat + 0.011,
            lng = lng + 0.015,
            address = "100 Feet Rd, Indiranagar",
            isFast = true,
            powerKw = 3.3,
            availableSlots = 2,
            totalSlots = 4,
            connectorSummary = "Vida Fast DC"
        ),
        ChargerStation(
            id = "demo-ather-1",
            name = "Ather Grid · MG Road",
            network = ChargerNetwork.ATHER,
            lat = lat + 0.006,
            lng = lng - 0.008,
            address = "Church St, MG Road",
            isFast = true,
            powerKw = 3.0,
            availableSlots = 3,
            totalSlots = 4,
            connectorSummary = "Ather Grid Fast"
        ),
        ChargerStation(
            id = "demo-comm-1",
            name = "Community EV Point · Ulsoor",
            network = ChargerNetwork.COMMUNITY,
            lat = lat + 0.014,
            lng = lng + 0.005,
            address = "Cambridge Rd, Ulsoor",
            isFast = false,
            powerKw = 1.5,
            availableSlots = 1,
            totalSlots = 2,
            connectorSummary = "Type-2 / 16A"
        ),
        ChargerStation(
            id = "demo-ather-2",
            name = "Ather Grid · Koramangala",
            network = ChargerNetwork.ATHER,
            lat = lat - 0.022,
            lng = lng + 0.019,
            address = "80 Feet Rd, Koramangala",
            isFast = true,
            powerKw = 3.0,
            availableSlots = 2,
            totalSlots = 2,
            connectorSummary = "Ather Grid Fast"
        ),
        ChargerStation(
            id = "demo-vida-2",
            name = "Vida Hub · Whitefield",
            network = ChargerNetwork.VIDA,
            lat = lat + 0.028,
            lng = lng + 0.036,
            address = "ITPL Main Rd",
            isFast = false,
            powerKw = 1.8,
            availableSlots = 3,
            totalSlots = 6,
            connectorSummary = "Standard AC"
        ),
        ChargerStation(
            id = "demo-comm-2",
            name = "Statiq Fast Hub · Domlur",
            network = ChargerNetwork.COMMUNITY,
            lat = lat - 0.009,
            lng = lng + 0.024,
            address = "Inner Ring Rd, Domlur",
            isFast = true,
            powerKw = 7.4,
            availableSlots = 4,
            totalSlots = 6,
            connectorSummary = "Type-2 Fast"
        )
    )
}
