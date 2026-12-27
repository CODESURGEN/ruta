package dev.codesurgen.ruta

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

object SafetyStore {
    private const val PREFS = "ruta_safety"
    private const val KEY_SOS_CONTACTS = "sos_contacts"
    private const val KEY_SOS_MESSAGE = "sos_message"
    private const val KEY_CRASH_ENABLED = "crash_enabled"
    private const val KEY_THEFT_WATCH = "theft_watch"
    private const val KEY_ZONES = "geo_zones"
    private const val KEY_REMINDERS = "service_reminders"
    private const val KEY_SAVINGS_ELEC = "savings_elec_rate"
    private const val KEY_SAVINGS_CAP = "savings_cap_kwh"
    private const val KEY_SAVINGS_PETROL = "savings_petrol_price"
    private const val KEY_SAVINGS_KMPL = "savings_petrol_kmpl"
    private const val KEY_RIDE_TAGS = "ride_annotations"

    private val insideZones = HashSet<String>()
    private var lastImmobilised: Boolean? = null

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------------------------------------------------------------- SOS

    fun loadSos(ctx: Context): SosConfig {
        val p = prefs(ctx)
        val raw = p.getString(KEY_SOS_CONTACTS, "") ?: ""
        val contacts = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3)
        val msg = p.getString(KEY_SOS_MESSAGE, null) ?: "SOS: I need help with my scooter ride."
        val crash = p.getBoolean(KEY_CRASH_ENABLED, false)
        return SosConfig(contacts = contacts, message = msg, crashDetectionEnabled = crash)
    }

    fun saveSos(ctx: Context, config: SosConfig) {
        prefs(ctx).edit()
            .putString(KEY_SOS_CONTACTS, config.contacts.take(3).joinToString(","))
            .putString(KEY_SOS_MESSAGE, config.message)
            .putBoolean(KEY_CRASH_ENABLED, config.crashDetectionEnabled)
            .apply()
    }

    fun triggerSosSms(activity: Activity, scooterName: String?, lat: Double?, lng: Double?): Boolean {
        val cfg = loadSos(activity)
        val body = SosFormatter.buildMessage(cfg.message, scooterName, lat, lng)
        if (cfg.contacts.isNotEmpty()) {
            val uri = Uri.parse("smsto:" + Uri.encode(cfg.contacts.joinToString(";")))
            val smsIntent = Intent(Intent.ACTION_SENDTO, uri).putExtra("sms_body", body)
            if (tryStart(activity, smsIntent)) return true
        }
        val shareIntent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "SOS Alert")
            .putExtra(Intent.EXTRA_TEXT, body)
        return tryStart(activity, Intent.createChooser(shareIntent, "Send SOS"))
    }

    fun dialPrimarySos(activity: Activity): Boolean {
        val primary = loadSos(activity).contacts.firstOrNull() ?: return false
        val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(primary)))
        return tryStart(activity, dial)
    }

    // ---------------------------------------------------------------- Immobilisation / Theft watch

    fun theftWatchEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_THEFT_WATCH, false)

    fun setTheftWatchEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_THEFT_WATCH, enabled).apply()
    }

    fun checkImmobilisationChange(ctx: Context, immobilised: Boolean): String? {
        val prev = lastImmobilised
        lastImmobilised = immobilised
        if (!theftWatchEnabled(ctx) || prev == null || prev == immobilised) return null
        return if (immobilised) "Scooter immobilised" else "Scooter immobilisation cleared"
    }

    fun openOfficialApp(activity: Activity, brand: Brand?): Boolean {
        val pkg = when (brand) {
            Brand.HERO_VIDA -> "com.heromotocorp.vida"
            Brand.TVS_IQUBE -> "com.tvsmotor.iqube"
            else -> "com.heromotocorp.vida"
        }
        val launch = activity.packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null && tryStart(activity, launch)) return true
        return false
    }

    // ---------------------------------------------------------------- Geo-fencing

    fun loadZones(ctx: Context): List<GeoZone> {
        val raw = prefs(ctx).getString(KEY_ZONES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                GeoZone(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    lat = o.getDouble("lat"),
                    lng = o.getDouble("lng"),
                    radiusM = o.optInt("radiusM", 500),
                    enabled = o.optBoolean("enabled", true),
                    alertOnEnter = o.optBoolean("alertOnEnter", true),
                    alertOnExit = o.optBoolean("alertOnExit", true)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveZones(ctx: Context, zones: List<GeoZone>) {
        val arr = JSONArray()
        for (z in zones) {
            arr.put(JSONObject().apply {
                put("id", z.id)
                put("name", z.name)
                put("lat", z.lat)
                put("lng", z.lng)
                put("radiusM", z.radiusM)
                put("enabled", z.enabled)
                put("alertOnEnter", z.alertOnEnter)
                put("alertOnExit", z.alertOnExit)
            })
        }
        prefs(ctx).edit().putString(KEY_ZONES, arr.toString()).apply()
    }

    fun evaluateGeofences(ctx: Context, lat: Double, lng: Double): List<GeoTransition> {
        val zones = loadZones(ctx)
        if (zones.isEmpty()) return emptyList()
        return GeoFenceMath.evaluate(zones, lat, lng, insideZones)
    }

    // ---------------------------------------------------------------- Service Reminders

    fun loadReminders(ctx: Context): List<ServiceReminder> {
        val raw = prefs(ctx).getString(KEY_REMINDERS, null)
        if (raw == null) {
            val defaults = listOf(
                ServiceReminder("srv_periodic", "Periodic service", 3000, 0.0),
                ServiceReminder("srv_tyre_brake", "Tyre & brake check", 1000, 0.0)
            )
            saveReminders(ctx, defaults)
            return defaults
        }
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ServiceReminder(
                    id = o.getString("id"),
                    title = o.getString("title"),
                    intervalKm = o.optInt("intervalKm", 3000),
                    lastDoneOdoKm = o.optDouble("lastDoneOdoKm", 0.0)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveReminders(ctx: Context, list: List<ServiceReminder>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("title", r.title)
                put("intervalKm", r.intervalKm)
                put("lastDoneOdoKm", r.lastDoneOdoKm)
            })
        }
        prefs(ctx).edit().putString(KEY_REMINDERS, arr.toString()).apply()
    }

    // ---------------------------------------------------------------- Savings

    fun loadSavings(ctx: Context): SavingsConfig {
        val p = prefs(ctx)
        return SavingsConfig(
            electricityRatePerKwh = p.getFloat(KEY_SAVINGS_ELEC, 8.0f).toDouble(),
            batteryCapacityKwh = p.getFloat(KEY_SAVINGS_CAP, 3.94f).toDouble(),
            petrolPricePerLitre = p.getFloat(KEY_SAVINGS_PETROL, 102.0f).toDouble(),
            petrolKmPerLitre = p.getFloat(KEY_SAVINGS_KMPL, 45.0f).toDouble()
        )
    }

    fun saveSavings(ctx: Context, config: SavingsConfig) {
        prefs(ctx).edit()
            .putFloat(KEY_SAVINGS_ELEC, config.electricityRatePerKwh.toFloat())
            .putFloat(KEY_SAVINGS_CAP, config.batteryCapacityKwh.toFloat())
            .putFloat(KEY_SAVINGS_PETROL, config.petrolPricePerLitre.toFloat())
            .putFloat(KEY_SAVINGS_KMPL, config.petrolKmPerLitre.toFloat())
            .apply()
    }

    // ---------------------------------------------------------------- Ride Tags & Notes

    fun loadAllAnnotations(ctx: Context): Map<Long, RideAnnotation> {
        val raw = prefs(ctx).getString(KEY_RIDE_TAGS, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val map = HashMap<Long, RideAnnotation>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val id = k.toLongOrNull() ?: continue
                val entry = obj.optJSONObject(k) ?: continue
                map[id] = RideAnnotation(
                    tag = RideTag.of(entry.optString("tag", "")),
                    note = entry.optString("note", "")
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    fun getRideAnnotation(ctx: Context, rideId: Long): RideAnnotation =
        loadAllAnnotations(ctx)[rideId] ?: RideAnnotation()

    fun setRideAnnotation(ctx: Context, rideId: Long, annotation: RideAnnotation) {
        val raw = prefs(ctx).getString(KEY_RIDE_TAGS, null)
        val obj = runCatching { if (raw != null) JSONObject(raw) else JSONObject() }.getOrElse { JSONObject() }
        if (annotation.tag == RideTag.NONE && annotation.note.isBlank()) {
            obj.remove(rideId.toString())
        } else {
            obj.put(rideId.toString(), JSONObject().apply {
                put("tag", annotation.tag.id)
                put("note", annotation.note.trim())
            })
        }
        prefs(ctx).edit().putString(KEY_RIDE_TAGS, obj.toString()).apply()
    }

    private fun tryStart(activity: Activity, intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

class CrashMonitor(
    context: Context,
    private val speedProvider: () -> Double,
    private val onCrashDetected: () -> Unit
) : SensorEventListener {
    private val mgr = context.applicationContext.getSystemService(SensorManager::class.java)
    private val accel = mgr?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val heuristic = CrashHeuristic()
    private var active = false

    fun setActive(want: Boolean) {
        if (want == active) return
        if (want && accel != null) {
            heuristic.reset()
            mgr?.registerListener(this, accel, SensorManager.SENSOR_DELAY_NORMAL)
            active = true
        } else {
            mgr?.unregisterListener(this)
            heuristic.reset()
            active = false
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.size < 3) return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val g = sqrt((x * x + y * y + z * z).toDouble()) / SensorManager.GRAVITY_EARTH
        if (heuristic.onSample(g, speedProvider(), System.currentTimeMillis())) {
            onCrashDetected()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
