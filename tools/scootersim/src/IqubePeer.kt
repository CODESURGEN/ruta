package dev.codesurgen.ruta.scootersim

import dev.codesurgen.ruta.IqubeTimers
import dev.codesurgen.ruta.SimIqube
import dev.codesurgen.ruta.SimIqubeVariant
import dev.codesurgen.ruta.SimLink
import java.util.UUID

/*
 * A simulated TVS iQube on a real radio. Clean room: the protocol source is
 * docs/protocols/tvs-iqube.md only, through Ruta's pure SimIqube (which reads that spec on its own,
 * independent of IqubeCodec). This class only adapts it to the GATT server: G1-G3 (spec G1-G4), no
 * pairing (S1), one central (S8), the scripted ride at about 3 Hz (S11), and every received frame
 * decoded and checked against F1-F7, H1-H6, C1-C8 and N1-N12.
 */
class IqubePeer(
    private val timers: IqubeTimers,
    val variant: SimIqubeVariant,
    private val log: (String) -> Unit
) : ScooterPeer {
    /** The address field is only used by SimIqube's own advert model; the radio's address is the phone's. */
    private val sim = SimIqube(timers, variant, address = "00:00:00:00:00:00", name = SimIqube.NAME)
    private var link: PeerLink? = null
    private var logged = 0

    override val mode: String get() = variant.key
    override val name: String = SimIqube.NAME            // D1 (synthetic suffix)
    override val advertisedService: UUID? = null          // D3 unknown: name only, like SimIqube
    override val services: List<SimService> = sim.table.map { (service, chars) ->
        SimService(service, chars.map { SimChar(it.uuid, it.properties) })
    }

    override fun onConnect(link: PeerLink): Boolean {
        val bridge = object : SimLink {
            override fun notify(characteristic: UUID, value: ByteArray) = link.send(characteristic, value)
            override fun drop(status: Int) { log("iQube drops the link (status $status, S9)"); link.drop() }
        }
        val status = sim.onConnect(bridge)
        if (status != 0) { log("Refused a second central (S8)"); return false }
        this.link = link
        return true
    }

    override fun onSubscribed(characteristic: UUID, enabled: Boolean) {
        if (!enabled) return
        sim.onSubscribed(characteristic)
        if (characteristic == SimIqube.NOTIFY) log("Central subscribed to G2; ${if (sim.streaming) "streaming" else "silent until a clock frame (U2)"}")
    }

    /** G2 and G3 are not readable (spec §3). */
    override fun onRead(characteristic: UUID): ByteArray? = null

    override fun onWrite(characteristic: UUID, value: ByteArray): Int {
        val status = sim.onWrite(characteristic, value)
        if (characteristic != SimIqube.WRITE) {
            log("Write to ${characteristic.toString().take(8)} refused: not G3 · ${hex(value)}")
            return status
        }
        // Every frame SimIqube recorded since the last write, decoded, with any spec rule it breaks.
        val frames = sim.received
        val fresh = (sim.receivedCount - logged).coerceAtMost(frames.size)
        logged = sim.receivedCount
        for (frame in frames.takeLast(fresh)) log("RX ${frame.line()} · ${hex(frame.bytes)}")
        return status
    }

    override fun onDisconnected() {
        link = null
        sim.onDisconnected()
    }

    override fun stop() { if (sim.connected) sim.onDisconnected(); link = null }

    override val status: String get() = sim.summary

    override val display: List<String>
        get() = with(sim.display) {
            listOfNotNull(
                clock?.let { "Clock $it" }, call?.let { "Call: $it" }, message?.let { "Message: $it" },
                music?.let { "Music: $it" }, navText?.let { "Nav text: $it" }, nav?.let { "Nav: $it" }, place?.let { "Place: $it" }
            ).ifEmpty { listOf("(nothing received yet)") }
        }

    override fun frames(): List<String> = sim.frameLog()
}
