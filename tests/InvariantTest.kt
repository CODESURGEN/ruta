package dev.codesurgen.ruta

import java.io.File

/*
 * Safety invariants (MULTIBRAND-PLAN §3.8), checked over the app's own sources and the profiles:
 * - Hero AES service two (command service, characteristics 0x0201-0x0203) is named only inside the
 *   Hero driver (TcuProtocol.kt, ScooterConnection.kt), which has no way to write it.
 * - Vehicle-control and other never-send DataIds can never be encoded for any brand.
 * - iQube code never names a Hero UUID; no multi-brand file uses the network or reflection.
 * - iQube writes: only the on-radio allowlist reaches GATT, through one checked write path; the
 *   never-send DataIds are unreachable from the iQube sources.
 * - The model files stay pure (host-testable), the permission set and load-bearing IDs stay put.
 * - The exported activity's QA extras (demo, sim, sim_*) are dropped unless the rider turned on
 *   More › Diagnostics › Developer › Allow test intents; no intent can turn that on.
 * - Clean room (spec §0): no vendor-app-derived frame bytes (H1 hello, C6-C8) in the app's sources.
 */

private val HERO_DRIVER = setOf("TcuProtocol.kt", "ScooterConnection.kt")
private val MULTI_BRAND_FILES = listOf("Vehicle.kt", "Brands.kt", "CallState.kt", "CapsUi.kt", "GattTransport.kt", "AndroidGattTransport.kt", "HeroVidaAdapter.kt", "IqubeCodec.kt", "IqubeAdapter.kt", "SimTransport.kt", "SimIqube.kt")
private val PURE_FILES = listOf("Vehicle.kt", "Brands.kt", "CallState.kt", "CapsUi.kt", "GattTransport.kt", "IqubeCodec.kt", "IqubeAdapter.kt", "SimTransport.kt", "SimIqube.kt")

fun main() {
    val root = repoRoot()
    val sources = root.listFiles { f -> f.isFile && f.name.endsWith(".kt") }!!.sortedBy { it.name }
    check(sources.any { it.name == "ScooterConnection.kt" })
    serviceTwoStaysInHeroDriver(sources)
    heroDriverWritesOnlyAllowlisted(root)
    heroPolicy()
    neverSendDataIds()
    iqubeFiles(sources)
    iqubeWritePath(root)
    noNetworkOrReflection(sources)
    pureModel(root)
    permissions(root)
    loadBearingIds(root)
    heroAdapterDrivesOnlyHero(root)
    simulatorOnlyByIntent(root, sources)
    testIntentsGated(root, sources)
    simulatorEndRestores(root)
    scooterSwitchKeepsNewLink(root, sources)
    vendorFramesOnlyInTests(root, sources)
    println("InvariantTest: all checks passed")
}

private fun repoRoot(): File {
    var dir: File? = File(System.getProperty("user.dir")).absoluteFile
    while (dir != null) {
        if (File(dir, "test.sh").isFile && File(dir, "TcuProtocol.kt").isFile) return dir
        dir = dir.parentFile
    }
    error("InvariantTest: run it from the repository (bash test.sh)")
}

private val SERVICE_TWO = listOf(
    Regex("COMMAND_SERVICE"),
    Regex("02ce005e", RegexOption.IGNORE_CASE),
    Regex("""0x0?20[123]\b""", RegexOption.IGNORE_CASE),
    Regex("""uuid16\(\s*(?:0x0?20[123]|51[345])\s*\)""", RegexOption.IGNORE_CASE),
    Regex("""0000020[123]-0000-1000""", RegexOption.IGNORE_CASE)
)

private fun serviceTwoStaysInHeroDriver(sources: List<File>) {
    for (file in sources) {
        if (file.name in HERO_DRIVER) continue
        file.readLines().forEachIndexed { index, line ->
            for (pattern in SERVICE_TWO) check(!pattern.containsMatchIn(line)) { "${file.name}:${index + 1} names Hero service two: ${line.trim()}" }
        }
    }
    // Inside the driver: Tcu defines no 0x0201-0x0203 characteristic and the connection builds no UUIDs of its own.
    val tcu = sources.first { it.name == "TcuProtocol.kt" }.readText()
    check(!Regex("""0x0?20[123]\b""", RegexOption.IGNORE_CASE).containsMatchIn(tcu)) { "TcuProtocol.kt defines a service-two characteristic" }
    check(!Regex("""0000020[123]-""").containsMatchIn(tcu))
    val connection = sources.first { it.name == "ScooterConnection.kt" }.readText()
    check("uuid16(" !in connection && "UUID.fromString(" !in connection) { "ScooterConnection.kt must only address Tcu constants" }
}

