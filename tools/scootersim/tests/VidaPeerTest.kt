package dev.codesurgen.ruta.scootersim

import dev.codesurgen.ruta.CallerInfo
import dev.codesurgen.ruta.HardControlEvent
import dev.codesurgen.ruta.HardControlFrame
import dev.codesurgen.ruta.IqubeTimers
import dev.codesurgen.ruta.MapsNavigationParser
import dev.codesurgen.ruta.MusicInfo
import dev.codesurgen.ruta.MusicMeta
import dev.codesurgen.ruta.NavFrame
import dev.codesurgen.ruta.NavTurn
import dev.codesurgen.ruta.PhoneStatus
import dev.codesurgen.ruta.ReadingRules
import dev.codesurgen.ruta.SimRide
import dev.codesurgen.ruta.Tcu
import dev.codesurgen.ruta.TcuCallState
import dev.codesurgen.ruta.TcuParser
import java.time.LocalDateTime
import java.util.UUID

/*
 * Cross-check: the sim's Hero TCU (decoded on its own from docs/protocols/hero-vida.md) against
 * Ruta's own encoders and parsers in TcuProtocol.kt. Run with `bash tools/scootersim/build.sh --test`.
 */

/** Virtual-time main-thread timers. */
private class FakeTimers : IqubeTimers {
    var time = 1_000L
    private var seq = 0
    private val tasks = sortedMapOf<Pair<Long, Int>, () -> Unit>(compareBy<Pair<Long, Int>> { it.first }.thenBy { it.second })
    override fun now() = time
    override fun schedule(delayMs: Long, task: () -> Unit): () -> Unit {
        val key = (time + delayMs) to seq++
        tasks[key] = task
        return { tasks.remove(key) }
    }
    fun advance(ms: Long) {
        val end = time + ms
        while (true) {
            val key = tasks.keys.firstOrNull()?.takeIf { it.first <= end } ?: break
            val task = tasks.remove(key)!!
            time = key.first
            task()
        }
        time = end
    }
}

private class FakeLink : PeerLink {
    val sent = ArrayList<Pair<UUID, ByteArray>>()
    var dropped = false
    override fun send(characteristic: UUID, value: ByteArray) { sent += characteristic to value.copyOf() }
    override fun drop() { dropped = true }
    fun on(uuid: UUID) = sent.filter { it.first == uuid }.map { it.second }
}

private fun check(condition: Boolean, message: () -> String) { if (!condition) throw AssertionError(message()) }

