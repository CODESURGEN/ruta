package dev.codesurgen.ruta

import java.time.LocalTime
import java.util.ArrayDeque

/*
 * TVS iQube link (P1 telemetry, P2 cluster outputs) on a [GattTransport]. Pure Kotlin (no android.*)
 * so tests/IqubeAdapterTest.kt runs it on the host against a fake transport and virtual time; on the
 * phone MainActivity builds it with AndroidGattTransport and main-thread timers. Facts come from
 * docs/protocols/tvs-iqube.md only; comments cite its row IDs.
 *
 * Session (S4): connect (15 s, S3) -> discover -> G6 check (else nothing is written) -> notify on G2
 * (G4) -> READY -> listen 5 s with no writes at all -> only if no frame arrived: hello (only once H1
 * may reach the radio and has an encoder, [IqubeUnverifiedFrames]) and the clock heartbeat every 2 s (K1, rider setting). No MTU request (S7), no
 * bonding (S1, the PIN responder never answers an Open brand). Every write goes through
 * IqubeProfile.writes.checked() and a one-at-a-time queue with a nav lane (K8).
 */

/** Main-thread timers and a monotonic clock (elapsedRealtime on the phone, virtual time in tests). */
interface IqubeTimers {
    fun now(): Long
    /** Runs [task] once after [delayMs] on the main thread; the returned function cancels it. */
    fun schedule(delayMs: Long, task: () -> Unit): () -> Unit
}

