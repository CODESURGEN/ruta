package dev.codesurgen.ruta

/*
 * TelemetryStore's schema and history rules (MULTIBRAND-PLAN §3.9, critic note 12). Pure Kotlin, so
 * the DDL, the v8 migration, the per-scooter query rule, the brand filter for data fixes and the CSV
 * brand columns are host-tested (tests/TelemetrySchemaTest.kt runs the SQL in sqlite3 when it is
 * installed). TelemetryStore.kt (Android SQLite) only executes these strings.
 *
 * v8 is additive: three nullable `scooter` columns (the scooter's Bluetooth address), a `vehicles`
 * table (address → brand, model) and indexes. No existing value is rewritten and nothing is
 * backfilled, so the upgrade never reads the saved scooters (no ordering with Scooters.migrateFrom20).
 *
 * Query rule for legacy rows (scooter IS NULL: written before v8, or with no scooter saved at all):
 * every one of them came from a Hero Vida, the only brand before v8, but a rider may have had more
 * than one. They belong to exactly one scooter, [legacyOwner] (the first Hero Vida in save order), so
 * no total counts them twice; they never show under another brand. [HistoryScope.All] reads every row.
 */

/** A scooter as history knows it: its normalized Bluetooth address, brand and (when known) model. */
data class ScooterRef(val mac: String, val brand: Brand, val model: String? = null)

/** Which rows a history query reads. */
sealed interface HistoryScope {
    /** Every row: the behaviour before v8, and still what every screen reads in P0. */
    data object All : HistoryScope
    /** One scooter's rows, plus the legacy (unstamped) rows when it [ownsLegacy]. Build with [TelemetrySchema.scope]. */
    data class Scooter(val ref: ScooterRef, val ownsLegacy: Boolean) : HistoryScope
}

/** A SQL condition with its bound arguments, in order. */
data class SqlWhere(val sql: String, val args: List<String>)

/** One `vehicles` row as stored (brand id kept raw, so an unknown future id exports as written). */
data class VehicleRow(val mac: String, val brandId: String, val model: String?)

object TelemetrySchema {
    const val VERSION = 8
    /** The column that stamps a row with its scooter (Bluetooth address); NULL = legacy. */
    const val SCOOTER = "scooter"
    /** Tables whose rows carry [SCOOTER]. ride_points belong to a ride and inherit its scooter. */
    val STAMPED_TABLES = listOf("readings", "rides", "charge_sessions")

    // ------------------------------------------------------------------ DDL (moved unchanged from TelemetryStore)

    /** v1 readings table; the first statements of a fresh database. */
    val CREATE_READINGS = listOf(
        "CREATE TABLE readings (id INTEGER PRIMARY KEY, session TEXT NOT NULL, time INTEGER NOT NULL, pack INTEGER NOT NULL, metric TEXT NOT NULL, value REAL NOT NULL)",
        "CREATE INDEX readings_time ON readings(time)"
    )

    /** v5: rides, ride points and charging sessions (idempotent). */
    val CREATE_V5 = listOf(
        "CREATE INDEX IF NOT EXISTS readings_series ON readings(pack, metric, time)",
        // finished = 0 while recording; an unfinished ride left by a killed process is recovered from its points.
        "CREATE TABLE IF NOT EXISTS rides (id INTEGER PRIMARY KEY, started INTEGER NOT NULL, ended INTEGER NOT NULL, " +
            "start_lat REAL NOT NULL DEFAULT 0, start_lng REAL NOT NULL DEFAULT 0, end_lat REAL NOT NULL DEFAULT 0, end_lng REAL NOT NULL DEFAULT 0, " +
            "start_place TEXT, end_place TEXT, distance_m REAL NOT NULL DEFAULT 0, duration_s INTEGER NOT NULL DEFAULT 0, " +
            "moving_s INTEGER NOT NULL DEFAULT 0, peak_kmh REAL NOT NULL DEFAULT 0, avg_kmh REAL NOT NULL DEFAULT 0, " +
            "soc_start REAL, soc_end REAL, finished INTEGER NOT NULL DEFAULT 0)",
        "CREATE INDEX IF NOT EXISTS rides_started ON rides(started)",
        "CREATE TABLE IF NOT EXISTS ride_points (ride INTEGER NOT NULL, time INTEGER NOT NULL, lat REAL NOT NULL, lng REAL NOT NULL, " +
            "speed REAL NOT NULL, distance REAL NOT NULL, accuracy REAL NOT NULL)",
        "CREATE INDEX IF NOT EXISTS ride_points_ride ON ride_points(ride, time)",
        "CREATE TABLE IF NOT EXISTS charge_sessions (id INTEGER PRIMARY KEY, started INTEGER NOT NULL UNIQUE, ended INTEGER NOT NULL, " +
            "soc_start REAL NOT NULL, soc_end REAL NOT NULL)"
    )

    /** v6: rides.places_v, the format of the stored place names. */
    const val ADD_PLACES_VERSION = "ALTER TABLE rides ADD COLUMN places_v INTEGER NOT NULL DEFAULT 0"

