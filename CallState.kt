package dev.codesurgen.ruta

/*
 * The phone call as Ruta models it. Moved unchanged from PhoneBridge.kt into this pure file (no
 * android.*) so brand-neutral cluster cues (Vehicle.kt) can use it on the host. Callers pass the
 * clock (SystemClock.elapsedRealtime()) explicitly.
 */

enum class CallPhase { IDLE, RINGING, ACTIVE, ENDED }

/**
 * The phone call as Android reports it (TelephonyManager states, so dialing and talking are both
 * ACTIVE: Android tells apps only "off hook"). Times are elapsedRealtime ms.
 */
data class CallState(
    val phase: CallPhase = CallPhase.IDLE,
    /** Went off-hook without ringing first. */
    val outgoing: Boolean = false,
    val number: String? = null,
    val name: String? = null,
    val startedAt: Long = 0L,
    /** When it went off-hook; 0 while ringing. */
    val connectedAt: Long = 0L,
    val endedAt: Long = 0L
) {
    val inCall: Boolean get() = phase == CallPhase.RINGING || phase == CallPhase.ACTIVE

    /** Contact name when resolved, else the number, else null (private/unknown or no permission). */
    val display: String? get() = name?.takeIf { it.isNotBlank() } ?: number

    fun durationS(now: Long): Int = when {
        connectedAt == 0L -> 0
        phase == CallPhase.ENDED -> ((endedAt - connectedAt) / 1000).toInt().coerceAtLeast(0)
        else -> ((now - connectedAt) / 1000).toInt().coerceAtLeast(0)
    }

    /**
     * What 0x0301 reports: an outgoing call shows
     * OUTGOING for its first tick, then ACTIVE with the time since dialing (Android cannot tell
     * when the other side answers); ENDED is held ~2 s by [PhoneBridge], then NONE.
     */
    fun tcuState(now: Long): TcuCallState = when (phase) {
        CallPhase.IDLE -> TcuCallState.NONE
        CallPhase.RINGING -> TcuCallState.INCOMING
        CallPhase.ENDED -> TcuCallState.ENDED
        CallPhase.ACTIVE -> if (outgoing && now - connectedAt < OUTGOING_HOLD_MS) TcuCallState.OUTGOING else TcuCallState.ACTIVE
    }

    companion object {
        /** An outgoing call shows OUTGOING this long after going off-hook (PhoneBridge.OUTGOING_HOLD_MS). */
        const val OUTGOING_HOLD_MS = 1_500L
    }
}
