package com.kimjisub.launchpad

/**
 * Decides when a wait for the system to apply a change of its own gives up, from the reads the
 * wait makes of the system's state.
 *
 * A plain deadline counts every second since the change, including the seconds the device spent
 * not answering the read itself. On a busy Android 13 emulator one `dumpsys window displays` took
 * 16 seconds: the wait had read the state once, a second after the change, and gave up on that read
 * although the system applied the change two seconds later. So the time a single read takes beyond
 * [stallMs] is the device not answering and does not count; the time between reads and the first
 * [stallMs] of each read do.
 *
 * The wait gives up once the state it reads has stayed the same for [quietMs] of that counted
 * time: a change that never lands leaves the state where it is and fails as before. A state that
 * keeps changing is the system still applying it, so each change starts that count again, up to
 * [limitMs] of wall-clock time from [start] whatever the reads show.
 */
internal class SystemWait(
    private val start: Long,
    private val quietMs: Long,
    private val limitMs: Long,
    private val stallMs: Long,
) {
    private var lastState: String? = null
    private var lastEnd = start
    private var unchangedMs = 0L
    private var stalledMs = 0L
    private var reads = 0
    private var changes = 0

    /** Whether the state just read differs from the read before it (always true for the first read). */
    var changed = false
        private set

    /**
     * Records a read of [state] that began at [readStart] and returned at [readEnd], both on the
     * clock [start] is on, and returns whether the wait should give up.
     */
    fun giveUpAfter(state: String, readStart: Long, readEnd: Long): Boolean {
        reads++
        val stalled = (readEnd - readStart - stallMs).coerceAtLeast(0)
        stalledMs += stalled
        val counted = readEnd - lastEnd - stalled
        lastEnd = readEnd
        changed = state != lastState
        unchangedMs = when {
            lastState == null -> counted
            changed -> 0L.also { changes++ }
            else -> unchangedMs + counted
        }
        lastState = state
        return unchangedMs >= quietMs || readEnd - start >= limitMs
    }

    /** What the wait saw, for its failure message and log. */
    fun describe(now: Long) =
        "${now - start}ms after the change, the state unchanged for the last ${unchangedMs}ms of it " +
            "(limit ${quietMs}ms), ${stalledMs}ms of it in reads the device took over ${stallMs}ms to answer, " +
            "$reads reads, $changes changes"
}
