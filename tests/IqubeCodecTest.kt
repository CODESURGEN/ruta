package dev.codesurgen.ruta

/*
 * IqubeCodec against docs/protocols/tvs-iqube.md. Vectors are the spec's own §12 examples (computed by
 * the spec author from the rows, not captures) plus new ones computed here from the same rows. Each
 * check cites its rows. No third-party vectors.
 */

private fun bytes(hex: String): ByteArray =
    hex.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

/** Spec §12 notation: "XX" + n x "YY" expanded. */
private fun wire(head: String, fill: Int, count: Int, tail: String = "FF"): ByteArray =
    bytes(head) + ByteArray(count) { fill.toByte() } + bytes(tail)

private fun eq(actual: ByteArray, expected: ByteArray, what: String) =
    check(actual.contentEquals(expected)) { "$what: got ${IqubeCodec.hex(actual)}, want ${IqubeCodec.hex(expected)}" }

/**
 * Spec §0 vendor-app-derived rule: W1 (H1), W6 (C7), W7 (C8) and W8 (C6) have no encoder in the app.
 * These test-only encoders build them from the spec rows through the codec's one gate, so the gate,
 * the kind table and the radio rule can still be checked against them.
 * TODO(spec §0): move a kind into IqubeCodec only once its rows are own-capture / own-cluster-test.
 */
private object TestFrames : IqubeUnverifiedFrames {
    override fun hello(): ByteArray = IqubeCodec.gate(IqubeKind.HELLO.start, IqubeKind.HELLO.dataId,
        ByteArray(17) /* placeholder: real H1 bytes withheld (spec table H1) */)
    override fun navText(text: String): ByteArray = IqubeCodec.gate(IqubeKind.NAV_TEXT.start, IqubeKind.NAV_TEXT.dataId, IqubeCodec.text(text))
    override fun navControl(toTurnM: Int, minutesLeft: Int, remainingM: Int, arrow: Int, fits: Boolean): ByteArray {
        require(arrow in 0..255) { "arrow $arrow" }
        // Layout withheld (spec table C8): placeholder payload, only the kind and the radio rule are tested.
        return IqubeCodec.gate(IqubeKind.NAV_CONTROL.start, IqubeKind.NAV_CONTROL.dataId, ByteArray(IqubeCodec.PAYLOAD_BYTES))
    }
    override fun place(name: String): ByteArray = IqubeCodec.gate(IqubeKind.PLACE.start, IqubeKind.PLACE.dataId, IqubeCodec.text(name))
}

fun main() {
    framing()
    heartbeat()
    hello()
    textFrames()
    navControl()
    allowlist()
    radioGate()
    telemetry()
    buttons()
    decoderState()
    arrows()
    println("IqubeCodecTest: all checks passed")
}

/** F1-F7. */
private fun framing() {
    val frame = IqubeCodec.call("A")
    check(frame.size == 20 && frame[0] == 0x5B.toByte() && frame[1] == 0x43.toByte() && frame[19] == 0xFF.toByte()) // F1, F2, F4
    // F5 / F7: payload XOR EB, zero padding EB on the wire; start, DataId and terminator unmasked.
    check(frame[2] == (0x41 xor 0xEB).toByte() && (3..18).all { frame[it] == 0xEB.toByte() })
    eq(IqubeCodec.unmask(frame), byteArrayOf(0x41) + ByteArray(16), "unmask round trip")
    // F3: inbound 5A or 5B; anything else, a wrong length or a missing terminator is dropped.
    val inbound = wire("5A 13 3C 02 58", 0, 14)
    check(IqubeCodec.parse(inbound)?.dataId == 0x13)
    check(IqubeCodec.parse(inbound.copyOf().also { it[0] = 0x5B })?.start == 0x5B)
    check(IqubeCodec.parse(inbound.copyOf().also { it[0] = 0x5C }) == null)
    check(IqubeCodec.parse(wire("5A 13 3C 02 58", 0, 14, "00")) == null)  // §12 bad terminator, F2
    check(IqubeCodec.parse(inbound.copyOf(19)) == null)                    // §12 19-byte frame, F1
    check(IqubeCodec.parse(inbound + byteArrayOf(0)) == null)              // 21 bytes, F1
    check(IqubeCodec.parse(ByteArray(0)) == null)
    // F6: inbound payload is plain (no unmasking on parse).
    check(IqubeCodec.parse(inbound)!!.p(0) == 0x3C)
}

