package com.rimpydroid.manager.core

/**
 * When a download that failed is put back to wait for the network and tried again by itself, and for how long it
 * waits between tries. A mod that failed for another reason (it is gone from the Workshop, the disk is full) is not
 * waited for: that stays a failure the person sees. Pure JVM.
 */
object ResumePolicy {

    /** A download that has been waiting this long without making progress gives up and shows as failed. */
    const val GIVE_UP_AFTER_MS = 2L * 60 * 60 * 1000

    private val pauses = longArrayOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L)

    /** The pause before try number [resumes] + 1: 5 s, 10 s, 20 s, 40 s, then a minute each time. */
    fun pauseMs(resumes: Int): Long = pauses[resumes.coerceIn(0, pauses.size - 1)]

    /**
     * True when the failure looks like a drop of the network and not like trouble with the mod:
     * it may pass ([retryable] or [noConnection]), and the network is down now ([networkUp] false), was lost while
     * the mod downloaded ([lostDuringRun]), or the mod has downloaded something already or has waited before ([hadProgress]).
     * A first try that cannot reach Steam on a network that never dropped is a plain failure, so that a blocked
     * connection is reported and not waited for.
     */
    fun looksLikeDrop(retryable: Boolean, noConnection: Boolean, networkUp: Boolean, lostDuringRun: Boolean, hadProgress: Boolean): Boolean =
        (retryable || noConnection) && (!networkUp || lostDuringRun || hadProgress)

    /** True when waiting has gone on long enough ([waitedMs] since the first wait without progress). */
    fun giveUp(waitedMs: Long): Boolean = waitedMs >= GIVE_UP_AFTER_MS
}
