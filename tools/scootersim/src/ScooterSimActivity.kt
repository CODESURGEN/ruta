package dev.codesurgen.ruta.scootersim

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.codesurgen.ruta.IqubeTimers
import dev.codesurgen.ruta.SimIqubeVariant

/**
 * ScooterSim: one screen (mode, connection, what the display shows, last frames). Start it with
 *   adb shell am start -n dev.codesurgen.ruta.scootersim/.ScooterSimActivity --es mode vida|iqube
 * Extras: mode (vida, iqube, iqube_quiet, iqube_storm, off), security (open, encrypted, mitm; default
 * open), press (a Vida handlebar press, e.g. next). Everything is also logged with tag ScooterSim.
 */
class ScooterSimActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var host: GattHost? = null
    private var peer: ScooterPeer? = null
    private var mode = "vida"
    private var security = GattHost.Security.OPEN
    private val events = Recent(60)
    private var originalName: String? = null
    private var pendingPress: String? = null

    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var display: TextView
    private lateinit var frames: TextView
    private lateinit var buttons: LinearLayout

    /** Main-thread timers; tasks of an older peer (generation) never run. */
    private val timers = object : IqubeTimers {
        override fun now(): Long = SystemClock.elapsedRealtime()
        override fun schedule(delayMs: Long, task: () -> Unit): () -> Unit {
            val g = generation
            val r = Runnable { if (g == generation) task() }
            main.postDelayed(r, delayMs)
            return { main.removeCallbacks(r) }
        }
    }

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            when (intent.action) {
                BluetoothDevice.ACTION_PAIRING_REQUEST -> {
                    val variant = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)
                    val key = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, -1)
                    log("Pairing request from ${device?.address} (variant $variant${if (key >= 0) ", code %06d".format(key) else ""}); " +
                        "confirm it in Android's dialog (tools/scootersim/accept-pairing.sh)")
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                    log("Bond with ${device?.address}: ${when (state) { BluetoothDevice.BOND_BONDED -> "bonded"; BluetoothDevice.BOND_BONDING -> "bonding"; else -> "none" }}")
                }
            }
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No ActionBar: the title line is the header (it was clipped under the bar with edge-to-edge).
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        readIntent(intent)
        startIfPermitted()
        tick()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val oldMode = mode; val oldSecurity = security
        readIntent(intent)
        if (mode != oldMode || security != oldSecurity || host == null) startIfPermitted() else firePress()
    }

    private fun readIntent(intent: Intent?) {
        intent?.getStringExtra("mode")?.trim()?.lowercase()?.let { mode = it }
        intent?.getStringExtra("security")?.trim()?.uppercase()?.let { value ->
            GattHost.Security.entries.firstOrNull { it.name == value }?.let { security = it } ?: log("Unknown security '$value' (open, encrypted, mitm)")
        }
        pendingPress = intent?.getStringExtra("press")?.trim()?.lowercase()
    }

    private val needed = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)

    private fun startIfPermitted() {
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) { log("Asking for ${missing.joinToString()}"); requestPermissions(missing.toTypedArray(), 1); return }
        restart()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) restart()
        else log("Bluetooth permissions denied; grant them with adb (see README)")
    }

    private fun restart() {
        stopSim()
        generation++
        if (mode == "off") { restoreName(); log("Simulator off; adapter name restored"); render(); return }
        val p: ScooterPeer = when {
            mode == "vida" -> VidaPeer(timers, ::log)
            SimIqubeVariant.of(mode) != null -> IqubePeer(timers, SimIqubeVariant.of(mode)!!, ::log)
            else -> { log("Unknown mode '$mode' (vida, iqube, iqube_quiet, iqube_storm, off)"); render(); return }
        }
        if (security != GattHost.Security.OPEN && p is IqubePeer) log("iQube with security $security: tests Ruta's 'never answer pairing for an iQube' rule (spec S1, U1)")
        peer = p
        registerBond()
        rememberName()
        val h = GattHost(this, p, security, ::log, ::render)
        host = h
        log("Mode ${p.mode}, security ${security.name.lowercase()}")
        h.start()
        buildButtons(p)
        firePress()
        render()
    }

    private fun firePress() {
        val name = pendingPress ?: return
        pendingPress = null
        val p = peer ?: return
        if (!p.press(name)) log("Press '$name' not sent (known: ${p.pressNames.joinToString()})")
        render()
    }

    private fun stopSim() {
        host?.stop(); host = null
        peer = null
        runCatching { unregisterReceiver(bondReceiver) }
    }

    private fun registerBond() {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        runCatching { if (Build.VERSION.SDK_INT >= 33) registerReceiver(bondReceiver, filter, Context.RECEIVER_EXPORTED) else registerReceiver(bondReceiver, filter) }
    }

    @Suppress("MissingPermission")
    private fun rememberName() {
        if (originalName != null) return
        val adapter: BluetoothAdapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val prefs = getSharedPreferences("scootersim", MODE_PRIVATE)
        val saved = prefs.getString("original_name", null)
        val current = runCatching { adapter.name }.getOrNull()
        originalName = saved ?: current?.also { prefs.edit().putString("original_name", it).apply() }
    }

    @Suppress("MissingPermission")
    private fun restoreName() {
        val name = originalName ?: return
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) runCatching { adapter.setName(name) }
    }

    override fun onDestroy() {
        generation++
        main.removeCallbacksAndMessages(null)
        stopSim()
        GattHost.releaseAdvertising(this)
        restoreName()
        super.onDestroy()
    }

    private fun log(line: String) {
        Log.i(TAG, line)
        events.add(line)
        if (::status.isInitialized) render()
    }

    // ------------------------------------------------------------ UI (plain views, no resources)

    private fun buildUi() {
        val pad = (12 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            // Edge-to-edge (target 35+): keep the text clear of the status and navigation bars.
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom)
                insets
            }
        }
        title = TextView(this).apply { textSize = 22f; setTypeface(typeface, Typeface.BOLD) }
        status = TextView(this).apply { textSize = 14f }
        display = TextView(this).apply { textSize = 14f; setPadding(0, pad, 0, pad) }
        buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        frames = TextView(this).apply { textSize = 11f; typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        root.addView(title); root.addView(status); root.addView(display)
        root.addView(HorizontalScrollView(this).apply { addView(buttons) })
        root.addView(ScrollView(this).apply { addView(frames) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun buildButtons(p: ScooterPeer) {
        buttons.removeAllViews()
        for (name in p.pressNames) buttons.addView(Button(this).apply {
            text = name; isAllCaps = false
            setOnClickListener { p.press(name); render() }
        })
    }

    private fun render() {
        if (!::status.isInitialized) return
        val p = peer; val h = host
        title.text = "ScooterSim · ${p?.mode ?: mode}" + (p?.name?.let { " · $it" } ?: "")
        status.text = if (p == null || h == null) "Not running" else
            "Link: ${h.state} · central ${h.address} · MTU ${h.mtu} · security ${security.name.lowercase()}\n${p.status}"
        display.text = "Display:\n" + (p?.display ?: emptyList()).joinToString("\n") { "  $it" }
        val received = p?.frames().orEmpty().takeLast(40).reversed()
        frames.text = "Last frames (newest first):\n" + received.joinToString("\n") +
            "\n\nEvents:\n" + events.all().takeLast(30).reversed().joinToString("\n")
    }

    private fun tick() {
        render()
        main.postDelayed({ tick() }, 1_000)
    }

    companion object {
        const val TAG = "ScooterSim"
    }
}
