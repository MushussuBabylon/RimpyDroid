package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import com.rimpydroid.manager.ui.Translations
import kotlin.random.Random

/** The list of mods marked with the "+" in the Steam browser, to be downloaded together. Pure JVM. */
class DownloadListTests {

    @Test
    fun modsAreAddedInTheOrderTheyWereMarked() {
        var list = emptyList<Long>()
        for (id in listOf(30L, 10L, 20L)) list = DownloadList.add(list, id)
        assertEquals(listOf(30L, 10L, 20L), list)
    }

    @Test
    fun aModIsOnTheListOnlyOnce() {
        val list = listOf(1L, 2L)
        assertSame(list, DownloadList.add(list, 2L))
        assertEquals(listOf(1L, 2L, 3L), DownloadList.add(DownloadList.add(list, 3L), 3L))
    }

    @Test
    fun anIdThatIsNotAWorkshopIdIsNotAdded() {
        val list = listOf(5L)
        assertSame(list, DownloadList.add(list, 0L))
        assertSame(list, DownloadList.add(list, -7L))
        assertFalse(DownloadList.valid(0L))
        assertTrue(DownloadList.valid(2009463077L))
    }

    @Test
    fun theListIsFullAtTheLimitAndAnotherModIsRefused() {
        var list = emptyList<Long>()
        for (i in 1..DownloadList.MAX) list = DownloadList.add(list, i.toLong())
        assertEquals(DownloadList.MAX, list.size)
        assertTrue(DownloadList.isFull(list))
        assertSame(list, DownloadList.add(list, 9_999L))
        // a mod that is on it can still be taken off, and then another one fits
        val less = DownloadList.remove(list, 1L)
        assertFalse(DownloadList.isFull(less))
        assertEquals(DownloadList.MAX, DownloadList.add(less, 9_999L).size)
    }

    @Test
    fun removingAModThatIsNotThereChangesNothing() {
        val list = listOf(1L, 2L, 3L)
        assertSame(list, DownloadList.remove(list, 4L))
        assertEquals(listOf(1L, 3L), DownloadList.remove(list, 2L))
    }

    @Test
    fun theButtonIsASwitch() {
        var list = emptyList<Long>()
        list = DownloadList.toggle(list, 7L)
        assertEquals(listOf(7L), list)
        list = DownloadList.toggle(list, 8L)
        assertEquals(listOf(7L, 8L), list)
        list = DownloadList.toggle(list, 7L)
        assertEquals(listOf(8L), list)
        list = DownloadList.toggle(list, 8L)
        assertEquals(emptyList<Long>(), list)
    }

    @Test
    fun theListIsNeverChangedInPlace() {
        val original = listOf(1L, 2L)
        val copy = original.toList()
        DownloadList.add(original, 3L)
        DownloadList.remove(original, 1L)
        DownloadList.toggle(original, 2L)
        DownloadList.restore(original, listOf(9L))
        assertEquals(copy, original)
    }

    // ---- what Download downloads ----------------------------------------------------------------------

    @Test
    fun downloadTakesTheListAndTheOpenModOnce() {
        assertEquals(listOf(1L, 2L, 3L), DownloadList.toDownload(listOf(1L, 2L), 3L))
        // the open mod is on the list too: it is not downloaded twice, and the order of the list is kept
        assertEquals(listOf(1L, 2L), DownloadList.toDownload(listOf(1L, 2L), 1L))
        assertEquals(listOf(1L, 2L), DownloadList.toDownload(listOf(1L, 2L), null))
        assertEquals(listOf(9L), DownloadList.toDownload(emptyList(), 9L))
        assertEquals(emptyList<Long>(), DownloadList.toDownload(emptyList(), null))
    }

    @Test
    fun downloadLeavesOutWhatIsNotAnId() {
        assertEquals(listOf(4L), DownloadList.toDownload(listOf(0L, -1L, 4L), 0L))
    }

    // ---- giving the mods back --------------------------------------------------------------------------

    @Test
    fun modsThatCouldNotBeHandedOverComeBackFirstAndNothingIsLost() {
        // the person marked 5 and 6 while the lookup of 1, 2, 3 was running, and it failed
        assertEquals(listOf(1L, 2L, 3L, 5L, 6L), DownloadList.restore(listOf(5L, 6L), listOf(1L, 2L, 3L)))
        // a mod that was marked again meanwhile is on the list once
        assertEquals(listOf(1L, 2L, 3L, 6L), DownloadList.restore(listOf(2L, 6L), listOf(1L, 2L, 3L)))
        assertEquals(listOf(1L), DownloadList.restore(emptyList(), listOf(1L)))
    }

    @Test
    fun restoringNeverGoesPastTheLimit() {
        val back = (1..DownloadList.MAX).map { it.toLong() }
        val now = (1000L..1010L).toList()
        val result = DownloadList.restore(now, back)
        assertEquals(DownloadList.MAX, result.size)
        assertEquals(back, result)
    }

    // ---- what goes to the page -------------------------------------------------------------------------

    @Test
    fun thePageGetsOnlyNumbers() {
        assertEquals("[]", DownloadList.toScriptArray(emptyList()))
        assertEquals("[2009463077]", DownloadList.toScriptArray(listOf(2009463077L)))
        assertEquals("[1,2,3]", DownloadList.toScriptArray(listOf(1L, 0L, 2L, -5L, 3L)))
    }

    @Test
    fun anySequenceOfTapsKeepsTheListValid() {
        val random = Random(11)
        var list = emptyList<Long>()
        repeat(5000) {
            val id = random.nextLong(-3, 160)
            list = when (random.nextInt(3)) {
                0 -> DownloadList.add(list, id)
                1 -> DownloadList.remove(list, id)
                else -> DownloadList.toggle(list, id)
            }
            assertTrue(list.size <= DownloadList.MAX)
            assertEquals(list.size, list.toSet().size)
            assertTrue(list.all { DownloadList.valid(it) })
        }
    }

    @Test
    fun everyTextOfTheDownloadListIsTranslatedAndKeepsItsPlaceholders() {
        val tables = Translations.build()
        val texts = mapOf(
            "Add to the download list" to emptyList<String>(),
            "Remove from the download list" to emptyList(),
            "Download ({0})" to listOf("{0}"),
            "Download list: {0}" to listOf("{0}"),
            "Download list: {0}, and this mod" to listOf("{0}"),
            "Tap + on a mod to add it to the download list, or open a mod to download it." to emptyList(),
            "The download list is full ({0} mods). Download these first." to listOf("{0}"),
        )
        for ((english, marks) in texts) {
            for (code in Translations.CODES) {
                val text = tables.getValue(code)[english]
                assertTrue("$code is missing: $english", text != null)
                for (m in marks) assertTrue("$code: $english", text!!.contains(m))
            }
        }
    }
}