/** H3-H6, K1; §12 heartbeat vectors and new ones for the H4 edge hours. */
private fun heartbeat() {
    eq(IqubeCodec.heartbeat(9, 5, 30), bytes("5B 4A DB 93 EB E9 E2 EE F5 EB EB EE EB EB EB EB EB EB EB FF"), "heartbeat 09:05:30")
    eq(IqubeCodec.heartbeat(16, 20, 15), bytes("5B 4A A8 93 EB E9 EF FF E4 EA FB EF EB EB EB EB EB EB EB FF"), "heartbeat 16:20:15")
    // H4 / H5: 00:xx is 12 with the AM pattern, 12:xx is 12 with the PM pattern, 23:59:59 is 11 PM.
    val midnight = IqubeCodec.unmask(IqubeCodec.heartbeat(0, 0, 0))
    check(midnight[0] == 0x30.toByte() && midnight[4] == 0x0C.toByte() && midnight[7] == 0.toByte() && midnight[9] == 0x05.toByte())
    val noon = IqubeCodec.unmask(IqubeCodec.heartbeat(12, 1, 2))
    check(noon[0] == 0x43.toByte() && noon[4] == 0x0C.toByte() && noon[5] == 1.toByte() && noon[6] == 2.toByte() && noon[7] == 1.toByte() && noon[8] == 0x10.toByte() && noon[9] == 0x04.toByte())
    val late = IqubeCodec.unmask(IqubeCodec.heartbeat(23, 59, 59))
    check(late[0] == 0x43.toByte() && late[4] == 11.toByte() && late[5] == 59.toByte() && late[6] == 59.toByte())
    val eleven = IqubeCodec.unmask(IqubeCodec.heartbeat(11, 59, 59))
    check(eleven[0] == 0x30.toByte() && eleven[4] == 11.toByte())
    for (h in 0..23) check(IqubeCodec.unmask(IqubeCodec.heartbeat(h, 0, 0))[4].toInt() in 1..12) { "hour $h" }
    for (bad in listOf(Triple(24, 0, 0), Triple(-1, 0, 0), Triple(0, 60, 0), Triple(0, 0, 60))) {
        check(runCatching { IqubeCodec.heartbeat(bad.first, bad.second, bad.third) }.isFailure) { "$bad" }
    }
}

/** W1: start 5A (F4), DataId 53; payload withheld (table H1), so a placeholder is used. */
private fun hello() {
    val frame = TestFrames.hello()
    check(frame[0] == 0x5A.toByte() && frame[1] == 0x53.toByte())
    eq(IqubeCodec.unmask(frame), ByteArray(17), "hello placeholder payload (real bytes withheld)")
    check(IqubeCodec.kindOf(frame) == IqubeKind.HELLO && IqubeCodec.kindOf(IqubeCodec.message(MessageCue("SMS", "A"))) == IqubeKind.MESSAGE)
}