/** Every write in ScooterConnection goes through its two helpers to an allowlisted Tcu characteristic. */
private fun heroDriverWritesOnlyAllowlisted(root: File) {
    val text = File(root, "ScooterConnection.kt").readText()
    val allowed = mapOf(
        "OS_INFO" to Tcu.OS_INFO, "PHONE_HEARTBEAT" to Tcu.PHONE_HEARTBEAT, "STATS_REQUEST" to Tcu.STATS_REQUEST,
        "PHONE_STATE" to Tcu.PHONE_STATE, "CALLER_INFO" to Tcu.CALLER_INFO, "NAV_INFO" to Tcu.NAV_INFO,
        "MUSIC_INFO" to Tcu.MUSIC_INFO, "MUSIC_META" to Tcu.MUSIC_META
    )
    check(allowed.values.toSet() == HeroVidaProfile.WRITABLE) { "Hero WritePolicy and this list differ" }
    val calls = Regex("""(?<![\w.])(fun\s+)?write\(([^,)]*)""").findAll(text).toList()
    check(calls.isNotEmpty())
    var declarations = 0
    for (call in calls) {
        if (call.groupValues[1].isNotEmpty()) { declarations++; continue }
        val target = Regex("""^Tcu\.([A-Z_]+)$""").find(call.groupValues[2].trim())?.groupValues?.get(1)
        check(target != null && target in allowed) { "ScooterConnection writes to '${call.groupValues[2].trim()}'" }
    }
    check(declarations == 1) { "one write helper expected, found $declarations" }
    // The only radio writes: the helper's two API-level branches and the notify helper's CCCD.
    check(Regex("""\.writeCharacteristic\(""").findAll(text).count() == 2) { "a write path bypasses the write helper" }
    check(Regex("""\.writeDescriptor\(""").findAll(text).count() == 2) { "a descriptor write bypasses the notify helper" }
    check("getDescriptor(Tcu.CCCD)" in text)
}

private fun heroPolicy() {
    val bytes = byteArrayOf(1, 2, 3)
    for (code in 0x0201..0x0203) {
        val uuid = Tcu.uuid16(code)
        check(uuid !in HeroVidaProfile.WRITABLE && !HeroVidaProfile.writes.allows(uuid, bytes)) { "0x%04X writable".format(code) }
        check(runCatching { HeroVidaProfile.writes.checked(OutFrame(uuid, bytes)) }.isFailure)
    }
    check(!HeroVidaProfile.writes.allows(Tcu.COMMAND_SERVICE, bytes))
    for (uuid in HeroVidaProfile.WRITABLE) check(HeroVidaProfile.writes.checked(OutFrame(uuid, bytes)).characteristic == uuid)
    // Reads and subscriptions are never writes.
    for (uuid in listOf(Tcu.TCU_INFO, Tcu.TCU_HEARTBEAT, Tcu.VEHICLE_STATE, Tcu.STATS_UPDATE, Tcu.ICBT_CONTROL, Tcu.CCCD)) {
        check(!HeroVidaProfile.writes.allows(uuid, bytes))
    }
}

