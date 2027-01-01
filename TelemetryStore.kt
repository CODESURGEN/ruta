package dev.codesurgen.ruta

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.min

/**
 * Numeric telemetry, rides and charging sessions; navigation destinations are never stored here.
 * Pack 0 = scooter total. Use [shared] so the UI and [RideService] share one connection pool. Every
 * call does disk I/O: call from a background thread. Retention ([prune]): readings 30 days; rides,
 * ride points and charging sessions 1 year.
 *
 * Demo mode (F-DEMO) uses a second, separate file ([demo], [DEMO_NAME]) with the same schema, filled
 * by [seedDemo] and deleted with [deleteDemo] when the demo ends; the real file is never opened for it.
 */
class TelemetryStore(context: Context, name: String = NAME) : SQLiteOpenHelper(context.applicationContext ?: context, name, null, VERSION) {
    init { setWriteAheadLoggingEnabled(true) }

    private val app: Context = context.applicationContext ?: context

    /** This is the demo history file, not the rider's. */
    val isDemo: Boolean = name == DEMO_NAME

    /** Set by [retire]: the file is about to be deleted, so it must not be opened (or re-created) again. */
    @Volatile private var retired = false

    override fun getReadableDatabase(): SQLiteDatabase {
        check(!retired) { "Demo history has ended" }
        return super.getReadableDatabase()
    }

    override fun getWritableDatabase(): SQLiteDatabase {
        check(!retired) { "Demo history has ended" }
        return super.getWritableDatabase()
    }

    /** [TelemetrySchema.CREATE]: v1 readings, v5 tables, v6 places_v, v8 scooter columns (same column order as an upgrade). */
    override fun onCreate(db: SQLiteDatabase) {
        TelemetrySchema.CREATE.forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 (Bafang SDK metrics) never received real data; start clean with the TCU metrics.
        if (oldVersion < 2) { db.execSQL("DROP TABLE IF EXISTS readings"); onCreate(db); return }
        // v2: 1.0.4 stored 0.01 °C temperatures without the −40 °C offset (6930 → 69.3, not 29.3).
        // 1.0.3 never stored temperatures.
        if (oldVersion < 3) db.execSQL("UPDATE readings SET value = value - 40 WHERE metric='TEMPERATURE' AND value > 45")
        // v3: 1.0.4 also stored empty temperature fields (raw 0) as 0.0 °C, and 1.0.5 before its
        // latch could store them as −40 °C. Neither is a real reading in this climate.
        if (oldVersion < 4) db.execSQL("DELETE FROM readings WHERE metric='TEMPERATURE' AND (value = 0 OR value <= -39.9)")
        // v6 → v7 (2.1): BMS glitches reached the store (HEALTH 10.25 %, SOE 0.12 % next to the −39.6 °C
        // placeholder, a lone SOC of 0.02 %) and spiked the charts. The live decoder's rules
        // ([HistoryCleaner]) now run over stored history once. Before the v5 step (charging sessions are
        // recovered from clean charge history) and the v6 step (it deletes the placeholder temperatures
        // this pass uses to find a sleeping pack's whole frame).
        if (oldVersion < 7) {
            val removed = cleanReadings(db)
            DiagLog.append("History upgraded to v7: removed $removed implausible battery reading(s)")
        }
        // v4 → v5: rides, ride points and charging sessions; readings are kept. Charging sessions are
        // recovered from the stored SOC history (rides cannot be: there was no GPS track).
        if (oldVersion < 5) {
            createV5(db)
            val soc = db.rawQuery("SELECT time,value FROM readings WHERE pack=0 AND metric='SOC' ORDER BY time", null).use { c ->
                buildList { while (c.moveToNext()) add(ValueAt(c.getLong(0), c.getDouble(1))) }
            }
            RideMath.chargeSessions(soc).forEach { putChargeSession(db, it, scooter = null) }
        }
        // v5 → v6 (2.1): pack 1 sends raw 0x0028 temperature placeholders (−39.6 °C in the ÷100 mode);
        // no real reading is below −30 °C. Temperatures are rounded to 0.01 °C (older rows carry float
        // noise such as 29.299999999999997). Place names from 2.0 ("Greenfield, Northgate") are marked
        // for a new lookup in the street + area format; they stay visible until it succeeds.
        if (oldVersion < 6) {
            val placeholders = db.delete("readings", "metric='TEMPERATURE' AND value < -30", null)
            db.execSQL("UPDATE readings SET value = ROUND(value, 2) WHERE metric='TEMPERATURE'")
            addPlacesVersion(db)
            DiagLog.append("History upgraded to v6: removed $placeholders placeholder temperature reading(s)")
        }
        // v7 → v8 (multi-brand): additive only, and last, so the fixes above only ever see legacy (Hero)
        // rows. Existing rows keep scooter NULL (legacy, see TelemetrySchema's query rule); nothing is
        // rewritten or backfilled and no preferences are read here. Data fixes after v8 must AND in
        // TelemetrySchema.HERO_ROWS.
        val v8 = TelemetrySchema.upgradeToV8(oldVersion)
        if (v8.isNotEmpty()) {
            v8.forEach(db::execSQL)
            DiagLog.append("History upgraded to v8: rows now record their scooter")
        }
    }