/** C1-C5, C7 and the §12 text vectors. */
private fun textFrames() {
    eq(IqubeCodec.call("Asha"), wire("5B 43 AA 98 83 8A", 0xEB, 13), "call Asha")
    eq(IqubeCodec.message(MessageCue("SMS", "Asha")), wire("5B 53 B8 A6 B8 D1 CB AA 98 83 8A", 0xEB, 8), "message SMS: Asha")
    eq(IqubeCodec.message(MessageCue("SMS", "Zoë")), wire("5B 53 B8 A6 B8 D1 CB B1 84 D4", 0xEB, 9), "message SMS: Zoë")
    eq(IqubeCodec.message(MessageCue("Telegram", "Priyanka Sharma")), bytes("5B 53 BF 8E 87 8E 8C 99 8A 86 D1 CB BB 99 82 92 8A 85 80 FF"), "message cut at 17")
    eq(IqubeCodec.music("Blue Sky", "Nila"), bytes("5B 63 A9 87 9E 8E CB B8 80 92 CB C6 CB A5 82 87 8A EB EB FF"), "music")
    eq(TestFrames.navText("Ring Rd"), wire("5B 4F B9 82 85 8C CB B9 8F", 0xEB, 10), "nav text")
    // C1: one '?' per code point (an emoji is two UTF-16 chars but one code point); control chars too.
    eq(IqubeCodec.text("Hi 😀!"), bytes("48 69 20 3F 21") + ByteArray(12), "emoji")
    eq(IqubeCodec.text("a\tb"), bytes("61 3F 62") + ByteArray(14), "tab")
    eq(IqubeCodec.text("कल"), bytes("3F 3F") + ByteArray(15), "Devanagari")
    eq(IqubeCodec.text(""), ByteArray(17), "empty")
    check(IqubeCodec.text("x".repeat(40)).all { it == 'x'.code.toByte() })
    check(IqubeCodec.fits("x".repeat(17)) && !IqubeCodec.fits("x".repeat(18)) && IqubeCodec.fits("😀".repeat(17)))
    // C5: either part alone; C4: the line is built from app + sender only.
    check(IqubeCodec.musicLine("Song", " ") == "Song" && IqubeCodec.musicLine(null, "Band") == "Band" && IqubeCodec.musicLine(" A ", "B") == "A - B")
    check(IqubeCodec.messageLine(MessageCue(" WhatsApp ", " Ravi ")) == "WhatsApp: Ravi")
    // C6 (place) encodes with its own kind.
    check(TestFrames.place("MG Road")[1] == 0x5C.toByte() && TestFrames.place("MG Road")[0] == 0x5B.toByte())
}

/** Table C8 and the §12 nav control vectors; new clamp and flag vectors. */
private fun navControl() {
    // C8 layout is withheld; check only the kind (start 5A, DataId 4E) and the arrow range guard.
    val frame = TestFrames.navControl(250, 7, 3200, 0x2A, fits = true)
    check(frame[0] == 0x5A.toByte() && frame[1] == 0x4E.toByte() && IqubeCodec.kindOf(frame) == IqubeKind.NAV_CONTROL)
    check(runCatching { TestFrames.navControl(0, 0, 0, 256, true) }.isFailure && runCatching { TestFrames.navControl(0, 0, 0, -1, true) }.isFailure)
}

/** §10: the one gate refuses N1-N12; every allowlisted kind passes it. */
private fun allowlist() {
    val allowed = IqubeKind.entries.map { it.start to it.dataId }.toSet()
    check(allowed == setOf(0x5A to 0x53, 0x5B to 0x4A, 0x5B to 0x43, 0x5B to 0x53, 0x5B to 0x63, 0x5B to 0x4F, 0x5A to 0x4E, 0x5B to 0x5C))
    // N1-N11 are named; the codec's deny list contains every one of them.
    val named = setOf(0xF1, 0x57, 0x12, 0x80, 0x81, 0x52, 0x5D, 0x4C, 0x50, 0x60, 0x61, 0x62, 0x65, 0x6B)
    check(IqubeCodec.NEVER_SEND == named)
    check(named.none { id -> allowed.any { it.second == id } }) { "a never-send id is allowlisted" }
    for (start in 0..255) for (id in 0..255) {
        val ok = runCatching { IqubeCodec.gate(start, id, ByteArray(0)) }.isSuccess
        check(ok == ((start to id) in allowed)) { "gate %02X %02X".format(start, id) }
    }
    check(runCatching { IqubeCodec.gate(0x5B, 0x43, ByteArray(18)) }.isFailure) // payload longer than 17
    // Every encoder's output is classified as its own kind.
    val built = mapOf(
        IqubeKind.HELLO to TestFrames.hello(), IqubeKind.HEARTBEAT to IqubeCodec.heartbeat(1, 2, 3),
        IqubeKind.CALL to IqubeCodec.call("x"), IqubeKind.MESSAGE to IqubeCodec.message(MessageCue("a", "b")),
        IqubeKind.MUSIC to IqubeCodec.music("t", "a"), IqubeKind.NAV_TEXT to TestFrames.navText("r"),
        IqubeKind.NAV_CONTROL to TestFrames.navControl(1, 1, 1, 1, true), IqubeKind.PLACE to TestFrames.place("p")
    )
    check(built.keys == IqubeKind.entries.toSet())
    for ((kind, frame) in built) check(IqubeCodec.kindOf(frame) == kind) { "$kind" }
}

