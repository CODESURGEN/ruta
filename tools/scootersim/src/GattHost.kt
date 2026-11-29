package dev.codesurgen.ruta.scootersim

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.UUID

/**
 * Puts one [ScooterPeer] behind a real BluetoothGattServer and BluetoothLeAdvertiser (on an
 * emulator: netsim's virtual controller). Every server callback is moved to the main thread, so the
 * peer and its timers run on one thread. One central at a time; advertising stops while it is
 * connected and starts again when it leaves.
 *
 * [security]: what the attributes demand. OPEN: plain read/write (the GATT flow works with or
 * without a bond). ENCRYPTED / MITM: an unbonded central gets "insufficient authentication" and
 * Android pairs first, like a scooter that insists on a bond.
 */
@SuppressLint("MissingPermission") // The activity checks BLUETOOTH_CONNECT and BLUETOOTH_ADVERTISE before start().
class GattHost(
    context: Context,
    private val peer: ScooterPeer,
    private val security: Security,
    private val log: (String) -> Unit,
    private val changed: () -> Unit
) {
    enum class Security { OPEN, ENCRYPTED, MITM }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val manager = app.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? = manager?.adapter
    private var server: BluetoothGattServer? = null
    private var pendingServices = ArrayDeque<BluetoothGattService>()
    private var advertising = false
    private var stopped = false
    /** Every service is added: a central reported before this is a link left over from the last mode. */
    private var ready = false

    var central: BluetoothDevice? = null; private set
    var mtu = 23; private set
    var state = "idle"; private set
    val address: String get() = central?.address ?: "-"

    /** CCCD values written by the current central. */
    private val cccd = HashMap<UUID, ByteArray>()
    private val prepared = LinkedHashMap<UUID, ByteArrayOutputStream>()
    private val outbox = ArrayDeque<Pair<UUID, ByteArray>>()
    private var sending = false
    private var sendWatchdog: Runnable? = null

    fun start(): Boolean {
        val a = adapter
        if (a == null || !a.isEnabled) { state = "Bluetooth is off"; log("Bluetooth is off; turn it on and restart"); changed(); return false }
        if (a.name != peer.name) {
            log("Adapter name ${a.name} -> ${peer.name}")
            if (!a.setName(peer.name)) log("Could not set the adapter name; the advert carries ${a.name}")
        }
        val s = manager.openGattServer(app, callback)
        if (s == null) { state = "GATT server failed"; log("openGattServer returned null"); changed(); return false }
        server = s
        pendingServices = ArrayDeque(peer.services.map(::buildService))
        addNextService()
        return true
    }

    fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        stopAdvertising()
        if (SharedAdvertiser.listener === advertiseListener) SharedAdvertiser.listener = null
        // A mode switch ends the link for real, so the central reconnects to the new table (with its own MTU).
        central?.let { d -> disconnect(d, "mode change") }
        runCatching { server?.close() }
        server = null
        central = null
        peer.stop()
        state = "stopped"
    }

    private fun buildService(spec: SimService): BluetoothGattService {
        val service = BluetoothGattService(spec.uuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val (read, write) = when (security) {
            Security.OPEN -> BluetoothGattCharacteristic.PERMISSION_READ to BluetoothGattCharacteristic.PERMISSION_WRITE
            Security.ENCRYPTED -> BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED to BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED
            Security.MITM -> BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED_MITM to BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED_MITM
        }
        for (c in spec.characteristics) {
            var permissions = 0
            if (c.properties and Prop.READ != 0) permissions = permissions or read
            if (c.properties and Prop.WRITE != 0) permissions = permissions or write
            val ch = BluetoothGattCharacteristic(c.uuid, c.properties, permissions)
            if (c.properties and (Prop.NOTIFY or Prop.INDICATE) != 0) {
                val d = BluetoothGattDescriptor(CCCD, read or write)
                ch.addDescriptor(d)
            }
            service.addCharacteristic(ch)
        }
        return service
    }

    /** addService is asynchronous: one at a time, then advertise. */
    private fun addNextService() {
        val s = server ?: return
        val next = pendingServices.pollFirst()
        if (next == null) { ready = true; log("GATT server ready (${peer.services.size} services, security ${security.name.lowercase()})"); startAdvertising(); return }
        if (!s.addService(next)) { log("addService ${next.uuid} failed"); state = "addService failed"; changed() }
    }

    // ------------------------------------------------------------ advertising

    private val advertiseListener: (Boolean, String) -> Unit = { on, message ->
        if (!stopped) {
            advertising = on
            state = if (on) "advertising" else if (central != null) state else "not advertising"
            log(message)
            changed()
        }
    }

    private fun startAdvertising() {
        if (stopped || advertising) return
        val advertiser = adapter?.bluetoothLeAdvertiser
        if (advertiser == null) { state = "no LE advertiser"; log("This device cannot advertise"); changed(); return }
        // A 128-bit UUID (18 bytes) and the name do not both fit 31 bytes: UUID in the advert, name in the scan response.
        val service = peer.advertisedService
        val data = AdvertiseData.Builder().setIncludeDeviceName(service == null).setIncludeTxPowerLevel(false)
        if (service != null) data.addServiceUuid(ParcelUuid(service))
        val response = AdvertiseData.Builder().setIncludeDeviceName(service != null).build()
        SharedAdvertiser.listener = advertiseListener
        SharedAdvertiser.start(advertiser, data.build(), response, peer.name)
    }

    private fun stopAdvertising() {
        if (!advertising) return
        advertising = false
        SharedAdvertiser.disable()
    }

    /**
     * Ends the link to [device] from this side. cancelConnection alone does nothing on a link the central
     * opened (Android drops a link only when no local app holds it, and the server never did), so the
     * server first takes a hold with connect(), then releases it: with no holder left the stack disconnects.
     */
    private fun disconnect(device: BluetoothDevice, why: String) {
        val s = server ?: return
        log("Ending the link to ${device.address} ($why)")
        runCatching { s.connect(device, false) }
        runCatching { s.cancelConnection(device) }
        // Over netsim the stack can keep the link even then (verified: idle, no holder, still open). Closing
        // the server ends it (its registration goes); a new server with the same table takes over.
        main.postDelayed({ if (!stopped && server === s && central?.address == device.address) reopen(device) }, DROP_CHECK_MS)
    }

    /** The link to [device] outlived [disconnect]: close this server (that ends it) and serve the same table again. */
    private fun reopen(device: BluetoothDevice) {
        log("Link to ${device.address} still up: restarting the GATT server to end it")
        val old = server
        server = null
        ready = false
        runCatching { old?.close() }
        sendWatchdog?.let(main::removeCallbacks); sendWatchdog = null
        central = null; cccd.clear(); prepared.clear(); outbox.clear(); sending = false
        peer.onDisconnected()
        state = "disconnected"
        changed()
        val s = manager?.openGattServer(app, callback)
        if (s == null) { state = "GATT server failed"; log("openGattServer returned null"); changed(); return }
        server = s
        pendingServices = ArrayDeque(peer.services.map(::buildService))
        addNextService() // Advertises again once every service is back.
    }

    // ------------------------------------------------------------ notifications (one in flight)

    private val link = object : PeerLink {
        override fun send(characteristic: UUID, value: ByteArray) {
            val on = cccd[characteristic]
            if (on == null || on.all { it.toInt() == 0 }) return
            outbox.addLast(characteristic to value.copyOf())
            pump()
        }
        override fun drop() { central?.let { d -> disconnect(d, "the scooter drops it") } }
    }

    private fun pump() {
        if (sending) return
        val s = server ?: return
        val device = central ?: run { outbox.clear(); return }
        val (uuid, raw) = outbox.pollFirst() ?: return
        val ch = peer.services.firstNotNullOfOrNull { spec -> s.getService(spec.uuid)?.getCharacteristic(uuid) } ?: return pump()
        val confirm = ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
        val value = if (raw.size > mtu - 3) raw.copyOf(mtu - 3) else raw
        sending = true
        val started = if (Build.VERSION.SDK_INT >= 33) s.notifyCharacteristicChanged(device, ch, confirm, value) == BluetoothGatt.GATT_SUCCESS
        else @Suppress("DEPRECATION") run { ch.value = value; s.notifyCharacteristicChanged(device, ch, confirm) }
        if (!started) { sending = false; log("Notify ${VidaPeer.short(uuid)} could not start"); return }
        val watchdog = Runnable { sendWatchdog = null; sending = false; pump() }
        sendWatchdog = watchdog
        main.postDelayed(watchdog, 2_000)
    }

    private fun sent() {
        sendWatchdog?.let(main::removeCallbacks); sendWatchdog = null
        sending = false
        pump()
    }

    // ------------------------------------------------------------ server callbacks

    private fun respond(device: BluetoothDevice, requestId: Int, status: Int, offset: Int, value: ByteArray?) {
        runCatching { server?.sendResponse(device, requestId, status, offset, value) }
    }

    private fun isCentral(device: BluetoothDevice) = central?.address == device.address

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) = main.post {
            if (status != BluetoothGatt.GATT_SUCCESS) log("Service ${service.uuid} not added (status $status)")
            addNextService()
        }.let { }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) = main.post {
            if (stopped) return@post
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                // Reported by a new server while the last mode's link is still up: its table and MTU are gone, so end it.
                if (!ready) { disconnect(device, "left over from the last mode"); return@post }
                if (central != null && !isCentral(device)) { log("Second central ${device.address} refused"); disconnect(device, "one central at a time"); return@post }
                if (isCentral(device)) return@post
                central = device; mtu = 23; cccd.clear(); prepared.clear(); outbox.clear(); sending = false
                stopAdvertising()
                log("Central ${device.address} connected (status $status, bond ${bondName(device)})")
                if (!peer.onConnect(link)) { disconnect(device, "refused"); central = null; startAdvertising() }
                state = "connected"
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED && isCentral(device)) {
                log("Central ${device.address} disconnected (status $status)")
                central = null; cccd.clear(); prepared.clear(); outbox.clear(); sending = false
                peer.onDisconnected()
                state = "disconnected"
                startAdvertising()
            }
            changed()
        }.let { }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) = main.post {
            if (!isCentral(device)) return@post
            this@GattHost.mtu = mtu
            peer.onMtu(mtu)
            log("MTU $mtu")
            changed()
        }.let { }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic) {
            val uuid = characteristic.uuid
            main.post {
                val value = peer.onRead(uuid)
                when {
                    value == null -> respond(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, offset, null)
                    offset > value.size -> respond(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
                    else -> {
                        val part = value.copyOfRange(offset, minOf(value.size, offset + mtu - 1))
                        if (offset == 0) log("Read ${VidaPeer.short(uuid)} (${value.size} bytes) · ${hex(value)}")
                        respond(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part)
                    }
                }
                changed()
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?
        ) {
            val uuid = characteristic.uuid
            val bytes = value?.copyOf() ?: ByteArray(0)
            main.post {
                if (preparedWrite) {
                    val buffer = prepared.getOrPut(uuid) { ByteArrayOutputStream() }
                    if (offset != buffer.size()) { if (responseNeeded) respond(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, bytes); return@post }
                    buffer.write(bytes)
                    if (responseNeeded) respond(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, bytes)
                    return@post
                }
                val status = if (offset != 0) BluetoothGatt.GATT_INVALID_OFFSET else peer.onWrite(uuid, bytes)
                if (responseNeeded) respond(device, requestId, status, offset, bytes)
                changed()
            }
        }

        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) = main.post {
            var status = BluetoothGatt.GATT_SUCCESS
            if (execute) for ((uuid, buffer) in prepared) {
                val result = peer.onWrite(uuid, buffer.toByteArray())
                if (result != Att.SUCCESS) status = result
            }
            prepared.clear()
            respond(device, requestId, status, 0, null)
            changed()
        }.let { }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?
        ) {
            val owner = descriptor.characteristic.uuid
            val isCccd = descriptor.uuid == CCCD
            val bytes = value?.copyOf() ?: ByteArray(0)
            main.post {
                if (!isCccd || bytes.size != 2) {
                    if (responseNeeded) respond(device, requestId, BluetoothGatt.GATT_WRITE_NOT_PERMITTED, offset, bytes)
                    return@post
                }
                cccd[owner] = bytes
                if (responseNeeded) respond(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, bytes)
                peer.onSubscribed(owner, bytes.any { it.toInt() != 0 })
                changed()
            }
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
            val owner = descriptor.characteristic.uuid
            main.post { respond(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, cccd[owner] ?: byteArrayOf(0, 0)) }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) = main.post {
            if (status != BluetoothGatt.GATT_SUCCESS) log("Notification not delivered (status $status)")
            sent()
        }.let { }
    }

    fun bondName(device: BluetoothDevice): String = when (runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)) {
        BluetoothDevice.BOND_BONDED -> "bonded"; BluetoothDevice.BOND_BONDING -> "bonding"; else -> "none"
    }

    companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        /** How long a drop may take before the server is restarted to force it. */
        const val DROP_CHECK_MS = 500L

        /** Stops the process-wide advertising set (the activity is going away). */
        fun releaseAdvertising(context: Context) {
            val advertiser = runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeAdvertiser }.getOrNull()
            SharedAdvertiser.release(advertiser)
        }
    }
}

