package dev.codesurgen.ruta

import java.io.File
import java.nio.file.Files

// Synthetic identifiers only (open-source rule).
private const val HERO_A = "00:11:22:33:44:55"
private const val HERO_B = "00:11:22:33:44:66"
private const val IQUBE = "00:11:22:33:44:77"
private val A = ScooterRef(HERO_A, Brand.HERO_VIDA)
private val B = ScooterRef(HERO_B, Brand.HERO_VIDA)
private val Q = ScooterRef(IQUBE, Brand.TVS_IQUBE, "TESTMODEL")
private val SAVED = listOf(A, B, Q)
private val VEHICLES = SAVED.associate { it.mac to VehicleRow(it.mac, it.brand.id, it.model) }

fun main() {
    ddl()
    legacyOwner()
    queryRule()
    heroRows()
    csvColumns()
    rangeDefaults()
    sqlite()
    println("TelemetrySchemaTest: all checks passed")
}

/** v8 is additive, runs once, and a fresh database gets the same statements in upgrade order. */
private fun ddl() {
    check(TelemetrySchema.VERSION == 8)
    check(TelemetrySchema.CREATE == TelemetrySchema.CREATE_READINGS + TelemetrySchema.CREATE_V5 + TelemetrySchema.ADD_PLACES_VERSION + TelemetrySchema.V8)
    check(TelemetrySchema.upgradeToV8(7) == TelemetrySchema.V8 && TelemetrySchema.upgradeToV8(2) == TelemetrySchema.V8)
    check(TelemetrySchema.upgradeToV8(8).isEmpty() && TelemetrySchema.upgradeToV8(9).isEmpty())
    for (sql in TelemetrySchema.V8) {
        val upper = sql.uppercase()
        check(upper.startsWith("ALTER TABLE ") && " ADD COLUMN " in upper || upper.startsWith("CREATE TABLE IF NOT EXISTS ") ||
            upper.startsWith("CREATE INDEX IF NOT EXISTS ")) { "not additive: $sql" }
        for (word in listOf("UPDATE ", "DELETE ", "DROP ", "INSERT ", "REPLACE ", " DEFAULT ")) check(word !in upper) { "v8 rewrites values: $sql" }
    }
    // Every stamped table gets the column (ride_points inherit it through their ride).
    for (table in TelemetrySchema.STAMPED_TABLES) check(TelemetrySchema.V8.any { it == "ALTER TABLE $table ADD COLUMN scooter TEXT" }) { table }
    check("ride_points" !in TelemetrySchema.STAMPED_TABLES)
}

/** Critic note 12: legacy rows belong to exactly one scooter, a Hero Vida, the first one saved. */
private fun legacyOwner() {
    check(TelemetrySchema.legacyOwner(SAVED) == HERO_A)
    check(TelemetrySchema.legacyOwner(listOf(Q, B, A)) == HERO_B)
    check(TelemetrySchema.legacyOwner(listOf(Q)) == null && TelemetrySchema.legacyOwner(emptyList()) == null)
    val owners = SAVED.filter { (TelemetrySchema.scope(it, SAVED) as HistoryScope.Scooter).ownsLegacy }
    check(owners == listOf(A)) { "legacy owners $owners" }
    // An iQube never owns legacy rows, even alone; nor does a scooter that is not saved.
    check(!(TelemetrySchema.scope(Q, listOf(Q)) as HistoryScope.Scooter).ownsLegacy)
    check(!(TelemetrySchema.scope(A, emptyList()) as HistoryScope.Scooter).ownsLegacy)
    check((TelemetrySchema.scope(A, listOf(A)) as HistoryScope.Scooter).ownsLegacy)
}