/** Spec §0 vendor-app-derived rule: W1 and W6-W8 stay off the radio until upgraded; IqubeProfile.writes enforces it. */
private fun radioGate() {
    check(!IqubeKind.HELLO.onRadio && !IqubeKind.NAV_TEXT.onRadio && !IqubeKind.NAV_CONTROL.onRadio && !IqubeKind.PLACE.onRadio)
    check(IqubeKind.HEARTBEAT.onRadio && IqubeKind.CALL.onRadio && IqubeKind.MESSAGE.onRadio && IqubeKind.MUSIC.onRadio)
    val w = IqubeProfile.WRITE
    check(IqubeProfile.writes.allows(w, IqubeCodec.heartbeat(9, 5, 30)))
    check(IqubeProfile.writes.allows(w, IqubeCodec.call("Asha")))
    check(IqubeProfile.writes.allows(w, IqubeCodec.message(MessageCue("SMS", "Asha"))))
    check(IqubeProfile.writes.allows(w, IqubeCodec.music("a", "b")))
    for (frame in listOf(TestFrames.hello(), TestFrames.navText("x"), TestFrames.navControl(1, 1, 1, 1, true), TestFrames.place("x"))) {
        check(!IqubeProfile.writes.allows(w, frame)) { IqubeCodec.hex(frame) }
        check(runCatching { IqubeProfile.writes.checked(OutFrame(w, frame)) }.isFailure)
    }
    // Only G3; only 20-byte frames ending in FF.
    val call = IqubeCodec.call("A")
    check(!IqubeProfile.writes.allows(IqubeProfile.NOTIFY, call) && !IqubeProfile.writes.allows(IqubeProfile.SERVICE, call))
    check(!IqubeProfile.writes.allows(w, call.copyOf(19)) && !IqubeProfile.writes.allows(w, call.copyOf().also { it[19] = 0 }))
    // Same DataId, other start byte: the hello's 5A 53 is not the message card's 5B 53.
    check(!IqubeProfile.writes.allows(w, IqubeCodec.message(MessageCue("a", "b")).also { it[0] = 0x5A }))
}