    /**
     * Deletes stored readings the live rules reject ([HistoryCleaner]: sleeping-pack frames, HEALTH
     * below 50 %, single-sample SOC/SOE jumps); returns the number of rows deleted. One streaming pass.
     */
    private fun cleanReadings(db: SQLiteDatabase): Int {
        val metrics = Metric.entries.associateBy { it.name }
        val cleaner = HistoryCleaner()
        db.rawQuery("SELECT id,session,time,pack,metric,value FROM readings ORDER BY pack,time,session,id", null).use { c ->
            while (c.moveToNext()) {
                val metric = metrics[c.getString(4)] ?: continue
                cleaner.add(StoredReading(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3), metric, c.getDouble(5)))
            }
        }
        val rejected = cleaner.finish()
        rejected.chunked(500).forEach { ids -> db.execSQL("DELETE FROM readings WHERE id IN (${ids.joinToString(",")})") }
        return rejected.size
    }

    /** rides.places_v: format of the stored place names; rows below [PLACES_VERSION] are looked up again. */
    private fun addPlacesVersion(db: SQLiteDatabase) {
        db.execSQL(TelemetrySchema.ADD_PLACES_VERSION)
    }

    private fun createV5(db: SQLiteDatabase) {
        TelemetrySchema.CREATE_V5.forEach(db::execSQL)
    }

    /** The shared instance is never closed (the service may still be writing); other instances close normally. */
    override fun close() { if (this !== instance) super.close() }

    /**
     * Demo history only: refuses every later call (a query still queued by a screen then fails instead
     * of re-creating the file) and closes; running queries finish first. Then [deleteDemo].
     */
    fun retire() {
        check(isDemo) { "Only the demo history can be retired" }
        retired = true
        super.close()
    }

    // ------------------------------------------------------------------ scooter stamp (v8)

    @Volatile private var scooter: ScooterRef? = null
    /** Addresses whose `vehicles` row this instance has written (brand and model as last recorded). */
    private val recorded = java.util.concurrent.ConcurrentHashMap<String, ScooterRef>()

    /**
     * The scooter new rows are stamped with from now on (MainActivity sets it on connect). No disk I/O:
     * its `vehicles` row is written with the next stamped row.
     */
    fun useScooter(ref: ScooterRef?) {
        val before = scooter
        scooter = ref
        if (before?.brand != ref?.brand) invalidateEfficiency() // The All-scope default follows the brand.
    }

    /**
     * The scooter for a new row: the one set with [useScooter], else (a ride or charge recorded before
     * any connect) the demo scooter in the demo file or the active saved scooter. Null only when none
     * is saved: the row is then legacy, like rows from before v8.
     */
    private fun stampScooter(): ScooterRef? = scooter
        ?: if (isDemo) Demo.scooter.ref else Scooters.active(app)?.let { ScooterRef(it.mac, it.brand, it.model) }

    /**
     * The QA simulator's scooter (Sim, `--es sim …`) is the one new rows would be stamped with: its
     * readings, rides and charging sessions are not written, so simulated data never reaches the
     * rider's history (every screen reads it across scooters). RideTracker also keeps its parked
     * spot out of the rider's parking prefs.
     */
    fun simulated(): Boolean = !isDemo && Sim.isSimAddress(stampScooter()?.mac)

    /** [stampScooter]'s address, after making sure its `vehicles` row exists (first stamp per process). */
    private fun stamp(db: SQLiteDatabase): String? {
        val ref = stampScooter() ?: return null
        if (recorded[ref.mac] != ref) {
            recordVehicle(db, ref)
            recorded[ref.mac] = ref
        }
        return ref.mac
    }

    /** Adds [ref] to `vehicles` (first_seen kept) and records its brand, and its model when known. */
    private fun recordVehicle(db: SQLiteDatabase, ref: ScooterRef) {
        db.insertWithOnConflict("vehicles", null, ContentValues().apply {
            put("mac", ref.mac); put("brand", ref.brand.id); put("model", ref.model); put("first_seen", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_IGNORE)
        db.update("vehicles", ContentValues().apply { put("brand", ref.brand.id); ref.model?.let { put("model", it) } },
            "mac=?", arrayOf(ref.mac))
    }

    // ------------------------------------------------------------------ readings

    private val lastSaved = mutableMapOf<Pair<Int, Metric>, Reading>()
    private var session = ""
    @Synchronized fun newSession(id: String) { session = id; lastSaved.clear() }

    /** Stores at most one reading per pack and metric every 30 s (health and status: on change or every 5 min). */
    @Synchronized fun save(reading: Reading) {
        if (simulated()) return
        val key = reading.pack to reading.metric
        if (!due(lastSaved[key], reading)) return
        val db = writableDatabase
        val scooter = stamp(db)
        db.insertOrThrow("readings", null, ContentValues().apply {
            put("session", session); put("time", reading.time); put("pack", reading.pack)
            put("metric", reading.metric.name); put("value", reading.value); put(TelemetrySchema.SCOOTER, scooter)
        })
        lastSaved[key] = reading
    }

    private fun due(previous: Reading?, next: Reading): Boolean {
        if (previous == null) return true
        val elapsed = next.time - previous.time
        if (elapsed < 0) return true // Clock moved back.
        if (elapsed < 30_000) return false
        return when (next.metric) {
            Metric.HEALTH -> elapsed >= 300_000 || abs(next.value - previous.value) >= 0.5
            Metric.STATUS -> elapsed >= 300_000 || next.value != previous.value
            else -> true
        }
    }

    fun prune(now: Long) {
        invalidateEfficiency()
        val db = writableDatabase
        val readings = (now - READINGS_DAYS * DAY_MS).toString()
        val rides = (now - RIDES_DAYS * DAY_MS).toString()
        db.delete("readings", "time < ?", arrayOf(readings))
        db.delete("ride_points", "ride IN (SELECT id FROM rides WHERE started < ?)", arrayOf(rides))
        db.delete("rides", "started < ?", arrayOf(rides))
        db.delete("charge_sessions", "started < ?", arrayOf(rides))
    }

    fun chargeHistory(pack: Int, since: Long, scope: HistoryScope = HistoryScope.All): List<Reading> = readableDatabase.rawQuery(
        "SELECT time,value FROM readings WHERE pack=? AND metric='SOC' AND time>=?${TelemetrySchema.and(scope)} ORDER BY time DESC LIMIT 8641",
        TelemetrySchema.args(scope, pack.toString(), since.toString())
    ).use { cursor -> buildList {
        while (cursor.moveToNext()) add(Reading(pack, Metric.SOC, cursor.getDouble(1), cursor.getLong(0)))
    }.reversed() }

    /**
     * [metric] on [pack] in [sinceMs, untilMs) averaged into at most [buckets] buckets (see
     * [RideMath.downsample]): e.g. 24 h → 96, 7 d → 168, 30 d → 120 buckets. [scope]: every scooter by default.
     */
    fun history(metric: Metric, pack: Int, sinceMs: Long, buckets: Int, untilMs: Long = System.currentTimeMillis(),
                scope: HistoryScope = HistoryScope.All): List<BucketPoint> {
        if (buckets <= 0 || untilMs <= sinceMs) return emptyList()
        val width = RideMath.bucketWidth(sinceMs, untilMs, buckets)
        return readableDatabase.rawQuery(
            "SELECT (time - $sinceMs) / $width AS b, AVG(value), MIN(value), MAX(value), COUNT(*) FROM readings " +
                "WHERE pack=? AND metric=? AND time>=? AND time<?${TelemetrySchema.and(scope)} GROUP BY b ORDER BY b",
            TelemetrySchema.args(scope, pack.toString(), metric.name, sinceMs.toString(), untilMs.toString())
        ).use { c -> buildList {
            while (c.moveToNext()) add(BucketPoint(sinceMs + c.getLong(0) * width + width / 2, c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getInt(4)))
        } }
    }

    /** Temperature history per pack (0 = scooter, 1, 2); packs without readings are absent. */
    fun temperatureTrend(sinceMs: Long, buckets: Int, untilMs: Long = System.currentTimeMillis(), scope: HistoryScope = HistoryScope.All): Map<Int, List<BucketPoint>> =
        (0..2).associateWith { history(Metric.TEMPERATURE, it, sinceMs, buckets, untilMs, scope) }.filterValues { it.isNotEmpty() }

    /** Pack balance: avg = pack 1 − pack 2 charge (points) in buckets where both packs reported; min/max equal avg. */
    fun packBalance(sinceMs: Long, buckets: Int, untilMs: Long = System.currentTimeMillis(), scope: HistoryScope = HistoryScope.All): List<BucketPoint> {
        val two = history(Metric.SOC, 2, sinceMs, buckets, untilMs, scope).associateBy { it.time }
        return history(Metric.SOC, 1, sinceMs, buckets, untilMs, scope).mapNotNull { one ->
            two[one.time]?.let { val diff = one.avg - it.avg; BucketPoint(one.time, diff, diff, diff, min(one.count, it.count)) }
        }
    }

    /** Most recent stored reading, or null. */
    fun latest(metric: Metric, pack: Int, scope: HistoryScope = HistoryScope.All): Reading? = readableDatabase.rawQuery(
        "SELECT time,value FROM readings WHERE pack=? AND metric=?${TelemetrySchema.and(scope)} ORDER BY time DESC LIMIT 1",
        TelemetrySchema.args(scope, pack.toString(), metric.name)
    ).use { c -> if (c.moveToFirst()) Reading(pack, metric, c.getDouble(1), c.getLong(0)) else null }

    // ------------------------------------------------------------------ rides (read)

    /** Finished rides, newest first. */
    fun rides(limit: Int = 100, sinceMs: Long = 0, scope: HistoryScope = HistoryScope.All): List<Ride> = readableDatabase.rawQuery(
        "SELECT $RIDE_COLUMNS FROM rides WHERE finished=1 AND started>=?${TelemetrySchema.and(scope)} ORDER BY started DESC LIMIT $limit",
        TelemetrySchema.args(scope, sinceMs.toString())
    ).use { c -> buildList { while (c.moveToNext()) add(c.ride()) } }

    fun ride(id: Long): Ride? = readableDatabase.rawQuery(
        "SELECT $RIDE_COLUMNS FROM rides WHERE id=?", arrayOf(id.toString())
    ).use { c -> if (c.moveToFirst()) c.ride() else null }

    /** The ride's track in time order. */
    fun ridePoints(id: Long): List<RidePoint> = readableDatabase.rawQuery(
        "SELECT time,lat,lng,speed,distance,accuracy FROM ride_points WHERE ride=? ORDER BY time", arrayOf(id.toString())
    ).use { c -> buildList {
        while (c.moveToNext()) add(RidePoint(c.getLong(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getDouble(4), c.getDouble(5)))
    } }

    fun rideStats(sinceMs: Long = 0, scope: HistoryScope = HistoryScope.All): RideStats = readableDatabase.rawQuery(
        "SELECT COUNT(*), TOTAL(distance_m), TOTAL(duration_s), TOTAL(moving_s), COALESCE(MAX(peak_kmh), 0.0), " +
            "TOTAL(CASE WHEN soc_start IS NOT NULL AND soc_end IS NOT NULL THEN soc_start - soc_end ELSE 0.0 END), " +
            "TOTAL(CASE WHEN soc_start IS NOT NULL AND soc_end IS NOT NULL THEN distance_m ELSE 0.0 END) " +
            "FROM rides WHERE finished=1 AND started>=?${TelemetrySchema.and(scope)}",
        TelemetrySchema.args(scope, sinceMs.toString())
    ).use { c ->
        if (!c.moveToFirst()) return@use RideStats(0, 0.0, 0L, 0L, 0.0, 0.0, 0.0, null)
        val count = c.getInt(0)
        val distance = c.getDouble(1)
        val duration = c.getLong(2)
        val moving = c.getLong(3)
        val peak = c.getDouble(4)
        val used = c.getDouble(5)
        val meteredKm = c.getDouble(6) / 1000.0
        RideStats(
            count, distance, duration, moving, peak,
            RideMath.averageKmh(distance, moving * 1000), used,
            if (used >= RideMath.MIN_USED_PERCENT) meteredKm / used else null
        )
    }

    /**
     * Metres ridden in finished rides that started at or after [startMs] (e.g. local midnight for
     * Home's "Today"); a ride still recording is not included. 0 on no rides.
     */
    fun distanceSince(startMs: Long, scope: HistoryScope = HistoryScope.All): Double = readableDatabase.rawQuery(
        "SELECT TOTAL(distance_m) FROM rides WHERE finished=1 AND started>=?${TelemetrySchema.and(scope)}", TelemetrySchema.args(scope, startMs.toString())
    ).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }

    // ------------------------------------------------------------------ range

    /** Per scope: the learned efficiency (cleared whenever rides change). */
    private val learned = java.util.concurrent.ConcurrentHashMap<HistoryScope, RangeEfficiency>()
    private val efficiencyGeneration = java.util.concurrent.atomic.AtomicInteger()

    /**
     * The brand whose range defaults (RangeModel via [BrandProfile]) apply to [scope]: the scope's
     * scooter, else the stamped one, else Hero Vida (today's values).
     */
    private fun profile(scope: HistoryScope): BrandProfile =
        BrandRegistry.of((scope as? HistoryScope.Scooter)?.ref?.brand ?: scooter?.brand ?: Brand.HERO_VIDA)

    /**
     * The efficiency the range estimate uses ([RangeModel.efficiency] over stored rides ≥ 3 km that used
     * ≥ 2 points, in [scope]): learned, or the brand's default with [RangeEfficiency.learned] = false
     * ("est.") without such rides or on a storage error. Show exactly this (or [RangeEstimate.kmPerPercent])
     * as Efficiency. Disk I/O on the first call and after rides change; cached otherwise.
     */
    fun efficiency(scope: HistoryScope = HistoryScope.All): RangeEfficiency {
        learned[scope]?.let { return it }
        val generation = efficiencyGeneration.get()
        val profile = profile(scope)
        return try {
            // Literals, not bound strings: a text parameter never compares numerically with an expression.
            val rides = readableDatabase.rawQuery(
                "SELECT $RIDE_COLUMNS FROM rides WHERE finished=1 AND distance_m >= ${RangeModel.LEARN_MIN_KM * 1000} " +
                    "AND soc_start IS NOT NULL AND soc_end IS NOT NULL AND soc_start - soc_end >= ${RangeModel.LEARN_MIN_USED_PERCENT}" +
                    "${TelemetrySchema.and(scope)} ORDER BY started",
                TelemetrySchema.where(scope)?.args?.toTypedArray()
            ).use { c -> buildList { while (c.moveToNext()) add(c.ride()) } }
            RangeModel.efficiency(rides, profile).also { if (efficiencyGeneration.get() == generation) learned[scope] = it }
        } catch (e: Exception) {
            DiagLog.append("Range efficiency query failed: ${e.javaClass.simpleName}")
            RangeEfficiency.defaultFor(profile)
        }
    }

    /** Learned km per charge point: [efficiency]'s value (same disk I/O and caching). */
    fun kmPerPercent(scope: HistoryScope = HistoryScope.All): Double = efficiency(scope).kmPerPercent

    /** The last [efficiency] result (every scooter) without disk I/O (safe on the main thread); the default until computed. */
    val cachedEfficiency: RangeEfficiency get() = learned[HistoryScope.All] ?: RangeEfficiency.defaultFor(profile(HistoryScope.All))

    /** [cachedEfficiency]'s value. */
    val cachedKmPerPercent: Double get() = cachedEfficiency.kmPerPercent

    private fun invalidateEfficiency() { efficiencyGeneration.incrementAndGet(); learned.clear() }

    /** Estimated range history in km: pack-0 charge [history] × the current [kmPerPercent]. */
    fun rangeHistory(sinceMs: Long, buckets: Int, untilMs: Long = System.currentTimeMillis(), scope: HistoryScope = HistoryScope.All): List<BucketPoint> =
        RangeModel.series(history(Metric.SOC, 0, sinceMs, buckets, untilMs, scope), kmPerPercent(scope))

    /** Charging sessions, newest first (an in-progress session appears with its latest progress). */
    fun chargeSessions(limit: Int = 50, sinceMs: Long = 0, scope: HistoryScope = HistoryScope.All): List<ChargeSession> = readableDatabase.rawQuery(
        "SELECT started,ended,soc_start,soc_end,id FROM charge_sessions WHERE started>=?${TelemetrySchema.and(scope)} ORDER BY started DESC LIMIT $limit",
        TelemetrySchema.args(scope, sinceMs.toString())
    ).use { c -> buildList { while (c.moveToNext()) add(ChargeSession(c.getLong(0), c.getLong(1), c.getDouble(2), c.getDouble(3), c.getLong(4))) } }

    // ------------------------------------------------------------------ rides (write; used by RideTracker)

    /**
     * Opens an unfinished ride row stamped with the scooter (its points inherit it) and returns its id;
     * -1 (nothing stored, RideTracker then saves nothing of it) while the simulator is the scooter.
     */
    fun beginRide(start: Long, socStart: Double?): Long {
        if (simulated()) return -1L
        val db = writableDatabase
        val scooter = stamp(db)
        return db.insertOrThrow("rides", null, ContentValues().apply {
            put("started", start); put("ended", start); put("soc_start", socStart); put("finished", 0); put("places_v", PLACES_VERSION)
            put(TelemetrySchema.SCOOTER, scooter)
        })
    }

    fun appendRidePoints(rideId: Long, points: List<RidePoint>, socStart: Double?, socLatest: Double?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues()
            for (p in points) {
                values.clear()
                values.put("ride", rideId); values.put("time", p.time); values.put("lat", p.lat); values.put("lng", p.lng)
                values.put("speed", p.speedKmh); values.put("distance", p.distanceM); values.put("accuracy", p.accuracyM)
                db.insertOrThrow("ride_points", null, values)
            }
            // Keeps the charge readings on the open row so a recovered ride still has km per %.
            db.update("rides", ContentValues().apply {
                put("soc_start", socStart); put("soc_end", socLatest); points.lastOrNull()?.let { put("ended", it.time) }
            }, "id=?", arrayOf(rideId.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Stores the summary and drops the idle points trimmed off either end. */
    fun finishRide(ride: Ride) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.update("rides", ContentValues().apply {
                put("started", ride.start); put("ended", ride.end)
                put("start_lat", ride.startLat); put("start_lng", ride.startLng); put("end_lat", ride.endLat); put("end_lng", ride.endLng)
                put("start_place", ride.startPlace); put("end_place", ride.endPlace)
                put("distance_m", ride.distanceM); put("duration_s", ride.durationS); put("moving_s", ride.movingS)
                put("peak_kmh", ride.peakKmh); put("avg_kmh", ride.avgKmh)
                put("soc_start", ride.socStart); put("soc_end", ride.socEnd); put("finished", 1)
                put("places_v", PLACES_VERSION) // The names written here (or looked up next) are in the current format.
            }, "id=?", arrayOf(ride.id.toString()))
            db.delete("ride_points", "ride=? AND (time<? OR time>?)", arrayOf(ride.id.toString(), ride.start.toString(), ride.end.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction(); invalidateEfficiency() }
    }

    fun deleteRide(id: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("ride_points", "ride=?", arrayOf(id.toString()))
            db.delete("rides", "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction(); invalidateEfficiency() }
    }

    /** Sets whichever place names are non-null. */
    fun setRidePlaces(id: Long, startPlace: String?, endPlace: String?) {
        val values = ContentValues().apply { startPlace?.let { put("start_place", it) }; endPlace?.let { put("end_place", it) } }
        if (values.size() > 0) writableDatabase.update("rides", values, "id=?", arrayOf(id.toString()))
    }

    /** Replaces both place names with ones in the current format and marks the row as current. */
    fun replaceRidePlaces(id: Long, startPlace: String, endPlace: String) {
        writableDatabase.update("rides", ContentValues().apply {
            put("start_place", startPlace); put("end_place", endPlace); put("places_v", PLACES_VERSION)
        }, "id=?", arrayOf(id.toString()))
    }

    /** Finished rides whose place names predate the current format (2.0's "Area, City"), newest first. */
    fun ridesWithOldPlaces(sinceMs: Long, limit: Int): List<Ride> = readableDatabase.rawQuery(
        "SELECT $RIDE_COLUMNS FROM rides WHERE finished=1 AND started>=? AND places_v<$PLACES_VERSION ORDER BY started DESC LIMIT $limit",
        arrayOf(sinceMs.toString())
    ).use { c -> buildList { while (c.moveToNext()) add(c.ride()) } }

    /** Rides still marked as recording (left by a killed process); only start time and charge are meaningful. */
    fun openRides(): List<Ride> = readableDatabase.rawQuery(
        "SELECT $RIDE_COLUMNS FROM rides WHERE finished=0", null
    ).use { c -> buildList { while (c.moveToNext()) add(c.ride()) } }

    fun ridesMissingPlaces(sinceMs: Long, limit: Int): List<Ride> = readableDatabase.rawQuery(
        "SELECT $RIDE_COLUMNS FROM rides WHERE finished=1 AND started>=? AND (start_place IS NULL OR end_place IS NULL) ORDER BY started DESC LIMIT $limit",
        arrayOf(sinceMs.toString())
    ).use { c -> buildList { while (c.moveToNext()) add(c.ride()) } }

    /** Inserts or replaces the session with the same start (an in-progress or resumed session updates in place). */
    fun saveChargeSession(session: ChargeSession): Long =
        if (simulated()) -1L else writableDatabase.let { db -> putChargeSession(db, session, stamp(db)) }

    /** Removes the session that started at [start] (demo mode: its live charging session when the scenario ends). */
    fun deleteChargeSession(start: Long): Int = writableDatabase.delete("charge_sessions", "started=?", arrayOf(start.toString()))

    /**
     * [scooter] null leaves the column out: the v4 → v5 upgrade recovers legacy sessions before v8 has
     * added it. A replaced session takes the new stamp.
     */
    private fun putChargeSession(db: SQLiteDatabase, s: ChargeSession, scooter: String?): Long = db.insertWithOnConflict("charge_sessions", null, ContentValues().apply {
        put("started", s.start); put("ended", s.end); put("soc_start", s.socStart); put("soc_end", s.socEnd)
        scooter?.let { put(TelemetrySchema.SCOOTER, it) }
    }, SQLiteDatabase.CONFLICT_REPLACE)

    private fun Cursor.ride() = Ride(
        id = getLong(0), start = getLong(1), end = getLong(2),
        startLat = getDouble(3), startLng = getDouble(4), endLat = getDouble(5), endLng = getDouble(6),
        startPlace = if (isNull(7)) null else getString(7), endPlace = if (isNull(8)) null else getString(8),
        distanceM = getDouble(9), durationS = getLong(10), movingS = getLong(11), peakKmh = getDouble(12), avgKmh = getDouble(13),
        socStart = if (isNull(14)) null else getDouble(14), socEnd = if (isNull(15)) null else getDouble(15)
    )

    // ------------------------------------------------------------------ demo history (F-DEMO)

    /** Rides in the store (demo mode checks its file is seeded). */
    fun rideCount(): Long = DatabaseUtils.queryNumEntries(readableDatabase, "rides")

    /**
     * Demo file only: replaces everything with [history] (its rides with tracks, charging sessions and
     * readings) in one transaction, so readers see all of it or none of it. ~50 000 rows, about a
     * second on a phone: call it on the storage thread. Throws for the rider's own history.
     */
    fun seedDemo(history: DemoHistory) {
        check(isDemo) { "Demo data never goes into the rider's history" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (table in listOf("readings", "ride_points", "rides", "charge_sessions", "vehicles")) db.delete(table, null, null)
            recorded.clear()
            val scooter = stamp(db) ?: DemoData.DEVICE_MAC // Every demo row belongs to the demo scooter (Demo.scooter).
            val ride = db.compileStatement("INSERT INTO rides (id,started,ended,start_lat,start_lng,end_lat,end_lng,start_place,end_place," +
                "distance_m,duration_s,moving_s,peak_kmh,avg_kmh,soc_start,soc_end,finished,places_v,scooter) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,$PLACES_VERSION,?)")
            val point = db.compileStatement("INSERT INTO ride_points (ride,time,lat,lng,speed,distance,accuracy) VALUES (?,?,?,?,?,?,?)")
            for ((r, points) in history.rides) {
                ride.clearBindings()
                ride.bindLong(1, r.id); ride.bindLong(2, r.start); ride.bindLong(3, r.end)
                ride.bindDouble(4, r.startLat); ride.bindDouble(5, r.startLng); ride.bindDouble(6, r.endLat); ride.bindDouble(7, r.endLng)
                r.startPlace?.let { ride.bindString(8, it) } ?: ride.bindNull(8)
                r.endPlace?.let { ride.bindString(9, it) } ?: ride.bindNull(9)
                ride.bindDouble(10, r.distanceM); ride.bindLong(11, r.durationS); ride.bindLong(12, r.movingS)
                ride.bindDouble(13, r.peakKmh); ride.bindDouble(14, r.avgKmh)
                r.socStart?.let { ride.bindDouble(15, it) } ?: ride.bindNull(15)
                r.socEnd?.let { ride.bindDouble(16, it) } ?: ride.bindNull(16)
                ride.bindString(17, scooter)
                ride.executeInsert()
                for (p in points) {
                    point.bindLong(1, r.id); point.bindLong(2, p.time); point.bindDouble(3, p.lat); point.bindDouble(4, p.lng)
                    point.bindDouble(5, p.speedKmh); point.bindDouble(6, p.distanceM); point.bindDouble(7, p.accuracyM)
                    point.executeInsert()
                }
            }
            history.charges.forEach { putChargeSession(db, it, scooter) }
            val reading = db.compileStatement("INSERT INTO readings (session,time,pack,metric,value,scooter) VALUES ('demo',?,?,?,?,?)")
            history.forEachReading { r ->
                reading.bindLong(1, r.time); reading.bindLong(2, r.pack.toLong()); reading.bindString(3, r.metric.name); reading.bindDouble(4, r.value)
                reading.bindString(5, scooter)
                reading.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction(); invalidateEfficiency() }
    }

    // ------------------------------------------------------------------ export

    /**
     * Readings, then a rides section and a charging-sessions section, separated by blank lines. Every
     * section keeps its earlier columns and appends [TelemetrySchema.CSV_COLUMNS] (scooter, brand, model).
     */
    fun exportCsv(output: OutputStream) = output.bufferedWriter().use { writer ->
        val db = readableDatabase
        val vehicles = db.rawQuery("SELECT mac,brand,model FROM vehicles", null).use { c ->
            buildMap { while (c.moveToNext()) c.getString(0).let { put(it, VehicleRow(it, c.getString(1), if (c.isNull(2)) null else c.getString(2))) } }
        }
        fun brand(scooter: String?) = "," + TelemetrySchema.csvValues(scooter, vehicles).joinToString(",") { csv(it) }
        fun scooters(table: String): Map<Long, String?> = db.rawQuery("SELECT id,scooter FROM $table", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getLong(0), if (c.isNull(1)) null else c.getString(1)) }
        }
        val extra = "," + TelemetrySchema.CSV_COLUMNS.joinToString(",")
        writer.write("session,timestamp_utc_ms,pack,metric,value,unit$extra\n")
        db.rawQuery("SELECT session,time,pack,metric,value,scooter FROM readings ORDER BY time,id", null).use { cursor ->
            while (cursor.moveToNext()) {
                val unit = Metric.entries.firstOrNull { it.name == cursor.getString(3) }?.unit.orEmpty()
                val scooter = if (cursor.isNull(5)) null else cursor.getString(5)
                writer.write("${cursor.getString(0)},${cursor.getLong(1)},${cursor.getInt(2)},${cursor.getString(3)},${cursor.getDouble(4)},$unit${brand(scooter)}\n")
            }
        }
        writer.write("\nride_id,start_utc_ms,end_utc_ms,start_place,end_place,start_lat,start_lng,end_lat,end_lng," +
            "distance_m,duration_s,moving_s,peak_kmh,avg_kmh,soc_start,soc_end,km_per_percent$extra\n")
        val rideScooters = scooters("rides")
        rides(Int.MAX_VALUE).asReversed().forEach { r ->
            writer.write(listOf(r.id, r.start, r.end, csv(r.startLabel), csv(r.endLabel), r.startLat, r.startLng, r.endLat, r.endLng,
                number(r.distanceM, 0), r.durationS, r.movingS, number(r.peakKmh), number(r.avgKmh),
                r.socStart ?: "", r.socEnd ?: "", r.kmPerPercent?.let { number(it, 2) } ?: "").joinToString(",") + brand(rideScooters[r.id]) + "\n")
        }
        writer.write("\ncharge_session_id,start_utc_ms,end_utc_ms,soc_start,soc_end,duration_s,percent_per_hour$extra\n")
        val chargeScooters = scooters("charge_sessions")
        chargeSessions(Int.MAX_VALUE).asReversed().forEach { s ->
            writer.write("${s.id},${s.start},${s.end},${s.socStart},${s.socEnd},${s.durationS},${number(s.percentPerHour)}${brand(chargeScooters[s.id])}\n")
        }
    }

    private fun csv(text: String) = if (text.any { it == ',' || it == '"' || it == '\n' }) "\"" + text.replace("\"", "\"\"") + "\"" else text

    companion object {
        const val NAME = "vida_telemetry.db"
        /** v8: rows record their scooter ([TelemetrySchema]). */
        const val VERSION = TelemetrySchema.VERSION
        /** Format of rides.start_place/end_place: 0 = 2.0 "Area, City"; 1 = 2.1 "Street, Area" ([RideMath.placeLabel]). */
        const val PLACES_VERSION = 1
        const val READINGS_DAYS = 30L
        const val RIDES_DAYS = 365L
        private const val DAY_MS = 86_400_000L
        private const val RIDE_COLUMNS = "id,started,ended,start_lat,start_lng,end_lat,end_lng,start_place,end_place," +
            "distance_m,duration_s,moving_s,peak_kmh,avg_kmh,soc_start,soc_end"

        /** Demo mode's history file (F-DEMO): same schema, separate file, deleted when the demo ends. */
        const val DEMO_NAME = "ruta_demo.db"

        @Volatile private var instance: TelemetryStore? = null

        /** Process-wide store shared by the UI and RideService. Do not rely on close() for it (no-op). */
        fun shared(context: Context): TelemetryStore = instance ?: synchronized(this) {
            instance ?: TelemetryStore(context.applicationContext).also { instance = it }
        }

        /** A new handle on the demo history file (empty until [seedDemo]); [retire] it before [deleteDemo]. */
        fun demo(context: Context): TelemetryStore = TelemetryStore(context.applicationContext ?: context, DEMO_NAME)

        /** Deletes the demo history file (and its journal files); true when one existed. Disk I/O. */
        fun deleteDemo(context: Context): Boolean = (context.applicationContext ?: context).deleteDatabase(DEMO_NAME)
    }
}
