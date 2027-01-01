package dev.codesurgen.ruta

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

object ChargerFetcher {
    private const val OVERPASS_PRIMARY = "https://overpass-api.de/api/interpreter"
    private const val OVERPASS_MIRROR = "https://overpass.kumi.systems/api/interpreter"
    private const val SEARCH_RADIUS_M = 12_000
    private const val CACHE_TTL_MS = 5 * 60_000L
    private const val CACHE_DISTANCE_M = 500.0

    @Volatile private var cachedLat: Double = 0.0
    @Volatile private var cachedLng: Double = 0.0
    @Volatile private var cachedAtMs: Long = 0L
    @Volatile private var cachedStations: List<ChargerStation> = emptyList()

    suspend fun fetchNearby(lat: Double, lng: Double, forceRefresh: Boolean = false): Result<List<ChargerStation>> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (!forceRefresh &&
                cachedStations.isNotEmpty() &&
                now - cachedAtMs < CACHE_TTL_MS &&
                GeoFenceMath.distanceMeters(lat, lng, cachedLat, cachedLng) <= CACHE_DISTANCE_M
            ) {
                return@withContext Result.success(cachedStations)
            }

            val query = String.format(
                Locale.US,
                "[out:json][timeout:10];(node[\"amenity\"=\"charging_station\"](around:%d,%.6f,%.6f);way[\"amenity\"=\"charging_station\"](around:%d,%.6f,%.6f););out center tags;",
                SEARCH_RADIUS_M, lat, lng,
                SEARCH_RADIUS_M, lat, lng
            )

            var lastError: Throwable? = null
            for (endpoint in listOf(OVERPASS_PRIMARY, OVERPASS_MIRROR)) {
                try {
                    val json = postForm(endpoint, "data=" + URLEncoder.encode(query, "UTF-8"))
                    val stations = parseOverpass(json)
                    cachedLat = lat
                    cachedLng = lng
                    cachedAtMs = System.currentTimeMillis()
                    cachedStations = stations
                    return@withContext Result.success(stations)
                } catch (t: Throwable) {
                    lastError = t
                }
            }
            if (cachedStations.isNotEmpty() &&
                GeoFenceMath.distanceMeters(lat, lng, cachedLat, cachedLng) <= 2_500.0
            ) {
                return@withContext Result.success(cachedStations)
            }
            Result.failure(lastError ?: IllegalStateException("Couldn't reach charger directory"))
        }

    private fun postForm(endpoint: String, body: String): String {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 10_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("User-Agent", "Ruta/1.1.0 (Android)")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseOverpass(rawJson: String): List<ChargerStation> {
        val root = JSONObject(rawJson)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val seen = HashSet<String>()
        val result = ArrayList<ChargerStation>(elements.length())

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val tags = el.optJSONObject("tags") ?: continue
            val center = el.optJSONObject("center")
            val lat = el.optDouble("lat", Double.NaN).let { if (it.isNaN()) center?.optDouble("lat", Double.NaN) ?: Double.NaN else it }
            val lng = el.optDouble("lon", Double.NaN).let { if (it.isNaN()) center?.optDouble("lon", Double.NaN) ?: Double.NaN else it }
            if (lat.isNaN() || lng.isNaN()) continue

            val id = "${el.optString("type", "n")}-${el.optLong("id", i.toLong())}"
            if (!seen.add(id)) continue

            val name = tags.optString("name").trim().ifEmpty { null }
            val operator = tags.optString("operator").trim().ifEmpty { null }
            val brand = tags.optString("brand").trim().ifEmpty { null }
            val networkTag = tags.optString("network").trim().ifEmpty { null }
            val network = ChargerPlanner.classifyNetwork(name, operator, brand, networkTag)

            val displayName = name
                ?: listOfNotNull(brand ?: operator ?: networkTag, "EV Charger").joinToString(" · ")

            val address = listOfNotNull(
                tags.optString("addr:street").trim().ifEmpty { null },
                tags.optString("addr:suburb").trim().ifEmpty { null },
                tags.optString("addr:city").trim().ifEmpty { null }
            ).distinct().joinToString(", ").ifEmpty { null }

            val tagValues = buildString {
                val keys = tags.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    append(k).append('=').append(tags.optString(k)).append(' ')
                }
            }
            val powerKw = listOf(
                "maxpower",
                "charging_station:output",
                "output",
                "power",
                "socket:type2:output",
                "socket:ccs:output",
                "socket:chademo:output",
                "socket:schuko:output"
            ).firstNotNullOfOrNull { key -> ChargerPlanner.parsePowerKw(tags.optString(key)) }
            val isFast = ChargerPlanner.isFastCharger(displayName, tagValues, powerKw)

            val totalSlots = listOf("capacity", "capacity:charging", "charging_station:capacity")
                .firstNotNullOfOrNull { key -> tags.optString(key).trim().toIntOrNull()?.takeIf { it > 0 } }
            val availableSlots = listOf("available", "available_slots", "charging_station:available")
                .firstNotNullOfOrNull { key -> tags.optString(key).trim().toIntOrNull()?.takeIf { it >= 0 } }

            val connectorSummary = buildList {
                if (powerKw != null) add("${Fmt.decimal(powerKw)} kW")
                else if (isFast) add("Fast DC")
                else add("Standard AC")
                if (availableSlots != null && totalSlots != null) {
                    add("$availableSlots/$totalSlots slots")
                } else if (totalSlots != null) {
                    add("$totalSlots slots")
                }
            }.joinToString(" · ").ifEmpty { null }

            result += ChargerStation(
                id = id,
                name = displayName,
                network = network,
                lat = lat,
                lng = lng,
                address = address,
                isFast = isFast,
                powerKw = powerKw,
                availableSlots = availableSlots,
                totalSlots = totalSlots,
                connectorSummary = connectorSummary
            )
        }
        return result
    }

    fun mapsNavigationUri(lat: Double, lng: Double): Uri =
        Uri.parse(String.format(Locale.US, "google.navigation:q=%.6f,%.6f&mode=d", lat, lng))

    fun mapsWebDirectionsUri(lat: Double, lng: Double): Uri =
        Uri.parse(String.format(Locale.US, "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f&travelmode=driving", lat, lng))

    fun mapsSearchUri(lat: Double, lng: Double, filter: ChargerFilter): Uri {
        val query = when (filter) {
            ChargerFilter.VIDA -> "Vida EV charger"
            ChargerFilter.ATHER -> "Ather Grid EV charger"
            ChargerFilter.COMMUNITY -> "EV fast charging station"
            ChargerFilter.ALL -> "EV charging station"
        }
        return Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%s", lat, lng, Uri.encode(query)))
    }
}