    /**
     * v8 (multi-brand), additive only. ADD COLUMN with no default leaves every existing row NULL
     * (legacy) without rewriting the table. Runs last on upgrade, after the v2-v7 Hero data fixes,
     * which therefore only ever see legacy (Hero) rows.
     */
    val V8: List<String> = STAMPED_TABLES.map { "ALTER TABLE $it ADD COLUMN $SCOOTER TEXT" } + listOf(
        "CREATE TABLE IF NOT EXISTS vehicles (mac TEXT PRIMARY KEY, brand TEXT NOT NULL, model TEXT, first_seen INTEGER NOT NULL)",
        "CREATE INDEX IF NOT EXISTS readings_scooter ON readings($SCOOTER, pack, metric, time)",
        "CREATE INDEX IF NOT EXISTS rides_scooter ON rides($SCOOTER, started)",
        "CREATE INDEX IF NOT EXISTS charge_sessions_scooter ON charge_sessions($SCOOTER, started)"
    )

    /** A fresh database at [VERSION], in the same column order an upgraded one ends up with. */
    val CREATE: List<String> = CREATE_READINGS + CREATE_V5 + ADD_PLACES_VERSION + V8

    /** The schema statements of the v8 step for a database at [oldVersion] (≥ 2); empty when it has them. */
    fun upgradeToV8(oldVersion: Int): List<String> = if (oldVersion < 8) V8 else emptyList()

    // ------------------------------------------------------------------ query rule

    /** The scooter that owns the legacy rows: the first Hero Vida in save order; null when none is saved. */
    fun legacyOwner(saved: List<ScooterRef>): String? = saved.firstOrNull { it.brand == Brand.HERO_VIDA }?.mac

    /** [ref]'s history, given every saved scooter in save order ([saved]; [ref] need not be in it). */
    fun scope(ref: ScooterRef, saved: List<ScooterRef>): HistoryScope =
        HistoryScope.Scooter(ref, ownsLegacy = ref.brand == Brand.HERO_VIDA && legacyOwner(saved) == ref.mac)

    /** [scope] as a condition on [column] (qualify it in joins); null for [HistoryScope.All]. */
    fun where(scope: HistoryScope, column: String = SCOOTER): SqlWhere? = when (scope) {
        HistoryScope.All -> null
        is HistoryScope.Scooter ->
            if (scope.ownsLegacy) SqlWhere("($column = ? OR $column IS NULL)", listOf(scope.ref.mac))
            else SqlWhere("$column = ?", listOf(scope.ref.mac))
    }

    /** " AND <condition>" for a query that already has a WHERE; "" for [HistoryScope.All] (SQL unchanged). */
    fun and(scope: HistoryScope, column: String = SCOOTER): String = where(scope, column)?.let { " AND ${it.sql}" }.orEmpty()

    /** [args] followed by [scope]'s arguments, matching [and]. */
    fun args(scope: HistoryScope, vararg args: String): Array<String> = (args.toList() + where(scope)?.args.orEmpty()).toTypedArray()

    /** What [where] selects, for one row stamped [scooter] (the rule the SQL implements; tests compare both). */
    fun includes(scope: HistoryScope, scooter: String?): Boolean = when (scope) {
        HistoryScope.All -> true
        is HistoryScope.Scooter -> scooter == scope.ref.mac || (scooter == null && scope.ownsLegacy)
    }

    // ------------------------------------------------------------------ data fixes

    /**
     * Rows a Hero Vida data fix (HistoryCleaner-style rules, or any later migration that changes
     * stored values) may touch: legacy rows and rows of scooters recorded as Hero Vida. Every such
     * migration after v8 must AND this in, so it never touches another brand's history.
     */
    val HERO_ROWS = "($SCOOTER IS NULL OR $SCOOTER IN (SELECT mac FROM vehicles WHERE brand = '${Brand.HERO_VIDA.id}'))"

    /** [HERO_ROWS] for one row, given the `vehicles` table (the rule the SQL implements). */
    fun isHeroRow(scooter: String?, vehicles: Map<String, VehicleRow>): Boolean =
        scooter == null || vehicles[scooter]?.brandId == Brand.HERO_VIDA.id

    // ------------------------------------------------------------------ CSV export

    /** Columns appended to every CSV section (after the existing ones, which stay as they were). */
    val CSV_COLUMNS = listOf("scooter", "brand", "model")

    /**
     * [CSV_COLUMNS] values for a row stamped [scooter]: its address, the brand id ("hero_vida" for
     * legacy rows, by the rule above; empty when the address has no vehicles row) and the model.
     */
    fun csvValues(scooter: String?, vehicles: Map<String, VehicleRow>): List<String> {
        if (scooter == null) return listOf("", Brand.HERO_VIDA.id, "")
        val vehicle = vehicles[scooter]
        return listOf(scooter, vehicle?.brandId.orEmpty(), vehicle?.model.orEmpty())
    }
}