/**
 * One advertising set for the whole process, enabled and disabled instead of started again: the legacy
 * startAdvertising made a new set, and so a new resolvable private address, on every mode switch, off/on
 * and disconnect. A set keeps its address until Android rotates it (about 15 min) or, for privacy, after
 * a central connected to it. Main thread only (the callback runs on the main looper).
 */
@SuppressLint("MissingPermission")
private object SharedAdvertiser {
    var listener: ((Boolean, String) -> Unit)? = null
    private var set: AdvertisingSet? = null
    private var starting = false
    /** Wanted on, with this name for the log; null = wanted off. */
    private var wantName: String? = null
    private var data: AdvertiseData? = null
    private var response: AdvertiseData? = null

    private val parameters = AdvertisingSetParameters.Builder()
        .setLegacyMode(true).setConnectable(true).setScannable(true)
        .setInterval(AdvertisingSetParameters.INTERVAL_LOW).setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
        .build()

    private val callback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
            starting = false
            if (status != ADVERTISE_SUCCESS || advertisingSet == null) { set = null; listener?.invoke(false, "Advertising failed: error $status"); return }
            set = advertisingSet
            val name = wantName
            if (name == null) { advertisingSet.enableAdvertising(false, 0, 0); return }
            // A mode switch while the set was starting: its data is the new mode's.
            data?.let(advertisingSet::setAdvertisingData); response?.let(advertisingSet::setScanResponseData)
            listener?.invoke(true, "Advertising as $name")
        }

        override fun onAdvertisingEnabled(advertisingSet: AdvertisingSet?, enable: Boolean, status: Int) {
            if (advertisingSet !== set) return
            if (status != ADVERTISE_SUCCESS) listener?.invoke(false, "Advertising ${if (enable) "on" else "off"} failed: error $status")
            else if (enable) wantName?.let { listener?.invoke(true, "Advertising as $it (same set)") }
        }

        override fun onAdvertisingSetStopped(advertisingSet: AdvertisingSet?) { if (advertisingSet === set) set = null }
    }

    fun start(advertiser: BluetoothLeAdvertiser, data: AdvertiseData, response: AdvertiseData, name: String) {
        wantName = name
        this.data = data
        this.response = response
        val s = set
        when {
            s != null -> { s.setAdvertisingData(data); s.setScanResponseData(response); s.enableAdvertising(true, 0, 0) }
            !starting -> { starting = true; advertiser.startAdvertisingSet(parameters, data, response, null, null, callback) }
        }
    }

    fun disable() {
        wantName = null
        set?.enableAdvertising(false, 0, 0)
    }

    fun release(advertiser: BluetoothLeAdvertiser?) {
        wantName = null
        listener = null
        if (set != null || starting) runCatching { advertiser?.stopAdvertisingSet(callback) }
        set = null
        starting = false
    }
}