private fun queryRule() {
    // All: no condition, so every existing query is byte-for-byte what it was.
    check(TelemetrySchema.where(HistoryScope.All) == null && TelemetrySchema.and(HistoryScope.All) == "")
    check(TelemetrySchema.args(HistoryScope.All, "1", "x").toList() == listOf("1", "x"))
    val a = TelemetrySchema.scope(A, SAVED)
    val b = TelemetrySchema.scope(B, SAVED)
    val q = TelemetrySchema.scope(Q, SAVED)
    check(TelemetrySchema.where(a) == SqlWhere("(scooter = ? OR scooter IS NULL)", listOf(HERO_A)))
    check(TelemetrySchema.where(b) == SqlWhere("scooter = ?", listOf(HERO_B)))
    check(TelemetrySchema.where(q) == SqlWhere("scooter = ?", listOf(IQUBE)))
    check(TelemetrySchema.where(a, "r.scooter")!!.sql == "(r.scooter = ? OR r.scooter IS NULL)")
    check(TelemetrySchema.and(q) == " AND scooter = ?" && TelemetrySchema.args(q, "0").toList() == listOf("0", IQUBE))
    // Each row shows under exactly one saved scooter, so per-scooter totals add up to the whole.
    for (stamp in listOf(null, HERO_A, HERO_B, IQUBE)) {
        check(listOf(a, b, q).count { TelemetrySchema.includes(it, stamp) } == 1) { "row $stamp" }
        check(TelemetrySchema.includes(HistoryScope.All, stamp))
    }
    check(!TelemetrySchema.includes(q, null)) // Legacy (Hero) history never shows on an iQube.
}

private fun heroRows() {
    check(TelemetrySchema.HERO_ROWS == "(scooter IS NULL OR scooter IN (SELECT mac FROM vehicles WHERE brand = 'hero_vida'))")
    check(TelemetrySchema.isHeroRow(null, VEHICLES) && TelemetrySchema.isHeroRow(HERO_A, VEHICLES) && TelemetrySchema.isHeroRow(HERO_B, VEHICLES))
    check(!TelemetrySchema.isHeroRow(IQUBE, VEHICLES))
    check(!TelemetrySchema.isHeroRow("00:11:22:33:44:88", VEHICLES)) // Unknown address: not provably Hero, left alone.
}

private fun csvColumns() {
    check(TelemetrySchema.CSV_COLUMNS == listOf("scooter", "brand", "model"))
    check(TelemetrySchema.csvValues(null, VEHICLES) == listOf("", "hero_vida", ""))
    check(TelemetrySchema.csvValues(HERO_A, VEHICLES) == listOf(HERO_A, "hero_vida", ""))
    check(TelemetrySchema.csvValues(IQUBE, VEHICLES) == listOf(IQUBE, "tvs_iqube", "TESTMODEL"))
    check(TelemetrySchema.csvValues("00:11:22:33:44:88", VEHICLES) == listOf("00:11:22:33:44:88", "", ""))
}

/** Range defaults come from the brand profile; Hero Vida's are exactly the old constants. */
private fun rangeDefaults() {
    check(RangeEfficiency.defaultFor(HeroVidaProfile) == RangeEfficiency.DEFAULT)
    check(HeroVidaProfile.defaultKmPerPercent == RangeModel.DEFAULT_KM_PER_PERCENT)
    check(HeroVidaProfile.kmPerPercentRange == RangeModel.MIN_KM_PER_PERCENT..RangeModel.MAX_KM_PER_PERCENT)
    for (k in listOf(-1.0, 0.0, 0.5, 0.7, 1.0, 1.12, 1.6, 2.0, Double.NaN, Double.POSITIVE_INFINITY))
        check(RangeModel.clampKmPerPercent(k) == RangeModel.clampKmPerPercent(k, HeroVidaProfile)) { "clamp $k" }
    fun ride(start: Long, km: Double, used: Double) =
        Ride(start, start, start + 600_000, 0.0, 0.0, 0.0, 0.0, null, null, km * 1000, 600, 600, 40.0, 30.0, 80.0, 80.0 - used)
    val rides = listOf(ride(1, 10.0, 8.0), ride(2, 2.0, 5.0), ride(3, 30.0, 20.0), ride(4, 12.0, 6.0))
    check(RangeModel.efficiency(rides) == RangeModel.efficiency(rides, HeroVidaProfile))
    check(RangeModel.efficiency(emptyList(), HeroVidaProfile) == RangeEfficiency.DEFAULT)
    for (profile in listOf(HeroVidaProfile, IqubeProfile)) {
        val default = RangeEfficiency.defaultFor(profile)
        check(!default.learned && default.kmPerPercent == profile.defaultKmPerPercent)
        check(RangeModel.efficiency(emptyList(), profile) == default)
        check(profile.defaultKmPerPercent in profile.kmPerPercentRange)
    }
}