class IqubeAdapter(
    private val events: VehicleEvents,
    /** A transport to the scooter at a MAC; null when Bluetooth is unavailable. */
    private val transportFor: (String) -> GattTransport?,
    private val timers: IqubeTimers,
    /** The saved brand of a MAC; null when it is not saved. */
    private val savedBrand: (String) -> Brand? = { null },
    /** Phone local time for the H3 clock frame. */
    private val localTime: () -> LocalTime = { LocalTime.now() },
    /** Wall-clock time stamped on readings (history). */
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    /**
     * Encoders for W1 and W6-W8 (spec §0, vendor-app-derived rows). Always null in the app, which ships
     * none ([IqubeUnverifiedFrames]); tests may pass theirs, and IqubeProfile.writes still refuses them.
     */
    private val unverified: IqubeUnverifiedFrames? = null
) : VehicleAdapter {
    override val profile: BrandProfile get() = IqubeProfile
    override var phase = LinkPhase.IDLE; private set
    override var reconnecting = false; private set
    override var address: String? = null; private set

    /** Latest values in the neutral model (1 pack, scooter range, odometer, ignition); null before the first frame. */
    var snapshot: VehicleSnapshot? = null; private set

    /**
     * S5 / critic 7: send the clock heartbeat (H3) when the scooter needs it to stream. Rider setting,
     * on by default because U2 is open; off keeps the link write-free (telemetry may then stop).
     */
    var heartbeatAllowed = true
    /** C6 / W8: place line. Off by default (owner decision). */
    var placeLine = false

    private var navOn = true
    private var musicOn = true
    private var callsOn = true
    private var messagesOn = false
    private var handlebarOn = true

    private var transport: GattTransport? = null
    /** Bumped by every teardown; callbacks and timers of an older attempt are ignored. */
    private var generation = 0
    private val decoder = IqubeDecoder()

    // Link timing
    private var readyAt = 0L
    private var lastFrameAt = 0L
    private var framesThisLink = 0
    private var droppedLogged = 0
    private var acksLogged = 0
    private var unmappedLogged: Int? = null
    private var keepalive = false
    private var lastHeartbeatAt = 0L
    private var quietUntil = 0L
    private var tickCancel: (() -> Unit)? = null
    private var connectTimeoutCancel: (() -> Unit)? = null

    // Reconnection (K10)
    private var reconnectCancel: (() -> Unit)? = null
    private var reconnectUntil = 0L
    private var reconnectAttempts = 0
    private val earlyDrops = ArrayList<Long>()

    // Parked policy (K11, critic 10)
    private var parkedSince = 0L
    private var parkedSoc: Int? = null
    /** Last time charging was inferred (T9) with the ignition off; survives a reconnect, 0 = none. */
    private var lastChargeAt = 0L

    // Write queue (K8)
    private class Pending(val bytes: ByteArray, val channel: ClusterChannel?)
    private val navLane = ArrayDeque<Pending>()
    private val queue = ArrayDeque<Pending>()
    private var inFlight: Pending? = null
    private var writeWatchdog: (() -> Unit)? = null
    private val outcome = HashMap<ClusterChannel, ClusterFeed>()

    // Cluster content
    private var callText: String? = null
    private var callUntil = 0L
    private var callSentAt = 0L
    /** The ring [callText] belongs to (K3); kept after its 60 s ran out so a re-push of it does not re-arm. */
    private var callRing: Pair<Long, String>? = null
    private var musicLine: String? = null
    private var musicSentLine: String? = null
    private var pendingMessage: MessageCue? = null
    private val messageSentAt = HashMap<String, Long>()
    private var navCue: NavCue? = null
    /** The last cue the shell pushed (K7); a re-push of it is not a Maps update, also after it went stale. */
    private var navInput: NavCue? = null
    private var navUpdatedAt = 0L
    private var navSentAt = 0L
    private var navNoArrowLogged: Maneuver? = null
    private var placeText: String? = null
    private var placeSentAt = 0L
    private var pairCancel: (() -> Unit)? = null

    // Diagnostics: C13 ARROW_SWEEP
    private var sweepCode = -1
    private var sweepCancel: (() -> Unit)? = null
    val sweepRunning: Boolean get() = sweepCode >= 0

    /** Frames written on this link (tests and Diagnostics). */
    var writesThisLink = 0; private set

    override val cluster: ClusterSink = object : ClusterSink {
        /** No counts or phone clock content on this display; the clock comes from H3 when it is sent. */
        override fun phone(cue: PhoneCue) {}
        override fun nav(cue: NavCue?) = setNav(cue)
        override fun call(cue: CallCue?) = setCall(cue)
        override fun music(cue: MusicCue?) = setMusic(cue)
        override fun message(cue: MessageCue?) = setMessage(cue)
        override fun feed(channel: ClusterChannel): ClusterFeed = feedOf(channel)
    }

    // ================================================================ VehicleAdapter

    /** [pin] is ignored: an iQube pairs without one (S1, S12). A saved scooter of another brand is refused. */
    override fun connect(mac: String, pin: String?) {
        val brand = savedBrand(mac)
        if (brand != null && !adapterDrives(profile, brand)) {
            events.log("Not connecting: ${brand.displayName} is not a TVS iQube")
            events.ended(linkLost = false)
            return
        }
        if (phase != LinkPhase.IDLE) return
        stopReconnecting()
        teardown()
        earlyDrops.clear()
        lastChargeAt = 0L
        if (!open(mac)) events.status("Turn on Bluetooth, then connect again.")
    }

    override fun disconnect(showStatus: Boolean) {
        val wasActive = teardown() || reconnecting
        stopReconnecting()
        stopSweep()
        if (wasActive) events.ended(linkLost = false)
        if (showStatus) events.status("Disconnected · saved history is available")
    }

    /**
     * Forgets the last scooter's decoded values ([snapshot], decoder state, address) while the link is
     * idle, so nothing of it shows as "last known" and the next link to the same address starts fresh
     * (the QA simulator ends or switches variant on one address). No-op while connected or retrying.
     */
    fun forgetScooter() {
        if (phase != LinkPhase.IDLE || reconnecting) return
        decoder.newScooter()
        snapshot = null
        address = null
        lastChargeAt = 0L
        earlyDrops.clear()
    }

    /** The scooter streams by itself (S11); nothing to ask for. */
    override fun refresh() {
        if (phase == LinkPhase.READY) events.log("iQube: refresh not needed, the scooter streams on its own")
    }

    override fun setFeatures(nav: Boolean, music: Boolean, calls: Boolean, messages: Boolean, handlebar: Boolean) {
        navOn = nav; musicOn = music; callsOn = calls; messagesOn = messages; handlebarOn = handlebar
        if (!calls) { callText = null; callRing = null }
        if (!nav) { navCue = null; navInput = null; pairCancel?.invoke(); pairCancel = null }
        pushCluster()
    }

    /** C6: the current place name (W8); sent only with [placeLine] on and once W8 may reach the radio. */
    fun place(name: String?) {
        placeText = name?.trim()?.takeIf { it.isNotEmpty() }
        pushCluster()
    }

    // ================================================================ connection

    /** One attempt to [mac]; false when no transport could be made (Bluetooth off or missing). */
    private fun open(mac: String): Boolean {
        val link = transportFor(mac) ?: return false
        // Another scooter (e.g. the simulator, then a real one): nothing decoded from the last one carries over (T2, T4).
        val sameScooter = mac.equals(address, ignoreCase = true)
        if (!sameScooter) { decoder.newScooter(); snapshot = null; lastChargeAt = 0L }
        address = mac
        transport = link
        val attempt = ++generation
        phase = LinkPhase.CONNECTING
        if (sameScooter) decoder.newLink()
        events.status("Connecting to the scooter…")
        events.log("— Connecting to iQube (…${mac.takeLast(2)})")
        connectTimeoutCancel = timers.schedule(CONNECT_TIMEOUT_MS) {
            if (attempt == generation && phase == LinkPhase.CONNECTING) fail(NOT_REACHED)
        }
        if (!link.connect(listener(attempt))) fail("Couldn't start the Bluetooth connection.")
        return true
    }

    private fun listener(attempt: Int) = object : GattListener {
        private fun live() = attempt == generation

        override fun onConnectionChanged(connected: Boolean, status: Int) {
            if (!live()) return
            when {
                connected && status == GattTransport.SUCCESS -> if (phase == LinkPhase.CONNECTING && transport?.discoverServices() != true) {
                    fail("Couldn't read the scooter's services.")
                }
                else -> fail(
                    if (phase == LinkPhase.READY) "Lost the scooter link (GATT $status)."
                    else "Couldn't reach the scooter (GATT $status). $SINGLE_CLIENT_HINT"
                )
            }
        }

        override fun onServicesDiscovered(status: Int) {
            if (!live() || phase != LinkPhase.CONNECTING) return
            val link = transport ?: return
            if (status != GattTransport.SUCCESS) { fail("Couldn't read the scooter's services (GATT $status)."); return }
            val table = link.services
            // G6: the service with both characteristics, else nothing is written and the link ends.
            if (!profile.validate(table.uuidTable())) { unsupported(); return }
            // G5: log the write characteristic's properties (write type unknown).
            val write = table[IqubeProfile.SERVICE].orEmpty().firstOrNull { it.uuid == IqubeProfile.WRITE }
            events.log("iQube service found; write properties 0x%02X".format(write?.properties ?: 0))
            if (!link.enableNotifications(IqubeProfile.SERVICE, IqubeProfile.NOTIFY)) fail("Couldn't subscribe to the scooter's data.")
        }

        override fun onNotificationsEnabled(characteristic: java.util.UUID, status: Int) {
            if (!live() || phase != LinkPhase.CONNECTING || characteristic != IqubeProfile.NOTIFY) return
            if (status != GattTransport.SUCCESS) { fail("Couldn't subscribe to the scooter's data (GATT $status)."); return }
            ready()
        }

        override fun onWritten(characteristic: java.util.UUID, status: Int) { if (live()) written(status) }
        override fun onNotified(characteristic: java.util.UUID, value: ByteArray) {
            if (live() && characteristic == IqubeProfile.NOTIFY) onFrame(value)
        }
        override fun onMtuChanged(mtu: Int, status: Int) {}
        override fun onRead(characteristic: java.util.UUID, value: ByteArray, status: Int) {}
    }

    private fun ready() {
        connectTimeoutCancel?.invoke(); connectTimeoutCancel = null
        val now = timers.now()
        phase = LinkPhase.READY
        readyAt = now
        lastFrameAt = 0L
        framesThisLink = 0; droppedLogged = 0; acksLogged = decoder.helloAcks; writesThisLink = 0
        keepalive = false; lastHeartbeatAt = 0L; quietUntil = 0L
        outcome.clear()
        musicSentLine = null // K5: again after a reconnect.
        callSentAt = 0L; navSentAt = 0L; placeSentAt = 0L
        // The reconnect window (K10) stays until this link delivers a frame (onFrame): a scooter that
        // connects but stays silent (K9) must not get a fresh 2 minutes on every attempt.
        reconnectCancel?.invoke(); reconnectCancel = null
        reconnecting = false
        events.log("iQube subscribed; listening ${LISTEN_MS / 1000} s before any write (S4)")
        events.status("Connected to the scooter")
        events.connected()
        scheduleTick()
    }

    private fun unsupported() {
        val wasActive = teardown()
        stopReconnecting()
        if (wasActive) events.ended(linkLost = false)
        events.status("This scooter isn't supported yet: it does not expose the iQube service.")
    }

    /**
     * Ends the attempt or link with [message]. A READY link that drops is retried for
     * [RECONNECT_WINDOW_MS]; three drops within 5 s of READY (charger + ignition, S9) back off 60 s (K10).
     */
    private fun fail(message: String) {
        val now = timers.now()
        if (phase == LinkPhase.READY) {
            // K11 / critic 10: a parked scooter (ignition off, no charging seen for PARKED_MS) that drops is not woken again.
            if (decoder.ignitionOn == false && (lastChargeAt == 0L || now - lastChargeAt >= PARKED_MS)) {
                events.log(message)
                endParked("Disconnected: the parked scooter dropped the link (saves its battery)")
                return
            }
            if (now - readyAt <= EARLY_DROP_MS) earlyDrops += now else earlyDrops.clear()
            if (!reconnecting) {
                reconnecting = true
                // A window still open means this link never sent a frame: keep counting against it.
                if (reconnectUntil == 0L) {
                    reconnectUntil = now + RECONNECT_WINDOW_MS
                    reconnectAttempts = 0
                }
            }
        }
        val wasActive = teardown()
        if (reconnecting && address != null && now < reconnectUntil) {
            if (wasActive) events.ended(linkLost = true)
            events.log(message)
            if (earlyDrops.size >= STORM_DROPS) {
                earlyDrops.clear()
                reconnectUntil = maxOf(reconnectUntil, now + STORM_BACKOFF_MS + RECONNECT_DELAYS_MS.last())
                events.status(STORM)
                scheduleReconnect(STORM_BACKOFF_MS)
            } else {
                events.status("Scooter link lost · reconnecting…")
                scheduleReconnect(RECONNECT_DELAYS_MS[reconnectAttempts.coerceAtMost(RECONNECT_DELAYS_MS.size - 1)])
            }
            return
        }
        val gaveUp = reconnecting
        stopReconnecting()
        stopSweep()
        if (wasActive || gaveUp) events.ended(linkLost = false)
        if (gaveUp) { events.log(message); events.status(RECONNECT_FAILED) } else events.status(message)
    }

    /** Ends the link for good (no reconnect): parked, or silent while parked (K11, critic 10). */
    private fun endParked(message: String) {
        val wasActive = teardown()
        stopReconnecting()
        stopSweep()
        if (wasActive) events.ended(linkLost = false)
        events.status(message)
    }

    private fun scheduleReconnect(delayMs: Long) {
        reconnectCancel?.invoke()
        reconnectCancel = timers.schedule(delayMs) { reconnectCancel = null; reconnect() }
    }

    private fun reconnect() {
        if (!reconnecting || phase != LinkPhase.IDLE) return
        val mac = address
        if (mac == null || timers.now() >= reconnectUntil) {
            stopReconnecting(); events.ended(linkLost = false); events.status(RECONNECT_FAILED); return
        }
        reconnectAttempts++
        events.log("Reconnecting (attempt $reconnectAttempts)")
        if (!open(mac)) scheduleReconnect(RECONNECT_DELAYS_MS[reconnectAttempts.coerceAtMost(RECONNECT_DELAYS_MS.size - 1)])
    }

    private fun stopReconnecting() {
        reconnectCancel?.invoke(); reconnectCancel = null
        reconnecting = false
        reconnectAttempts = 0
        reconnectUntil = 0L
    }

    /** Closes the attempt or link without reporting it; returns whether one was open. */
    private fun teardown(): Boolean {
        generation++
        tickCancel?.invoke(); tickCancel = null
        connectTimeoutCancel?.invoke(); connectTimeoutCancel = null
        writeWatchdog?.invoke(); writeWatchdog = null
        pairCancel?.invoke(); pairCancel = null
        navLane.clear(); queue.clear(); inFlight = null
        keepalive = false
        parkedSince = 0L; parkedSoc = null
        val wasActive = phase != LinkPhase.IDLE
        phase = LinkPhase.IDLE
        transport?.let { runCatching { it.close() } }
        transport = null
        return wasActive
    }

    // ================================================================ telemetry

    private fun onFrame(value: ByteArray) {
        val now = timers.now()
        lastFrameAt = now
        events.frame('<', value)
        val time = wallClock()
        val out = decoder.accept(value, time)
        if (decoder.dropped > droppedLogged) {
            if (droppedLogged == 0) events.log("iQube frame dropped (length, start byte, terminator or range): ${IqubeCodec.hex(value)}")
            droppedLogged = decoder.dropped
        } else {
            framesThisLink++
            // K10: the link works; the next drop gets a fresh reconnect window.
            if (reconnectUntil != 0L && !reconnecting) { reconnectUntil = 0L; reconnectAttempts = 0 }
        }
        if (decoder.helloAcks > acksLogged) { acksLogged = decoder.helloAcks; events.log("iQube hello acknowledged (0x54, S6)") }
        decoder.unmappedButton?.let { if (it != unmappedLogged) { unmappedLogged = it; events.log("iQube button code 0x%02X: not mapped (B6)".format(it)) } }
        for (event in out) {
            update(event, time)
            if (event is TelemetryEvent.Button) {
                if (handlebarOn) events.telemetry(event)
                else events.log("Handlebar ${event.action.name.lowercase()}: ignored, handlebar controls are off")
            } else events.telemetry(event)
        }
        parked(now)
    }

    private fun update(event: TelemetryEvent, time: Long) {
        val s = snapshot ?: VehicleSnapshot(
            brand = Brand.TVS_IQUBE, socPercent = null, packs = listOf(PackSnapshot()), rangeKm = null,
            rangeSource = RangeSource.SCOOTER, odometerKm = null, healthPercent = null, temperatureC = null,
            charging = null, drive = DriveState.UNKNOWN, status = VehicleStatus(), time = 0L
        )
        snapshot = when (event) {
            is TelemetryEvent.Battery -> s.copy(socPercent = event.reading.value, packs = listOf(PackSnapshot(soc = event.reading.value, updatedAt = time)), time = time)
            is TelemetryEvent.RangeKm -> s.copy(rangeKm = event.km, time = time)
            is TelemetryEvent.OdometerKm -> s.copy(odometerKm = event.km, time = time)
            is TelemetryEvent.Status -> s.copy(status = event.status, time = time)
            is TelemetryEvent.DriveStateChanged -> s.copy(drive = event.state, time = time)
            else -> s
        }
    }

    /**
     * K11 / critic 10: with the ignition off, end the link [PARKED_MS] after the last sign of charging
     * (T9: charge rising with the ignition off, INFERRED); never while it charges.
     */
    private fun parked(now: Long) {
        if (decoder.ignitionOn != false) {
            if (parkedSince != 0L) snapshot = snapshot?.copy(charging = false)
            parkedSince = 0L; parkedSoc = null; lastChargeAt = 0L
            return
        }
        val soc = decoder.socPercent
        if (parkedSince == 0L) { parkedSince = now; parkedSoc = soc; return }
        val base = parkedSoc
        if (soc != null && (base == null || soc > base)) {
            if (base != null) { parkedSince = now; lastChargeAt = now; snapshot = snapshot?.copy(charging = true) }
            parkedSoc = soc
        }
    }

    // ================================================================ timers

    private fun scheduleTick() {
        val attempt = generation
        tickCancel = timers.schedule(TICK_MS) { if (attempt == generation) tick() }
    }

    private fun tick() {
        if (phase != LinkPhase.READY) return
        val now = timers.now()
        val silentFor = now - (if (lastFrameAt > 0) lastFrameAt else readyAt)
        if (decoder.ignitionOn == false && parkedSince != 0L && now - parkedSince >= PARKED_MS) {
            endParked("Disconnected: the scooter is parked (saves its battery)")
            return
        }
        if (silentFor >= LIVENESS_MS) {
            // K9; while parked the stream may simply stop: end the link instead of looping (critic 10).
            if (decoder.ignitionOn == false) endParked("Disconnected: the parked scooter stopped sending data")
            else fail("No data from the scooter for ${LIVENESS_MS / 1000} s.")
            return
        }
        if (!keepalive && now - readyAt >= LISTEN_MS && silentFor >= LISTEN_MS) startKeepalive(now)
        if (keepalive && heartbeatAllowed && now - lastHeartbeatAt >= HEARTBEAT_MS) {
            val t = localTime()
            if (enqueue(IqubeCodec.heartbeat(t.hour, t.minute, t.second), null)) lastHeartbeatAt = now
        }
        pushCluster()
        scheduleTick()
    }

    /** S4: nothing arrived for 5 s without writes (U2): hello (H1, once allowed) then the heartbeat (H3). */
    private fun startKeepalive(now: Long) {
        keepalive = true
        events.log(if (framesThisLink == 0) "No iQube telemetry in ${LISTEN_MS / 1000} s without writes (U2)" else "iQube telemetry paused for ${LISTEN_MS / 1000} s")
        val hello = unverified?.takeIf { IqubeKind.HELLO.onRadio }
        if (hello != null) {
            if (enqueue(hello.hello(), null)) quietUntil = now + QUIET_AFTER_HELLO_MS // H2 / K2
        } else events.log("Hello not sent: spec H1 is not confirmed on a tester's scooter yet")
        if (!heartbeatAllowed) events.log("Scooter clock is off: no heartbeat is sent (S5)")
    }

    // ================================================================ cluster content

    private fun canSendContent(now: Long): Boolean =
        phase == LinkPhase.READY && now - readyAt >= LISTEN_MS && now >= quietUntil

    private val navOnRadio: Boolean get() = unverified != null && IqubeKind.NAV_TEXT.onRadio && IqubeKind.NAV_CONTROL.onRadio

    private fun setCall(cue: CallCue?) {
        val ringing = cue != null && cue.state.phase == CallPhase.RINGING
        if (!ringing) { callText = null; callUntil = 0L; callRing = null; pushCluster(); return }
        val text = cue.callerName?.takeIf { it.isNotBlank() } ?: cue.state.display?.takeIf { it.isNotBlank() } ?: "Incoming call"
        // K3: the shell re-pushes the same ring on every phone event; only a new ring re-arms the 60 s.
        // A ring is its start time (the caller text when the phone gives none).
        val start = cue.state.startedAt
        val sameRing = callRing?.let { (s, t) -> if (start != 0L) s == start else t == text } == true
        when {
            !sameRing -> { callRing = start to text; callText = text; callUntil = timers.now() + CALL_MAX_MS; callSentAt = 0L }
            // The name resolved mid-ring: show it at once, within the same 60 s.
            callText != null && text != callText -> { callRing = start to text; callText = text; callSentAt = 0L }
        }
        pushCluster()
    }

    private fun setMusic(cue: MusicCue?) {
        musicLine = cue?.takeIf { it.playing }?.let { IqubeCodec.musicLine(it.title, it.artist) }?.takeIf { it.isNotEmpty() }
        pushCluster()
    }

    private fun setMessage(cue: MessageCue?) {
        if (cue == null || cue.sender.isBlank()) return
        pendingMessage = cue
        pushCluster()
    }

    private fun setNav(cue: NavCue?) {
        // K7: the shell re-pushes the cue on every phone event; an identical cue is not a Maps update
        // (it neither refreshes the 60 s stale rule nor restarts the 3 s cadence).
        if (cue != null && cue == navInput) return
        val now = timers.now()
        val previous = navCue
        navInput = cue
        navCue = cue
        if (cue == null) { pairCancel?.invoke(); pairCancel = null; return }
        navUpdatedAt = now
        // A new step goes out at once; a distance-only update waits for the 3 s cadence.
        if (previous == null || previous.maneuver != cue.maneuver || previous.road != cue.road) navSentAt = 0L
        pushCluster()
    }

    /** Sends what is due, nav first (K8). Called on every cue change and once a second. */
    private fun pushCluster() {
        val now = timers.now()
        if (!canSendContent(now)) return
        // K7 / C9: the nav pair every 3 s while guidance is active; dropped after 60 s without a Maps update.
        val nav = navCue
        if (nav != null && now - navUpdatedAt > NAV_STALE_MS) { navCue = null; events.log("Directions stopped: no Maps update for ${NAV_STALE_MS / 1000} s (K7)") }
        else if (nav != null && navOn && navOnRadio && !sweepRunning && now - navSentAt >= NAV_REPEAT_MS) sendNavPair(nav, now)
        // K3: on ring, then every 2 s, for at most 60 s.
        val caller = callText
        if (caller != null && now > callUntil) callText = null
        else if (caller != null && callsOn && now - callSentAt >= CALL_REPEAT_MS) {
            if (enqueue(IqubeCodec.call(caller), ClusterChannel.CALL)) callSentAt = now
        }
        // K4: once per unique card, repeats suppressed for 30 s. Sender only; no names in the log.
        pendingMessage?.let { cue ->
            pendingMessage = null
            val line = IqubeCodec.messageLine(cue)
            messageSentAt.entries.removeAll { now - it.value >= MESSAGE_REPEAT_MS }
            if (messagesOn && line !in messageSentAt && enqueue(IqubeCodec.message(cue), ClusterChannel.MESSAGE)) {
                messageSentAt[line] = now
                events.log("Message card sent (${cue.appLabel})")
            }
        }
        // K5: once per track while playing (and again after a reconnect); not over a ringing call.
        val music = musicLine
        if (musicOn && music != null && music != musicSentLine && callText == null) {
            if (enqueue(IqubeCodec.music(music, null), ClusterChannel.MUSIC)) musicSentLine = music
        }
        // K6: place line every 10 s, only when switched on and allowed on the radio.
        val place = placeText
        val placeFrames = unverified?.takeIf { IqubeKind.PLACE.onRadio }
        if (placeLine && place != null && placeFrames != null && now - placeSentAt >= PLACE_REPEAT_MS) {
            if (enqueue(placeFrames.place(place), null)) placeSentAt = now
        }
    }

    /** C7 then C8 400 ms later (C9). No confirmed arrow (C13) = no pair at all. */
    private fun sendNavPair(cue: NavCue, now: Long) {
        val frames = unverified ?: return
        val arrow = IqubeArrows.code(cue.maneuver)
        if (arrow == null) {
            if (navNoArrowLogged != cue.maneuver) { navNoArrowLogged = cue.maneuver; events.log("No confirmed iQube arrow for ${cue.maneuver}: directions not sent (C13)") }
            return
        }
        val road = cue.road?.trim()?.takeIf { it.isNotEmpty() } ?: cue.maneuver.name.lowercase().replace('_', ' ')
        navSentAt = now
        if (!enqueue(frames.navText(road), ClusterChannel.NAV, nav = true)) return
        val control = frames.navControl(cue.toTurnM ?: 0, cue.remainingMin ?: 0, cue.remainingM ?: 0, arrow, IqubeCodec.fits(road)) // C10
        val attempt = generation
        pairCancel?.invoke()
        pairCancel = timers.schedule(NAV_PAIR_GAP_MS) { pairCancel = null; if (attempt == generation) enqueue(control, ClusterChannel.NAV, nav = true) }
    }

    private fun feedOf(channel: ClusterChannel): ClusterFeed {
        if (phase != LinkPhase.READY) return ClusterFeed.UNAVAILABLE
        val (on, active) = when (channel) {
            ClusterChannel.NAV -> { if (!navOnRadio) return ClusterFeed.UNAVAILABLE; navOn to (navCue != null) }
            ClusterChannel.CALL -> callsOn to (callText != null)
            ClusterChannel.MUSIC -> musicOn to (musicLine != null)
            ClusterChannel.MESSAGE -> messagesOn to (channel in outcome)
        }
        return when {
            !on -> ClusterFeed.OFF
            !active -> ClusterFeed.IDLE
            // A written frame is the most the iQube reports: it never acknowledges content, so never SHOWING.
            else -> outcome[channel] ?: ClusterFeed.SENDING
        }
    }

    // ================================================================ writes (K8)

    /** Queues [frame] after IqubeProfile.writes.checked(); false when refused or not READY. */
    private fun enqueue(frame: ByteArray, channel: ClusterChannel?, nav: Boolean = false): Boolean {
        if (phase != LinkPhase.READY) return false
        val kind = IqubeCodec.kindOf(frame)
        val checked = try {
            profile.writes.checked(OutFrame(IqubeProfile.WRITE, frame)).bytes
        } catch (_: IllegalArgumentException) {
            events.log("Not sent: ${kind?.let { "${it.name} (${it.row})" } ?: "unknown frame"} may not reach the scooter")
            return false
        }
        (if (nav) navLane else queue).addLast(Pending(checked, channel))
        pump()
        return true
    }

    private fun pump() {
        while (inFlight == null && phase == LinkPhase.READY) {
            val next = navLane.pollFirst() ?: queue.pollFirst() ?: return
            val link = transport ?: return
            events.frame('>', next.bytes)
            if (!link.write(IqubeProfile.SERVICE, IqubeProfile.WRITE, next.bytes)) {
                next.channel?.let { outcome[it] = ClusterFeed.REJECTED }
                events.log("iQube write did not start")
                continue
            }
            writesThisLink++
            inFlight = next
            val attempt = generation
            writeWatchdog = timers.schedule(WRITE_TIMEOUT_MS) {
                if (attempt == generation && inFlight === next) {
                    writeWatchdog = null
                    inFlight = null
                    next.channel?.let { outcome[it] = ClusterFeed.REJECTED }
                    events.log("iQube write timed out")
                    pump()
                }
            }
        }
    }

    private fun written(status: Int) {
        val done = inFlight ?: return
        inFlight = null
        writeWatchdog?.invoke(); writeWatchdog = null
        val ok = status == GattTransport.SUCCESS
        done.channel?.let { outcome[it] = if (ok) ClusterFeed.SENDING else ClusterFeed.REJECTED }
        if (!ok) events.log("iQube write ${IqubeCodec.kindOf(done.bytes)?.row ?: "?"} failed (GATT $status)")
        pump()
    }

    // ================================================================ diagnostics: ARROW_SWEEP (C13)

    /**
     * Tester-started only (the screen shows the warning first): one nav pair per code 0..63, labelled
     * "Arrow N", every [SWEEP_STEP_MS], with the scooter parked and the ignition off. Returns null when
     * started, else why not. Stops by itself when the ignition comes on or the link ends.
     */
    fun startArrowSweep(): String? {
        if (!navOnRadio) return "Not available yet: iQube direction frames are not confirmed on a real scooter"
        if (phase != LinkPhase.READY) return "Connect the scooter first"
        if (decoder.ignitionOn != false) return "Park the scooter and switch the ignition off first"
        if (sweepRunning) return null
        sweepCode = IqubeArrows.SWEEP_CODES.first
        events.log("Arrow sweep started (codes ${IqubeArrows.SWEEP_CODES.first}..${IqubeArrows.SWEEP_CODES.last})")
        sweepStep()
        return null
    }

    fun stopArrowSweep() {
        if (!sweepRunning) return
        stopSweep()
        events.log("Arrow sweep stopped")
    }

    private fun stopSweep() {
        sweepCancel?.invoke(); sweepCancel = null
        sweepCode = -1
    }

    private fun sweepStep() {
        val code = sweepCode
        val frames = unverified
        if (frames == null || code !in IqubeArrows.SWEEP_CODES || phase != LinkPhase.READY || decoder.ignitionOn != false) {
            stopSweep()
            events.log(if (code > IqubeArrows.SWEEP_CODES.last) "Arrow sweep done" else "Arrow sweep stopped (link or ignition)")
            return
        }
        val label = "Arrow $code"
        enqueue(frames.navText(label), ClusterChannel.NAV, nav = true)
        val control = frames.navControl(0, 0, 0, code, IqubeCodec.fits(label))
        val attempt = generation
        timers.schedule(NAV_PAIR_GAP_MS) { if (attempt == generation && sweepRunning) enqueue(control, ClusterChannel.NAV, nav = true) }
        events.log("Arrow sweep: code $code sent; note what the cluster shows")
        sweepCode = code + 1
        sweepCancel = timers.schedule(SWEEP_STEP_MS) { sweepCancel = null; if (sweepRunning) sweepStep() }
    }

    companion object {
        const val TICK_MS = 1_000L
        /** S3. */
        const val CONNECT_TIMEOUT_MS = 15_000L
        /** S4 / U2: no writes at all for this long after READY. */
        const val LISTEN_MS = 5_000L
        /** K1. */
        const val HEARTBEAT_MS = 2_000L
        /** K2 / H2. */
        const val QUIET_AFTER_HELLO_MS = 3_000L
        /** K3. */
        const val CALL_REPEAT_MS = 2_000L
        const val CALL_MAX_MS = 60_000L
        /** K4. */
        const val MESSAGE_REPEAT_MS = 30_000L
        /** K6. */
        const val PLACE_REPEAT_MS = 10_000L
        /** K7 / C9. */
        const val NAV_REPEAT_MS = 3_000L
        const val NAV_STALE_MS = 60_000L
        const val NAV_PAIR_GAP_MS = 400L
        /** K9. */
        const val LIVENESS_MS = 10_000L
        /** K10. */
        const val EARLY_DROP_MS = 5_000L
        const val STORM_DROPS = 3
        const val STORM_BACKOFF_MS = 60_000L
        /** K11: N minutes after ignition off (and no charging) the link ends. */
        const val PARKED_MS = 10 * 60_000L
        /** Same window as the Hero link's reconnect policy (about 2 minutes). */
        const val RECONNECT_WINDOW_MS = 120_000L
        val RECONNECT_DELAYS_MS = longArrayOf(2_000L, 4_000L, 8_000L, 15_000L)
        const val WRITE_TIMEOUT_MS = 3_000L
        const val SWEEP_STEP_MS = 5_000L

        /**
         * S3 timeout: nothing answered at this address. The scooter may be off, away, on another address
         * (U12) or held by the official app (S8, U10), so the hint is conditional.
         */
        val NOT_REACHED = "Couldn't reach the scooter. Check that it is on and nearby. If ${IqubeProfile.copy.officialAppName} is open, close it: the scooter takes one app at a time."
        /** S8 / U10: one central at a time. */
        val SINGLE_CLIENT_HINT = "${IqubeProfile.copy.closeOfficialApp}: the scooter takes one app at a time."
        /** K10. */
        const val STORM = "Unplug the charger or switch the ignition off"
        const val RECONNECT_FAILED = "Couldn't reconnect to the scooter"
    }
}