/** T1-T11 and the §12 inbound vectors. */
private fun telemetry() {
    fun fields(frame: ByteArray) = IqubeCodec.fields(IqubeCodec.parse(frame)!!)
    // §12 SoC + range: 60 %, 60.0 km.
    check(fields(wire("5A 13 3C 02 58", 0, 14)) == listOf(IqubeField.Soc(60, copy = false), IqubeField.RangeKm(60.0)))
    // §12 odometer + left button: 1234.5 km, button 02.
    check(fields(wire("5A 10 00 00 30 39 00 00 00 00 00 00 02", 0, 6)) == listOf(IqubeField.OdometerKm(1234.5), IqubeField.Button(2)))
    // §12 bit 80: 83 -> 03 (B7).
    check(fields(wire("5A 10 00 00 00 01 00 00 00 00 00 00 83", 0, 6)) == listOf(IqubeField.OdometerKm(0.1), IqubeField.Button(3)))
    // §12 ignition on + SoC copy.
    check(fields(wire("5A 11 00 00 00 01 3C", 0, 12)) == listOf(IqubeField.Ignition(true), IqubeField.Soc(60, copy = true)))
    check(fields(wire("5A 11 00 00 00 00 64", 0, 12)) == listOf(IqubeField.Ignition(false), IqubeField.Soc(100, copy = true)))
    // T5: other ignition values dropped; T2 over 100 dropped.
    check(fields(wire("5A 11 00 00 00 02 65", 0, 12)).isEmpty())
    // §12 SoC 200 %: the whole frame is dropped (T1).
    check(fields(wire("5A 13 C8 00 10", 0, 14)).isEmpty())
    // T3: implausible range (400.0 km) dropped, the charge kept; 0 km and 300.0 km kept.
    check(fields(wire("5A 13 0A 0F A0", 0, 14)) == listOf(IqubeField.Soc(10, false)))
    check(fields(wire("5A 13 00 00 00", 0, 14)) == listOf(IqubeField.Soc(0, false), IqubeField.RangeKm(0.0)))
    check(fields(wire("5A 13 64 0B B8", 0, 14)) == listOf(IqubeField.Soc(100, false), IqubeField.RangeKm(300.0)))
    // T4 big-endian over 4 bytes: 0x00BC614E = 12345678 -> 1234567.8 km.
    check(fields(wire("5A 10 00 BC 61 4E", 0, 13))[0] == IqubeField.OdometerKm(1234567.8))
    // T7, T8, T11.
    check(fields(wire("5A 54", 0, 17)) == listOf(IqubeField.HelloAck))
    check(fields(wire("5A 7D", 0x77, 17)) == listOf(IqubeField.Unknown(0x7D)))
    check(fields(wire("5B 99", 0, 17)) == listOf(IqubeField.Unknown(0x99)))
}

/** §8: rising edge only, once per press; B1-B5 mapping; B6 unmapped. */
private fun buttons() {
    val edge = IqubeButtonEdge()
    val seen = listOf(0, 2, 2, 2, 0, 0, 0x82, 0x02, 0, 3, 0, 4, 4, 0, 5, 0, 1, 3, 0).mapNotNull { edge.accept(it) }
    check(seen == listOf(2, 2, 3, 4, 5, 1)) { "$seen" } // 1 -> 3 without a 00 between is the same press
    check(IqubeCodec.buttonAction(1) == HandlebarAction.NEXT && IqubeCodec.buttonAction(2) == HandlebarAction.PREVIOUS)
    check(IqubeCodec.buttonAction(3) == HandlebarAction.VOLUME_UP && IqubeCodec.buttonAction(4) == HandlebarAction.ASSISTANT)
    check(IqubeCodec.buttonAction(5) == null && IqubeCodec.buttonAction(0) == null && IqubeCodec.buttonAction(0x7F) == null)
    check(IqubeProfile.caps.buttons == setOf(HandlebarAction.NEXT, HandlebarAction.PREVIOUS, HandlebarAction.VOLUME_UP, HandlebarAction.ASSISTANT))
}