// ---------------------------------------------------------------------- sqlite3 (end to end)

/**
 * Runs the real SQL in sqlite3 (when installed): a v7 database with legacy rows is upgraded, every
 * old value survives, the result matches a fresh v8 database, and the query rule and HERO_ROWS select
 * what the pure rules above say.
 */
private fun sqlite() {
    val sqlite = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "sqlite3") }.firstOrNull { it.canExecute() }
    if (sqlite == null) { println("TelemetrySchemaTest: SKIP sqlite3 checks (sqlite3 not on PATH)"); return }
    val dir = Files.createTempDirectory("ruta-schema").toFile()
    try {
        val old = Db(sqlite, File(dir, "v7.db"))
        // v7 as TelemetryStore built it: onCreate before v8 (readings, v5 tables, places_v).
        old.exec((TelemetrySchema.CREATE_READINGS + TelemetrySchema.CREATE_V5 + TelemetrySchema.ADD_PLACES_VERSION).map { "$it;" } +
            "PRAGMA user_version = 7;" +
            "INSERT INTO readings (session,time,pack,metric,value) VALUES ('s1',1000,0,'SOC',57.81),('s1',1000,1,'TEMPERATURE',29.3),('s2',2000,2,'HEALTH',97.5);" +
            "INSERT INTO rides (id,started,ended,start_place,distance_m,soc_start,soc_end,finished,places_v) VALUES (1,1000,2000,'Street, Area',4200.5,80,74,1,1),(2,3000,3000,NULL,0,NULL,NULL,0,0);" +
            "INSERT INTO ride_points VALUES (1,1500,17.4,78.3,31.5,120.25,4.0);" +
            "INSERT INTO charge_sessions (id,started,ended,soc_start,soc_end) VALUES (1,5000,9000,20,80);")
        val before = STAMPED_AND_POINTS.associateWith { old.query("SELECT * FROM $it ORDER BY rowid") }

        // onUpgrade(7 → 8), in one transaction like SQLiteOpenHelper.
        old.exec(listOf("BEGIN;") + TelemetrySchema.upgradeToV8(7).map { "$it;" } + "PRAGMA user_version = 8;" + "COMMIT;")
        for (table in STAMPED_AND_POINTS) {
            val columns = before.getValue(table).firstOrNull()?.size ?: 0
            val after = old.query("SELECT * FROM $table ORDER BY rowid")
            check(after.map { it.take(columns) } == before.getValue(table)) { "$table: v8 changed existing values" }
            if (table in TelemetrySchema.STAMPED_TABLES) check(after.all { it.size == columns + 1 && it.last() == "<null>" }) { "$table: legacy rows not NULL" }
        }

        // A fresh v8 database has exactly the upgraded schema (tables, column order, indexes).
        val fresh = Db(sqlite, File(dir, "v8.db"))
        fresh.exec(TelemetrySchema.CREATE.map { "$it;" })
        val schema = "SELECT type,name,tbl_name,sql FROM sqlite_master ORDER BY type,name"
        check(fresh.query(schema) == old.query(schema)) { "fresh v8 schema differs from the upgraded one" }
        for (table in STAMPED_AND_POINTS + "vehicles") check(fresh.query("PRAGMA table_info($table)") == old.query("PRAGMA table_info($table)")) { table }

        // New rows, stamped like TelemetryStore's writers do (vehicles row first, then the row).
        old.exec(SAVED.map { "INSERT OR IGNORE INTO vehicles (mac,brand,model,first_seen) VALUES ('${it.mac}','${it.brand.id}',${it.model?.let { m -> "'$m'" } ?: "NULL"},10000);" } +
            listOf(HERO_A, HERO_B, IQUBE).mapIndexed { i, mac ->
                "INSERT INTO readings (session,time,pack,metric,value,scooter) VALUES ('n$i',${20000 + i},0,'SOC',${50 + i},'$mac');" +
                    "INSERT INTO rides (started,ended,distance_m,finished,places_v,scooter) VALUES (${20000 + i},${21000 + i},1000,1,1,'$mac');" +
                    "INSERT INTO charge_sessions (started,ended,soc_start,soc_end,scooter) VALUES (${30000 + i},${31000 + i},10,20,'$mac');"
            })
        for (table in TelemetrySchema.STAMPED_TABLES) {
            val rows = old.query("SELECT rowid,scooter FROM $table ORDER BY rowid").map { it[0] to it[1].takeUnless { s -> s == "<null>" } }
            check(rows.size >= 4)
            val counted = mutableMapOf<String, Int>()
            for (ref in SAVED) {
                val scope = TelemetrySchema.scope(ref, SAVED)
                val where = TelemetrySchema.where(scope)!!
                val selected = old.query("SELECT rowid FROM $table WHERE 1=1 AND ${bind(where.sql, where.args)} ORDER BY rowid").map { it[0] }
                check(selected == rows.filter { TelemetrySchema.includes(scope, it.second) }.map { it.first }) { "$table ${ref.mac}: SQL and rule differ" }
                selected.forEach { counted.merge(it, 1, Int::plus) }
            }
            check(counted.keys == rows.map { it.first }.toSet() && counted.values.all { it == 1 }) { "$table: a row shows under ${counted.values} scooters" }
            val hero = old.query("SELECT rowid FROM $table WHERE ${TelemetrySchema.HERO_ROWS} ORDER BY rowid").map { it[0] }
            check(hero == rows.filter { TelemetrySchema.isHeroRow(it.second, VEHICLES) }.map { it.first }) { "$table: HERO_ROWS" }
        }
        // A Hero data fix carrying HERO_ROWS never touches iQube history.
        old.exec("DELETE FROM readings WHERE metric='SOC' AND time >= 20000 AND ${TelemetrySchema.HERO_ROWS};")
        check(old.query("SELECT scooter FROM readings WHERE time >= 20000") == listOf(listOf(IQUBE)))
        // The legacy rows are still all there and still legacy.
        check(old.query("SELECT COUNT(*) FROM readings WHERE scooter IS NULL") == listOf(listOf("3")))
    } finally {
        dir.deleteRecursively()
    }
}

private val STAMPED_AND_POINTS = TelemetrySchema.STAMPED_TABLES + "ride_points"

/** Inlines [args] for sqlite3's command line (test data only: addresses with no quotes). */
private fun bind(sql: String, args: List<String>): String {
    val rest = args.iterator()
    val out = buildString { for (c in sql) if (c == '?') append("'").append(rest.next().also { check('\'' !in it) }).append("'") else append(c) }
    check(!rest.hasNext())
    return out
}

private class Db(private val sqlite: File, private val file: File) {
    fun exec(statements: List<String>) { run(statements.joinToString("\n")) }
    fun exec(sql: String) { run(sql) }

    /** Rows as text; NULL as "<null>". */
    fun query(sql: String): List<List<String>> =
        run(".nullvalue <null>\n.separator \"\\t\"\n$sql;").lines().filter { it.isNotEmpty() }.map { it.split('\t') }

    private fun run(input: String): String {
        val process = ProcessBuilder(sqlite.path, "-batch", "-bail", file.path).redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write(input) }
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0 && "Error" !in output) { "sqlite3 failed: $output\n--- input:\n$input" }
        return output
    }
}
