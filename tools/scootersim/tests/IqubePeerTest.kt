package dev.codesurgen.ruta.scootersim

import dev.codesurgen.ruta.IqubeCodec
import dev.codesurgen.ruta.IqubeTimers
import dev.codesurgen.ruta.MessageCue
import dev.codesurgen.ruta.SimIqube
import dev.codesurgen.ruta.SimIqubeVariant
import java.util.UUID

/*
 * The sim's iQube (Ruta's SimIqube behind the GATT-server seam) against Ruta's IqubeCodec. Spec
 * rows: G1-G3, S8, S11, F1-F3, C3-C5, N1. Run with `bash tools/scootersim/build.sh --test`.
 */

private class Timers : IqubeTimers {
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

private class Link : PeerLink {
    val sent = ArrayList<Pair<UUID, ByteArray>>()
    var dropped = 0
    override fun send(characteristic: UUID, value: ByteArray) { sent += characteristic to value.copyOf() }
    override fun drop() { dropped++ }
}

private fun check(condition: Boolean, message: () -> String) { if (!condition) throw AssertionError(message()) }

fun main() {
    val timers = Timers()
    val logs = ArrayList<String>()
    val peer = IqubePeer(timers, SimIqubeVariant.RIDE, { logs += it })
    val link = Link()

    // G1-G3, name-only advert (D1, D3), nothing of Hero's.
    check(peer.services.single().uuid == SimIqube.SERVICE) { "G1" }
    check(peer.services.single().characteristics.map { it.uuid }.toSet() == setOf(SimIqube.NOTIFY, SimIqube.WRITE)) { "G2/G3" }
    check(peer.advertisedService == null && peer.name.startsWith("TVSiQUBE")) { "advert" }

    check(peer.onConnect(link)) { "connect" }
    check(!peer.onConnect(Link())) { "S8: second central accepted" }
    peer.onSubscribed(SimIqube.NOTIFY, true)
    timers.advance(3_000)
    val frames = link.sent.filter { it.first == SimIqube.NOTIFY }.map { it.second }
    check(frames.size >= 8) { "S11 stream: ${frames.size}" }
    check(frames.all { IqubeCodec.parse(it) != null }) { "F1-F3: a frame Ruta drops" }

    // Ruta's encoders: accepted and decoded, nothing flagged.
    check(peer.onWrite(SimIqube.WRITE, IqubeCodec.call("Asha")) == 0) { "call" }
    check(peer.onWrite(SimIqube.WRITE, IqubeCodec.message(MessageCue("SMS", "Asha"))) == 0) { "message" }
    check(peer.onWrite(SimIqube.WRITE, IqubeCodec.music("Blue Sky", "Nila")) == 0) { "music" }
    check(peer.onWrite(SimIqube.WRITE, IqubeCodec.heartbeat(9, 5, 30)) == 0) { "clock" }
    val shown = peer.display.joinToString("\n")
    for (expected in listOf("Call: Asha", "Message: SMS: Asha", "Music: Blue Sky - Nila", "Clock 9:05:30 AM"))
        check(expected in shown) { "display lacks '$expected':\n$shown" }
    check(logs.count { it.startsWith("RX ") } == 4 && logs.none { "!!" in it }) { "frame log: $logs" }

    // A never-send DataId (N1) is recorded as a violation.
    val bad = ByteArray(20).also { it[0] = 0x5B; it[1] = 0xF1.toByte(); it[19] = 0xFF.toByte() }
    peer.onWrite(SimIqube.WRITE, bad)
    check(logs.last().contains("N1")) { "N1 not flagged: ${logs.last()}" }

    // Disconnect: nothing more is sent.
    peer.onDisconnected()
    val total = link.sent.size
    timers.advance(5_000)
    check(link.sent.size == total) { "sent after disconnect" }

    // S9 variant drops the link about 1.5 s after connect.
    val storm = IqubePeer(timers, SimIqubeVariant.CHARGER_STORM, { })
    val stormLink = Link()
    storm.onConnect(stormLink)
    timers.advance(2_000)
    check(stormLink.dropped == 1) { "S9 drop" }
    println("IqubePeerTest: ok (${frames.size} frames streamed in 3 s)")
}
