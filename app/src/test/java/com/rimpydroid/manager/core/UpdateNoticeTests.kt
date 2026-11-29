package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateNoticeTests {

    private fun p(id: Long, name: String = "m$id", latest: String = "1") = PendingUpdate(id, name, latest)

    @Test
    fun nothingToSayWhenThereAreNoUpdates() {
        assertFalse(UpdateNotice.shouldNotify(emptyList(), null))
    }

    @Test
    fun theFirstTimeThereIsSomethingToSay() {
        assertTrue(UpdateNotice.shouldNotify(listOf(p(1)), null))
    }

    @Test
    fun theSameUpdatesAreNotAnnouncedTwiceWhateverTheOrder() {
        val a = listOf(p(1), p(2), p(3))
        val sig = UpdateNotice.signature(a)
        assertFalse(UpdateNotice.shouldNotify(a, sig))
        assertFalse(UpdateNotice.shouldNotify(a.reversed(), sig))
    }

    @Test
    fun aNewVersionOrAnotherModIsAnnouncedAgain() {
        val sig = UpdateNotice.signature(listOf(p(1, latest = "10")))
        assertTrue(UpdateNotice.shouldNotify(listOf(p(1, latest = "11")), sig))
        assertTrue(UpdateNotice.shouldNotify(listOf(p(1, latest = "10"), p(2)), sig))
    }

    @Test
    fun theNameDoesNotChangeTheSignature() {
        assertEquals(UpdateNotice.signature(listOf(p(1, "A"))), UpdateNotice.signature(listOf(p(1, "B"))))
        assertNotEquals(UpdateNotice.signature(listOf(p(1))), UpdateNotice.signature(listOf(p(2))))
    }

    @Test
    fun theHeadlineShowsTheFirstFewNamesAndCountsTheRest() {
        val list = (1L..5L).map { p(it, "mod$it") }
        val (names, more) = UpdateNotice.headline(list)
        assertEquals(listOf("mod1", "mod2", "mod3"), names)
        assertEquals(2, more)
        assertEquals(0, UpdateNotice.headline(list.take(2)).second)
    }
}