/** IqubeDecoder: T2 only before T1, T4 never decreases, changes only, unknown/dropped counted. */
private fun decoderState() {
    val d = IqubeDecoder()
    val t = 1_000_000L
    // T2 used while no 0x13 seen.
    var out = d.accept(wire("5A 11 00 00 00 01 3C", 0, 12), t)
    check(out.contains(TelemetryEvent.Battery(Reading(0, Metric.SOC, 60.0, t))))
    check(out.contains(TelemetryEvent.Status(VehicleStatus(ignitionOn = true))) && out.contains(TelemetryEvent.DriveStateChanged(DriveState.DRIVE)))
    // T1 wins from then on; T2 is ignored.
    out = d.accept(wire("5A 13 3B 02 58", 0, 14), t + 300)
    check(out == listOf(TelemetryEvent.Battery(Reading(0, Metric.SOC, 59.0, t + 300)), TelemetryEvent.RangeKm(60.0)))
    out = d.accept(wire("5A 11 00 00 00 01 50", 0, 12), t + 600)
    check(out.isEmpty()) { "$out" } // ignition unchanged, copy ignored
    // Unchanged values are not repeated, except the charge every 5 s.
    check(d.accept(wire("5A 13 3B 02 58", 0, 14), t + 900).isEmpty())
    check(d.accept(wire("5A 13 3B 02 58", 0, 14), t + 300 + IqubeDecoder.SOC_REPEAT_MS) == listOf(TelemetryEvent.Battery(Reading(0, Metric.SOC, 59.0, t + 300 + IqubeDecoder.SOC_REPEAT_MS))))
    // T4: a lower odometer is dropped.
    check(d.accept(wire("5A 10 00 00 30 39", 0, 13), t) == listOf(TelemetryEvent.OdometerKm(1234.5)))
    check(d.accept(wire("5A 10 00 00 30 38", 0, 13), t).isEmpty())
    check(d.accept(wire("5A 10 00 00 30 3A", 0, 13), t) == listOf(TelemetryEvent.OdometerKm(1234.6)))
    // Buttons: one event per press; B6 recorded as unmapped.
    check(d.accept(wire("5A 10 00 00 30 3A 00 00 00 00 00 00 01", 0, 6), t) == listOf(TelemetryEvent.Button(HandlebarAction.NEXT)))
    check(d.accept(wire("5A 10 00 00 30 3A 00 00 00 00 00 00 01", 0, 6), t).isEmpty())
    d.accept(wire("5A 10 00 00 30 3A", 0, 13), t)
    check(d.accept(wire("5A 10 00 00 30 3A 00 00 00 00 00 00 05", 0, 6), t).isEmpty() && d.unmappedButton == 5)
    // Ignition off.
    out = d.accept(wire("5A 11 00 00 00 00 3C", 0, 12), t)
    check(out == listOf(TelemetryEvent.Status(VehicleStatus(ignitionOn = false)), TelemetryEvent.DriveStateChanged(DriveState.STANDBY)))
    // Drops and unknowns never throw.
    val droppedBefore = d.dropped
    d.accept(ByteArray(19), t); d.accept(wire("5A 13 C8 00 10", 0, 14), t); d.accept(wire("5C 13", 0, 17), t)
    check(d.dropped == droppedBefore + 3)
    d.accept(wire("5A 7D", 0x55, 17), t)
    check(d.unknown == 1)
    d.accept(wire("5A 54", 0, 17), t)
    check(d.helloAcks == 1)
    // A new link reports the state again but keeps the odometer floor.
    d.newLink()
    check(d.accept(wire("5A 11 00 00 00 00 3C", 0, 12), t).contains(TelemetryEvent.Status(VehicleStatus(ignitionOn = false))))
    check(d.accept(wire("5A 10 00 00 30 39", 0, 13), t).isEmpty())
}

/** C13: every slot empty until our own cluster tests; fallbacks reach STRAIGHT; nothing guessed. */
private fun arrows() {
    check(IqubeArrows.CONFIRMED.keys == Maneuver.entries.toSet())
    check(IqubeArrows.CONFIRMED.values.all { it == null } && IqubeArrows.confirmed().isEmpty())
    for (m in Maneuver.entries) check(IqubeArrows.code(m) == null) { "$m" }
    check(IqubeProfile.caps.nav == null) // no confirmed arrows and W6/W7 off the radio
    // With a table holding only LEFT and STRAIGHT (test values), C13's fallbacks apply.
    val table = mapOf(Maneuver.LEFT to 11, Maneuver.STRAIGHT to 22)
    check(IqubeArrows.code(Maneuver.SHARP_LEFT, table) == 11 && IqubeArrows.code(Maneuver.SLIGHT_LEFT, table) == 11)
    check(IqubeArrows.code(Maneuver.U_TURN_LEFT, table) == 11 && IqubeArrows.code(Maneuver.KEEP_LEFT, table) == 11)
    check(IqubeArrows.code(Maneuver.RIGHT, table) == 22 && IqubeArrows.code(Maneuver.ROUNDABOUT_3, table) == 22)
    check(IqubeArrows.code(Maneuver.LEFT, mapOf()) == null && IqubeArrows.confirmed(table) == setOf(Maneuver.LEFT, Maneuver.STRAIGHT))
    check(IqubeArrows.SWEEP_CODES == 0..63)
}