/** Spec N1-N6 (vehicle control 0xF1, accessory control 0x57, …) are never encodable, for any brand. */
private fun neverSendDataIds() {
    check(IqubeProfile.NEVER_SEND_DATA_IDS == setOf(0xF1, 0x57, 0x12, 0x80, 0x81, 0x52))
    val characteristics = listOf(IqubeProfile.WRITE, IqubeProfile.NOTIFY, IqubeProfile.SERVICE) + HeroVidaProfile.WRITABLE
    for (profile in BrandRegistry.profiles(experimentalOn = true)) for (id in IqubeProfile.NEVER_SEND_DATA_IDS) {
        for (start in listOf(0x5A, 0x5B)) for (uuid in characteristics) {
            val frame = ByteArray(20) { 0xEB.toByte() }.also { it[0] = start.toByte(); it[1] = id.toByte(); it[19] = 0xFF.toByte() }
            if (profile === HeroVidaProfile && uuid in HeroVidaProfile.WRITABLE) continue // Hero frames have no DataId.
            check(!profile.writes.allows(uuid, frame)) { "${profile.brand}: DataId 0x%02X encodable on $uuid".format(id) }
            check(runCatching { profile.writes.checked(OutFrame(uuid, frame)) }.isFailure)
        }
    }
    // P1/P2: exactly the spec §10 kinds that may reach the radio (W2-W5); W1 and W6-W8 wait for their
    // vendor-app-derived rows to be verified (spec §0); everything else is denied (N12).
    val onRadio = setOf(0x5B to 0x4A, 0x5B to 0x43, 0x5B to 0x53, 0x5B to 0x63)
    for (start in 0..255) for (id in 0..255) {
        val frame = ByteArray(20).also { it[0] = start.toByte(); it[1] = id.toByte(); it[19] = 0xFF.toByte() }
        val allowed = IqubeProfile.writes.allows(IqubeProfile.WRITE, frame)
        check(allowed == ((start to id) in onRadio)) { "iQube frame %02X %02X allowed=$allowed".format(start, id) }
    }
    check(!IqubeProfile.writes.allows(IqubeProfile.WRITE, ByteArray(0)))
    // The codec's one gate refuses N1-N11 whatever the start byte.
    for (id in IqubeCodec.NEVER_SEND) for (start in 0..255) check(runCatching { IqubeCodec.gate(start, id, ByteArray(0)) }.isFailure)
    check(IqubeCodec.NEVER_SEND.containsAll(IqubeProfile.NEVER_SEND_DATA_IDS))
}

/** Spec §1: iQube code never names a Hero UUID. */
private fun iqubeFiles(sources: List<File>) {
    val hero = listOf("Tcu.", "uuid16(", "1e5af1a3", "02ce005e", "76f2f660", "NavTurn", "HeroVida")
    for (file in sources.filter { it.name.startsWith("Iqube") }) {
        val text = file.readText()
        for (token in hero) check(token !in text) { "${file.name} mentions Hero's $token" }
    }
}

/**
 * Iqube*.kt: frames are built only through IqubeCodec.gate (via its per-kind encoders), the adapter
 * has one radio write and it carries only frames that passed IqubeProfile.writes.checked(); no
 * never-send DataId literal appears outside the deny lists; no MTU request (S7) and no bonding (S1).
 */
private fun iqubeWritePath(root: File) {
    val codec = File(root, "IqubeCodec.kt").readText()
    val adapter = File(root, "IqubeAdapter.kt").readText()
    check(Regex("""\bgate\(""").findAll(codec).count() == 2) { "IqubeCodec: gate must be declared once and called only by build()" }
    check("private fun build(kind: IqubeKind, plain: ByteArray): ByteArray = gate(kind.start, kind.dataId, plain)" in codec)
    check(!Regex("""\bgate\(""").containsMatchIn(adapter)) { "IqubeAdapter must use the per-kind encoders" }
    val writes = Regex("""\.write\(([^)]*)\)""").findAll(adapter).map { it.groupValues[1] }.toList()
    check(writes == listOf("IqubeProfile.SERVICE, IqubeProfile.WRITE, next.bytes")) { "IqubeAdapter writes: $writes" }
    val pending = Regex("""(class\s+)?Pending\(([^,)]*)""").findAll(adapter).filter { it.groupValues[1].isEmpty() }.map { it.groupValues[2].trim() }.toList()
    check(pending.isNotEmpty() && pending.all { it == "checked" }) { "IqubeAdapter queues unchecked frames: $pending" }
    check("profile.writes.checked(OutFrame(IqubeProfile.WRITE, frame)).bytes" in adapter)
    for (token in listOf("requestMtu(", "createBond", "setPin(", "PinResponder")) check(token !in adapter && token !in codec) { "iQube uses $token" }
    val never = Regex("""\b0x(F1|57|12|80|81|52|5D|4C|50|60|61|62|65|6B)\b""", RegexOption.IGNORE_CASE)
    for ((name, text) in listOf("IqubeCodec.kt" to codec, "IqubeAdapter.kt" to adapter)) {
        text.lines().forEachIndexed { index, line ->
            if (never.containsMatchIn(line)) check("NEVER_SEND" in line) { "$name:${index + 1} names a never-send DataId: ${line.trim()}" }
        }
    }
    // The adapter refuses another brand's saved scooter before anything reaches the radio.
    val connect = adapter.substringAfter("override fun connect(").substringBefore("override fun disconnect")
    check(connect.indexOf("if (brand != null && !adapterDrives(profile, brand))") in 0 until connect.indexOf("open(mac)")) { "IqubeAdapter.connect must refuse other brands first" }
}

