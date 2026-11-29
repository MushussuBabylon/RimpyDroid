package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a failed download waits for the network and is tried again. Pure JVM. */
class ResumePolicyTests {

    @Test
    fun thePauseGrowsAndStopsGrowing() {
        assertEquals(5_000L, ResumePolicy.pauseMs(0))
        assertEquals(10_000L, ResumePolicy.pauseMs(1))
        assertEquals(60_000L, ResumePolicy.pauseMs(4))
        assertEquals(60_000L, ResumePolicy.pauseMs(50))
        assertEquals(5_000L, ResumePolicy.pauseMs(-3))
    }

    @Test
    fun aDropOfTheNetworkIsWaitedFor() {
        // the network is down now
        assertTrue(ResumePolicy.looksLikeDrop(retryable = true, noConnection = false, networkUp = false, lostDuringRun = false, hadProgress = false))
        // the network was lost while it downloaded and is back
        assertTrue(ResumePolicy.looksLikeDrop(retryable = true, noConnection = false, networkUp = true, lostDuringRun = true, hadProgress = false))
        // it had downloaded something before the connection broke
        assertTrue(ResumePolicy.looksLikeDrop(retryable = true, noConnection = false, networkUp = true, lostDuringRun = false, hadProgress = true))
        assertTrue(ResumePolicy.looksLikeDrop(retryable = false, noConnection = true, networkUp = false, lostDuringRun = false, hadProgress = false))
    }

    @Test
    fun aPlainFailureIsNotWaitedFor() {
        // Steam cannot be reached on a network that never dropped, from the first try: the person is told
        assertFalse(ResumePolicy.looksLikeDrop(retryable = false, noConnection = true, networkUp = true, lostDuringRun = false, hadProgress = false))
        assertFalse(ResumePolicy.looksLikeDrop(retryable = true, noConnection = false, networkUp = true, lostDuringRun = false, hadProgress = false))
        // a failure that cannot pass (the item is gone) is never waited for, whatever the network does
        assertFalse(ResumePolicy.looksLikeDrop(retryable = false, noConnection = false, networkUp = false, lostDuringRun = true, hadProgress = true))
    }

    @Test
    fun waitingGivesUpAfterTwoHours() {
        assertFalse(ResumePolicy.giveUp(0))
        assertFalse(ResumePolicy.giveUp(ResumePolicy.GIVE_UP_AFTER_MS - 1))
        assertTrue(ResumePolicy.giveUp(ResumePolicy.GIVE_UP_AFTER_MS))
    }
}