fun main() {
    val timers = FakeTimers()
    val logs = ArrayList<String>()
    val peer = VidaPeer(timers, { logs += it })
    val link = FakeLink()

    // Same UUIDs as Ruta's Tcu; service two is absent and nothing in 0x0201-0x0203 is offered.
    val all = peer.services.flatMap { s -> s.characteristics.map { it.uuid } }
    check(peer.services.none { it.uuid == Tcu.COMMAND_SERVICE }) { "service two offered" }
    check(all.none { it in (0x0201..0x0203).map(::uuid16) }) { "0x0201-0x0203 offered" }
    check(peer.services.any { it.uuid == Tcu.INFO_SERVICE } && peer.services.any { it.uuid == Tcu.ICBT_SERVICE }) { "services" }
    for (needed in listOf(Tcu.TCU_INFO, Tcu.OS_INFO, Tcu.PHONE_HEARTBEAT, Tcu.TCU_HEARTBEAT, Tcu.VEHICLE_STATE, Tcu.STATS_REQUEST,
            Tcu.STATS_UPDATE, Tcu.PHONE_STATE, Tcu.CALLER_INFO, Tcu.NAV_INFO, Tcu.MUSIC_INFO, Tcu.MUSIC_META, Tcu.ICBT_CONTROL, Tcu.VOICE_ASSIST))
        check(needed in all) { "missing $needed" }
    check(peer.name.startsWith("HMC_") && peer.advertisedService == Tcu.INFO_SERVICE) { "advert" }

    check(peer.onConnect(link)) { "connect" }
    check(!peer.onConnect(FakeLink())) { "second central accepted" }

    // Reads parse with Ruta's parsers.
    val info = TcuParser.info(peer.onRead(Tcu.TCU_INFO)!!)!!
    check(info.firmware == "0.2.88" && info.bleProtocol == "1.0.0") { "info $info" }
    check(TcuParser.vehicleState(peer.onRead(Tcu.VEHICLE_STATE)!!, 0)!!.ignitionOn == SimRide.at(0).ignitionOn) { "vehicle state" }

    // Heartbeat: TCU counter, Ruta's stage-A first reply (always 1) and its replies (value + 1) are accepted.
    peer.onSubscribed(Tcu.TCU_HEARTBEAT, true)
    check(peer.onWrite(Tcu.PHONE_HEARTBEAT, Tcu.heartbeat(1)) == Att.SUCCESS && peer.problems == 0) { "stage-A heartbeat flagged: $logs" }
    val beat = link.on(Tcu.TCU_HEARTBEAT).last()
    check(peer.onWrite(Tcu.PHONE_HEARTBEAT, Tcu.heartbeat(Tcu.heartbeatValue(beat) + 1)) == Att.SUCCESS) { "heartbeat write" }
    check(peer.problems == 0) { "heartbeat flagged: $logs" }

    // Stats: Ruta's request, then BMS frames Ruta's parser reads, averaging to the scripted charge.
    peer.onSubscribed(Tcu.STATS_UPDATE, true)
    peer.onWrite(Tcu.STATS_REQUEST, Tcu.statsRequest(Tcu.TAG_BMS, true, 200))
    timers.advance(2_000)
    val frames = link.on(Tcu.STATS_UPDATE)
    check(frames.size >= 3) { "BMS stream: ${frames.size}" }
    val bms = TcuParser.bms(frames.last())!!
    check(bms.soc == SimRide.at(timers.time - 1_000).socPercent * 100) { "soc ${bms.soc}" }
    check((bms.pack1Soc + bms.pack2Soc) / 2 == bms.soc) { "pack average" }
    // SOE follows SOC, so Ruta's sleeping-pack rule keeps both packs (Home shows F and R).
    check(!ReadingRules.asleep(bms.pack1Soc / 100.0, bms.pack1Soe / 100.0) && !ReadingRules.asleep(bms.pack2Soc / 100.0, bms.pack2Soe / 100.0)) { "packs asleep: $bms" }
    peer.onWrite(Tcu.STATS_REQUEST, Tcu.statsRequest(Tcu.TAG_BMS, false, 0))
    val count = link.on(Tcu.STATS_UPDATE).size
    timers.advance(2_000)
    check(link.on(Tcu.STATS_UPDATE).size == count) { "stream did not stop" }

    // Cluster writes: Ruta's encoders decode to what was sent.
    peer.onWrite(Tcu.OS_INFO, byteArrayOf(Tcu.OS_ANDROID))
    peer.onWrite(Tcu.PHONE_STATE, PhoneStatus(80, 3, 16, 20, 15, callState = TcuCallState.INCOMING, smsCount = 2).encode())
    peer.onWrite(Tcu.CALLER_INFO, CallerInfo.forCall("Asha", null)!!.encode())
    peer.onWrite(Tcu.NAV_INFO, NavFrame(true, NavTurn.LEFT, 250, NavTurn.STRAIGHT, 17, 5, 3200, 12, "Ring Rd").encode())
    peer.onWrite(Tcu.MUSIC_INFO, MusicInfo(active = true, playing = true, volume = 6, elapsedPercent = 40).encode())
    peer.onWrite(Tcu.MUSIC_META, MusicMeta("Blue Sky", "Nila").encode())
    check(peer.problems == 0) { "cluster writes flagged: ${peer.frames()}" }
    val shown = peer.display.joinToString("\n")
    for (expected in listOf("16:20:15", "call incoming", "unread 2", "Caller: Asha", "left in 250 m onto \"Ring Rd\"", "5:05 PM",
            "playing, volume 6/10, 40 %", "Blue Sky · Nila"))
        check(expected in shown) { "display lacks '$expected':\n$shown" }
    // Wrong length is flagged, unknown characteristic refused.
    peer.onWrite(Tcu.NAV_INFO, ByteArray(5))
    check(peer.problems == 1) { "short nav not flagged" }
    check(peer.onWrite(Tcu.TCU_INFO, ByteArray(1)) == Att.WRITE_NOT_PERMITTED) { "read-only written" }

    // Handlebar: an indication Ruta's parser maps to the pressed key.
    check(!peer.press("next")) { "press without subscription" }
    peer.onSubscribed(Tcu.ICBT_CONTROL, true)

    // A Go-style display needs the arrow and distance even when Maps supplies no road name.
    val cue = checkNotNull(MapsNavigationParser.parse("120 m · Turn right", null, null, null, null, null))
    val frame = cue.frame(LocalDateTime.of(2026, 1, 1, 12, 0))
    check(peer.onWrite(Tcu.NAV_INFO, frame.encode()) == Att.SUCCESS) { "turn rejected" }
    check(peer.display.any { it.startsWith("Nav: right in 120 m ") }) { "wrong turn: ${peer.display}" }
    check(peer.onWrite(Tcu.NAV_INFO, NavFrame.EXIT.encode()) == Att.SUCCESS) { "exit rejected" }
    check(peer.display.none { it.startsWith("Nav:") }) { "stale turn after exit" }

    val keys = mapOf("next" to HardControlEvent.MUSIC_NEXT, "previous" to HardControlEvent.MUSIC_PREVIOUS,
        "play" to HardControlEvent.MUSIC_PLAY_PAUSE, "mute" to HardControlEvent.MUSIC_MUTE,
        "volup" to HardControlEvent.MUSIC_VOLUME_UP, "voldown" to HardControlEvent.MUSIC_VOLUME_DOWN,
        "accept" to HardControlEvent.CALL_ACCEPT, "reject" to HardControlEvent.CALL_REJECT, "voice" to HardControlEvent.VOICE_START)
    for ((name, event) in keys) {
        check(peer.press(name)) { "press $name" }
        val events = HardControlFrame.parse(link.on(Tcu.ICBT_CONTROL).last())!!.events
        check(events == listOf(event)) { "$name decodes to $events" }
    }
    check(HardControlFrame.parse(VidaPeer.NO_ACTION)!!.events.isEmpty()) { "no-action frame" }

    // Scripted ride: ignition comes on, vehicle state notifies, scripted presses arrive while riding.
    peer.onSubscribed(Tcu.VEHICLE_STATE, true)
    val pressesBefore = link.on(Tcu.ICBT_CONTROL).size
    timers.advance(SimRide.RIDE_START_MS + 60_000)
    check(link.on(Tcu.VEHICLE_STATE).any { TcuParser.vehicleState(it, 0)!!.ignitionOn }) { "ignition never on" }
    check(link.on(Tcu.ICBT_CONTROL).size - pressesBefore == VidaPeer.SCRIPTED.size) { "scripted presses ${link.on(Tcu.ICBT_CONTROL).size - pressesBefore}" }
    check(link.on(Tcu.TCU_HEARTBEAT).size > 10) { "heartbeats" }

    // Disconnect stops every timer.
    peer.onDisconnected()
    val total = link.sent.size
    timers.advance(60_000)
    check(link.sent.size == total) { "sent after disconnect" }
    println("VidaPeerTest: ok (${peer.writes} writes decoded)")
}