private fun noNetworkOrReflection(sources: List<File>) {
    val network = listOf("HttpURLConnection", "URL(", "Socket", "java.net.", "okhttp")
    for (file in sources.filter { it.name in MULTI_BRAND_FILES || it.name.startsWith("Iqube") }) {
        val text = file.readText()
        for (token in network) check(token !in text) { "${file.name} uses the network ($token)" }
    }
    val reflection = listOf("java.lang.reflect", "kotlin.reflect", "Class.forName", "getDeclaredMethod", "getDeclaredField", "isAccessible = true")
    for (file in sources) {
        val text = file.readText()
        for (token in reflection) check(token !in text) { "${file.name} uses reflection ($token)" }
    }
}

/** Same rule as test.sh: no code line mentions an android./androidx. name. */
private fun pureModel(root: File) {
    val android = Regex("""(^|[^\w.])androidx?\.""")
    for (name in PURE_FILES) {
        File(root, name).readLines().forEachIndexed { index, line ->
            val code = line.trimStart()
            if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) return@forEachIndexed
            check(!android.containsMatchIn(line)) { "$name:${index + 1} is not pure: ${line.trim()}" }
        }
    }
}

/** No new permissions (exact set, not just "nothing missing"). */
private fun permissions(root: File) {
    val manifest = File(root, "AndroidManifest.xml").readText()
    val found = Regex("""<uses-permission\s+android:name="android\.permission\.([A-Z_]+)"""").findAll(manifest).map { it.groupValues[1] }.toSet()
    val expected = setOf(
        "BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "BLUETOOTH", "BLUETOOTH_ADMIN", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION",
        "INTERNET", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_CONNECTED_DEVICE", "FOREGROUND_SERVICE_LOCATION",
        "POST_NOTIFICATIONS", "READ_PHONE_STATE", "READ_CALL_LOG", "READ_CONTACTS", "ANSWER_PHONE_CALLS"
    )
    check(found == expected) { "permissions changed: added ${found - expected}, removed ${expected - found}" }
}

/** IDs existing installs depend on (DB file, prefs, Keystore alias, notification channel, brand ids). */
private fun loadBearingIds(root: File) {
    fun has(file: String, token: String) = check(token in File(root, file).readText()) { "$file lost $token" }
    has("TelemetryStore.kt", "\"vida_telemetry.db\"")
    has("SecureStore.kt", "\"ridedeck.scooter_pin.v1\"")
    has("SecureStore.kt", "\"scooters\"")
    has("SecureStore.kt", "\"companion\"")
    has("SecureStore.kt", "\"brand.\$mac\"")
    has("RideService.kt", "\"vida_ride\"")
    has("Vehicle.kt", "HERO_VIDA(\"hero_vida\"")
    has("Vehicle.kt", "TVS_IQUBE(\"tvs_iqube\"")
}

/**
 * The shell picks the adapter by brand (MainActivity.adapterFor); both the shell and each adapter
 * still refuse a saved scooter of another brand before anything (bond, frames) reaches it.
 */
private fun heroAdapterDrivesOnlyHero(root: File) {
    check(adapterDrives(HeroVidaProfile, Brand.HERO_VIDA))
    for (brand in Brand.entries) if (brand != Brand.HERO_VIDA) check(!adapterDrives(HeroVidaProfile, brand)) { "$brand" }
    check(adapterDrives(IqubeProfile, Brand.TVS_IQUBE) && !adapterDrives(IqubeProfile, Brand.HERO_VIDA))
    val adapter = File(root, "HeroVidaAdapter.kt").readText().substringAfter("override fun connect(").substringBefore("override fun disconnect")
    val guard = adapter.indexOf("if (!adapterDrives(profile, brand))")
    check(guard >= 0 && "return" in adapter.substring(guard, adapter.indexOf("connection.connect(mac)"))) { "HeroVidaAdapter.connect must refuse other brands first" }
    check(guard < adapter.indexOf("connection.connect(mac)"))
    val shell = File(root, "MainActivity.kt").readText().substringAfter("private fun startConnection(").substringBefore("\n    }\n")
    val shellGuard = shell.indexOf("if (!adapterDrives(chosen.profile, brand))")
    check(shell.indexOf("val chosen = adapterFor(brand)") in 0 until shellGuard) { "startConnection must pick the link by brand" }
    check(shellGuard >= 0 && shellGuard < shell.indexOf("current.connect(mac")) { "startConnection must refuse other brands before connecting" }
    check(shell.indexOf("current = chosen") in shellGuard until shell.indexOf("current.connect(mac")) { "startConnection must connect the chosen link" }
    val factory = File(root, "MainActivity.kt").readText().substringAfter("private fun adapterFor(brand: Brand): VehicleAdapter").substringBefore("\n    }\n")
    check("Brand.HERO_VIDA -> adapter" in factory && "Brand.TVS_IQUBE -> iqube" in factory) { "adapterFor maps each brand to its own link" }
    check(shellGuard < shell.indexOf("telemetry.useScooter(")) { "startConnection must refuse before touching history" }
}

/**
 * The QA simulator (SimTransport.kt, SimIqube.kt) is reachable only through MainActivity's `sim`
 * intent extra: one start, the scan list and the iQube link read it only while it runs, and its
 * address never gets a real Bluetooth transport.
 */
private fun simulatorOnlyByIntent(root: File, sources: List<File>) {
    val starts = sources.filter { it.name != "SimTransport.kt" }.flatMap { f -> Regex("""\bSim\.start\(""").findAll(f.readText()).map { f.name }.toList() }
    check(starts == listOf("MainActivity.kt")) { "Sim.start( outside MainActivity.startSim: $starts" }
    val shell = File(root, "MainActivity.kt").readText()
    val start = shell.substringAfter("private fun startSim(").substringBefore("\n    }\n")
    check("Sim.start(" in start) { "Sim.start must be called from startSim only" }
    check(shell.substringAfter("private fun handleSimIntent(").substringBefore("\n    }\n").contains("startSim(")) { "startSim must come from the sim intent" }
    check("Sim.transport(mac, mainTimers) ?: if (Sim.isSimAddress(mac)) null else bluetoothDevice(mac)" in shell) { "the simulator's address must never reach the radio" }
    check("Sim.advert()?.let { offerSimulated(it); return }" in File(root, "Pairing.kt").readText()) { "the scan lists the simulator only while it runs" }
    // Every stand-in phone cue (sim_call, sim_music, sim_message) reaches only the simulated scooter.
    val feed = shell.substringAfter("private fun feedCluster(").substringBefore("\n    }\n")
    check("val simulated = Sim.owns(link.address)" in feed) { "feedCluster must gate sim cues on Sim.owns" }
    val simReads = Regex("""\bsim(Call|Music)\b(?!\s*=[^=])""").findAll(shell).map { it.value }.toList()
    val gatedReads = Regex("""\bsim(Call|Music)\?\.takeIf \{ simulated \}""").findAll(feed).count()
    val logReads = Regex("""\bsim(Call|Music) == null""").findAll(shell).count()
    check(gatedReads == 2 && simReads.size == gatedReads + logReads + 2) { "simCall/simMusic read outside feedCluster's Sim.owns gate: $simReads" }
    val cues = shell.substringAfter("private fun simCues(").substringBefore("\n    }\n")
    check("Sim.owns(it.address)" in cues && "MessageAlerts.sender(" in cues) { "sim_message must go only to the simulated scooter, sender-filtered" }
    check(cues.indexOf("Sim.owns(it.address)") < cues.indexOf("onIqubeMessage(")) { "sim_message must check Sim.owns before sending" }
    for (name in listOf("SimTransport.kt", "SimIqube.kt")) {
        val text = File(root, name).readText()
        for (token in listOf("AndroidGattTransport(", "android.bluetooth", "connectGatt")) check(token !in text) { "$name names $token" }
    }
}

/**
 * MainActivity is exported: the QA extras must not let another app switch the active scooter or put
 * text on a display. They are stripped by gateTestExtras (one gate, before both handlers, in onCreate
 * and onNewIntent) unless the persisted developer switch is on; it defaults to off and only
 * More › Diagnostics' switch writes it (no extra, e.g. `--ez allow_test_intents true`, can).
 */
private fun testIntentsGated(root: File, sources: List<File>) {
    val shell = File(root, "MainActivity.kt").readText()
    fun body(signature: String) = shell.substringAfter(signature).substringBefore("\n    }\n")
    check("private const val TEST_INTENTS = \"dev_test_intents\"" in shell) { "the developer switch's preference key moved" }
    val extras = Regex("""val TEST_EXTRAS = listOf\(([^)]*)\)""").find(shell)?.groupValues?.get(1)?.split(",")?.map { it.trim() }?.toSet()
    check(extras == setOf("EXTRA_DEMO", "EXTRA_DEMO_SEED", "EXTRA_SIM", "EXTRA_SIM_CALL", "EXTRA_SIM_MUSIC", "EXTRA_SIM_MESSAGE")) { "TEST_EXTRAS: $extras" }
    for ((name, value) in listOf("EXTRA_DEMO" to "demo", "EXTRA_DEMO_SEED" to "demo_seed", "EXTRA_SIM" to "sim",
            "EXTRA_SIM_CALL" to "sim_call", "EXTRA_SIM_MUSIC" to "sim_music", "EXTRA_SIM_MESSAGE" to "sim_message")) {
        check("const val $name = \"$value\"" in shell) { "$name changed" }
    }
    // Off by default; read in one place, written in one place (the Host setter).
    val code = shell.lines().filterNot { it.trimStart().let { l -> l.startsWith("*") || l.startsWith("/*") || l.startsWith("//") } }
    check(code.sumOf { Regex("""\bTEST_INTENTS\b""").findAll(it).count() } == 3) { "TEST_INTENTS used outside its declaration, getter and setter" }
    check("override val testIntentsAllowed: Boolean get() = prefs.getBoolean(TEST_INTENTS, false)" in shell)
    check(Regex("""putBoolean\(TEST_INTENTS""").findAll(shell).count() == 1 && "putBoolean(TEST_INTENTS, on)" in body("override fun setTestIntents(on: Boolean)"))
    check("dev_test_intents" !in shell.replace("private const val TEST_INTENTS = \"dev_test_intents\"", "")) { "the preference key is used directly" }
    for (file in sources) {
        val text = file.readText()
        check("allow_test_intents" !in text) { "${file.name} names an allow_test_intents extra" }
        if (file.name != "MainActivity.kt") check(!Regex("""\bTEST_INTENTS\b""").containsMatchIn(text) && "dev_test_intents" !in text) { "${file.name} touches the developer switch's preference" }
        val calls = Regex("""\bsetTestIntents\(""").findAll(text).count()
        when (file.name) {
            "Host.kt", "MainActivity.kt" -> check(calls == 1) { "${file.name} calls setTestIntents" } // the declaration only
            "MoreScreen.kt" -> check(calls == 1 && "host.setTestIntents(on)" in text) { "MoreScreen: only the Diagnostics switch sets it" }
            else -> check(calls == 0) { "${file.name} calls setTestIntents" }
        }
    }
    check(Regex("""SwitchListItem\([^\n]*"Allow test intents"[^\n]*checked = host\.testIntentsAllowed\) \{ on ->\s*\n\s*host\.setTestIntents\(on\)""")
        .containsMatchIn(File(root, "MoreScreen.kt").readText())) { "More › Diagnostics › Developer › Allow test intents switch missing" }
    // The gate: every QA extra is removed unread while the switch is off.
    val gate = body("private fun gateTestExtras(intent: Intent?)")
    check("if (present.isEmpty() || testIntentsAllowed) return" in gate && "present.forEach { intent.removeExtra(it) }" in gate) { "gateTestExtras must strip the extras while off" }
    check(Regex("""appendLog\(""").findAll(gate).count() == 1) { "gateTestExtras logs one line" }
    // ... before either handler, on both ways in; the handlers are reached from nowhere else.
    val create = body("override fun onCreate(savedInstanceState: Bundle?)")
    check(create.indexOf("if (savedInstanceState == null) gateTestExtras(intent)") in 0 until create.indexOf("handleDemoIntent(intent)")) { "onCreate: gate before handleDemoIntent" }
    check(create.indexOf("gateTestExtras(intent)") < create.indexOf("handleSimIntent(intent, fresh = true)")) { "onCreate: gate before handleSimIntent" }
    val newIntent = body("override fun onNewIntent(intent: Intent)")
    val gated = newIntent.indexOf("gateTestExtras(intent)")
    check(gated >= 0 && gated < newIntent.indexOf("handleDemoIntent(intent)") && gated < newIntent.indexOf("handleSimIntent(intent, fresh = false)")) { "onNewIntent: gate first" }
    check(Regex("""\bhandleDemoIntent\(""").findAll(shell).count() == 3 && Regex("""\bhandleSimIntent\(""").findAll(shell).count() == 3) { "a QA handler is called outside onCreate/onNewIntent" }
    check(Regex("""\bgateTestExtras\(""").findAll(shell).count() == 3) { "gateTestExtras: one declaration, two calls" }
    // No other intent reads in the shell: extras are read only by the two handlers (and the gate's containsKey).
    val reads = Regex("""\.(getStringExtra|getBooleanExtra|getIntExtra|getLongExtra|getBundleExtra|getParcelableExtra)\(""").findAll(shell).map { it.value }.toList()
    check(reads == listOf(".getIntExtra(")) { "MainActivity reads intent extras outside the gated handlers: $reads" } // the Bluetooth state broadcast
}

/**
 * Spec §0 "Vendor-app-derived rule": W1 (H1 hello), W6-W8 (C6-C8) have no encoder in the app. Their
 * bytes may exist only under tests/ (IqubeCodecTest, SimEndToEndTest) until own-capture rows exist.
 */
private fun vendorFramesOnlyInTests(root: File, sources: List<File>) {
    val h1 = listOf(
        // The H1 bytes are withheld everywhere (spec table H1); guard against the 4-char ASCII tag coming back.
        Regex("""'T'\.code,\s*'e'\.code"""),
        Regex(""""Test"\.toByteArray""")
    )
    val tools = File(root, "tools/scootersim/src").listFiles { f -> f.name.endsWith(".kt") }.orEmpty().toList()
    for (file in sources + tools) {
        val text = file.readText()
        for (pattern in h1) check(!pattern.containsMatchIn(text)) { "${file.name} carries the vendor-app-derived H1 hello bytes" }
        check(!Regex(""":\s*IqubeUnverifiedFrames\b(?!\?)""").containsMatchIn(text)) { "${file.name} implements IqubeUnverifiedFrames (tests only)" }
    }
    val codec = File(root, "IqubeCodec.kt").readText()
    val contract = codec.substringAfter("interface IqubeUnverifiedFrames {").substringBefore("\n}\n")
    check(contract.isNotEmpty() && " = " !in contract && "gate(" !in contract && "{" !in contract) { "IqubeUnverifiedFrames must stay bodiless" }
    val app = codec.replace(contract, "")
    for (name in listOf("hello", "navText", "navControl", "place")) check(!Regex("""fun\s+$name\(""").containsMatchIn(app)) { "IqubeCodec ships the $name encoder" }
    for (kind in listOf("HELLO", "NAV_TEXT", "NAV_CONTROL", "PLACE")) {
        check(!Regex("""IqubeKind\.$kind\b""").containsMatchIn(codec.substringAfter("object IqubeCodec"))) { "IqubeCodec builds $kind" }
    }
    // SimIqube recognises those kinds by start byte and DataId only (no H1 payload, no C8 layout).
    val sim = File(root, "SimIqube.kt").readText()
    check("Table C8" !in sim && "text-length flag" !in sim && "HELLO_PAYLOAD" !in sim) { "SimIqube decodes vendor-app-derived payloads" }
    // The app builds its iQube link without the test-only encoders.
    val build = File(root, "MainActivity.kt").readText().substringAfter("private fun buildIqube(): IqubeAdapter").substringBefore("\n    }\n")
    check("return IqubeAdapter(" in build && "unverified" !in build) { "MainActivity must not pass encoders for W1 / W6-W8" }
    check(!IqubeKind.HELLO.onRadio && !IqubeKind.NAV_TEXT.onRadio && !IqubeKind.NAV_CONTROL.onRadio && !IqubeKind.PLACE.onRadio)
}

/**
 * Release blocker SCOOTER-SWITCH: tapping another saved scooter (More › Scooters, Home's switcher) must go
 * through connect(), which selects it and lets go of the old link as a switch. Calling selectScooter() and
 * then connect() ended the old link with a plain disconnect, whose RideService STOP cancelled the new link.
 */
private fun scooterSwitchKeepsNewLink(root: File, sources: List<File>) {
    for (file in sources.filter { it.name != "MainActivity.kt" && it.name != "Host.kt" }) {
        val text = file.readText()
        // No handler both selects and connects: a selectScooter( followed by connect( within the same few lines.
        check(!Regex("""selectScooter\([^\n]*(?:\n[^\n]*){0,4}?\.connect\(""").containsMatchIn(text)) {
            "${file.name}: selectScooter then connect cancels the new link; call host.connect(mac) alone"
        }
    }
    val more = File(root, "MoreScreen.kt").readText().substringAfter("private fun connectTo(").substringBefore("\n    }\n")
    check("host.connect(scooter.mac)" in more && "selectScooter" !in more) { "MoreScreen.connectTo must only connect" }
    val shell = File(root, "MainActivity.kt").readText()
    val select = shell.substringAfter("private fun select(address: String, connecting: Boolean)").substringBefore("\n    }\n")
    check("if (connecting) releaseForSwitch(current)" in select) { "select(connecting = true) must release as a switch" }
    val connect = shell.substringAfter("override fun connect(address: String?)").substringBefore("\n    }\n")
    check("select(address, connecting = true)" in connect && "selectScooter" !in connect)
    check("if (released && current.phase == LinkPhase.IDLE && !current.reconnecting) onEnded(linkLost = false)" in connect) {
        "connect must end a link select released when nothing replaces it"
    }
}

/**
 * Retest R2/R3: ending the simulator leaves the scooter active again as after a normal disconnect
 * (last-known values reloaded, the launch auto-connect rule), without the sim link's end stopping
 * RideService behind the next link; a variant switch or the demo does not auto-connect in between.
 */
private fun simulatorEndRestores(root: File) {
    val shell = File(root, "MainActivity.kt").readText()
    fun body(signature: String) = shell.substringAfter(signature).substringBefore("\n    }\n")
    val forget = body("private fun forgetSimScooter()")
    check(forget.indexOf("reloadSaved()") in 0 until forget.indexOf("loadLastKnown()")) { "R2: forgetSimScooter must reload last-known values for the restored scooter" }
    check("dataMac = active?.mac?.takeUnless { Sim.isSimAddress(it) }" in forget) { "R2: the restored scooter owns the readings" }
    val end = body("private fun endSim(reason: String, reconnect: Boolean = true)")
    check("if (reconnect && !isFinishing) autoConnect(\"simulator ended\")" in end) { "R3: endSim must follow the auto-connect rule" }
    check("releaseForSwitch(link)" in end && "if (released && current.phase == LinkPhase.IDLE && !current.reconnecting) onEnded(linkLost = false)" in end)
    for (call in listOf("endSim(\"switching to \${variant.key}\", reconnect = false)", "endSim(\"new launch\", reconnect = false)",
            "endSim(\"Ruta closed\", reconnect = false)", "endSim(\"rider\", reconnect = false)")) check(call in shell) { "missing $call" }
}
