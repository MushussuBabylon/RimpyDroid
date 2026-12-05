package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The size check before a download, the biggest mods, sorting by size and recent searches. Pure JVM. */
class SizeAndSortTests {

    private val mb = 1024L * 1024
    private val gb = 1024L * mb

    private fun plan(id: Long, size: Long, update: Boolean = false) =
        DownloadPlan(id, "t$id", File("/fake/$id"), update, null, null, size)

    private fun mod(id: String, name: String = id, official: Boolean = false): ModEntry = ModEntry(
        dir = File("/fake/$id"),
        meta = ModMeta(
            name = name, authors = "", packageId = id, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = emptyList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = if (official) ModSource.OFFICIAL else ModSource.LOCAL,
        workshopId = null, installedManifest = null, lastModified = 1000L, previewFile = null,
    )

    @Test
    fun neededRoomIsMoreThanTheDownload() {
        assertEquals(0L, SizeChecks.neededFor(0))
        assertEquals(0L, SizeChecks.neededFor(-5))
        assertEquals(100 * mb + 25 * mb + 20 * mb, SizeChecks.neededFor(100 * mb))
    }

    @Test
    fun smallBatchesAreNotAskedAbout() {
        val c = SizeChecks.check(listOf(plan(1, 10 * mb), plan(2, 20 * mb)), freeBytes = 10 * gb)
        assertEquals(30 * mb, c.totalBytes)
        assertEquals(2, c.downloads)
        assertTrue(c.fits)
        assertFalse(c.worthAsking)
    }

    @Test
    fun bigBatchesAreAskedAbout() {
        val c = SizeChecks.check(listOf(plan(1, 2 * gb)), freeBytes = 50 * gb)
        assertTrue(c.fits)
        assertTrue(c.worthAsking)
    }

    @Test
    fun aBatchThatDoesNotFitIsAskedAboutEvenWhenSmall() {
        val c = SizeChecks.check(listOf(plan(1, 100 * mb)), freeBytes = 50 * mb)
        assertFalse(c.fits)
        assertTrue(c.worthAsking)
    }

    @Test
    fun updatesAndUnknownSizesCountAsUnknown() {
        val c = SizeChecks.check(listOf(plan(1, 0, update = true), plan(2, 0), plan(3, 5 * mb)), freeBytes = 1 * gb)
        assertEquals(5 * mb, c.totalBytes)
        assertEquals(2, c.unknown)
    }

    @Test
    fun whenTheFreeRoomIsNotKnownItIsAssumedToFit() {
        val c = SizeChecks.check(listOf(plan(1, 10 * gb)), freeBytes = 0)
        assertTrue(c.fits)
        assertTrue(c.worthAsking)
        assertFalse(SizeChecks.check(emptyList(), 0).worthAsking)
    }

    @Test
    fun theBiggestModsComeFirstAndLeaveOutTheGame() {
        val a = mod("x.a", "Alpha")
        val b = mod("x.b", "Beta")
        val c = mod("x.c", "Gamma")
        val core = mod("ludeon.rimworld", "Core", official = true)
        val sizes = mapOf(a.key to 5L * mb, b.key to 9L * mb, c.key to 0L, core.key to 900L * mb)
        val top = ModSizes.biggest(listOf(a, b, c, core), sizes)
        assertEquals(listOf("x.b", "x.a"), top.map { it.first.id })
        assertEquals(listOf(9L * mb, 5L * mb), top.map { it.second })
        assertEquals(1, ModSizes.biggest(listOf(a, b), sizes, n = 1).size)
        assertEquals(14L * mb, ModSizes.total(listOf(a, b, c), sizes))
    }

    private fun row(m: ModEntry, active: Boolean = false, pos: Int = 0) = ModRow(
        id = m.id, key = m.key, mod = m, active = active, position = pos, severity = null, issueCount = 0,
        update = null, duplicate = false, canToggle = true, searchText = m.name.lowercase(),
    )

    @Test
    fun rowsCanBeSortedBySizeOrName() {
        val a = mod("x.a", "alpha")
        val b = mod("x.b", "Bravo")
        val c = mod("x.c", "charlie")
        val rows = listOf(row(c), row(a), row(b))
        val sizes = mapOf(a.key to 1L * mb, c.key to 7L * mb)
        assertEquals(listOf("x.c", "x.a", "x.b"), ModSizes.sortRows(rows, sizes, ModSort.SIZE).map { it.id })
        assertEquals(listOf("x.a", "x.b", "x.c"), ModSizes.sortRows(rows, sizes, ModSort.NAME).map { it.id })
        assertEquals(rows.map { it.id }, ModSizes.sortRows(rows, sizes, ModSort.ORDER).map { it.id })
    }

    @Test
    fun theModsTabHasThreeOrdersAndTheLoadOrderIsTheFirst() {
        assertEquals(listOf("Load order", "Name", "Size"), ModSort.values().map { it.label })
        assertEquals(ModSort.ORDER, ModSort.values().first())
    }

    @Test
    fun recentSearchesKeepTheNewestFirstWithoutDuplicates() {
        var list = emptyList<String>()
        list = RecentSearches.add(list, "  vanilla   expanded ")
        list = RecentSearches.add(list, "combat extended")
        list = RecentSearches.add(list, "VANILLA EXPANDED")
        assertEquals(listOf("VANILLA EXPANDED", "combat extended"), list)
        assertEquals(listOf("c", "b"), RecentSearches.add(listOf("b", "a"), "c", max = 2))
    }

    @Test
    fun linksNumbersAndLongTextAreNotRemembered() {
        val start = listOf("kept")
        assertEquals(start, RecentSearches.add(start, "   "))
        assertEquals(start, RecentSearches.add(start, "123456789"))
        assertEquals(start, RecentSearches.add(start, "https://steamcommunity.com/sharedfiles/filedetails/?id=123456789"))
        assertEquals(start, RecentSearches.add(start, "x".repeat(200)))
    }

    @Test
    fun recentSearchesSurviveTheSettingsFile() {
        val list = listOf("a b", "c")
        assertEquals(list, RecentSearches.decode(RecentSearches.encode(list)))
        assertTrue(RecentSearches.decode(null).isEmpty())
        assertEquals(listOf("a"), RecentSearches.decode("a\n\n  a  \n"))
        assertEquals(listOf("c"), RecentSearches.remove(list, "a b"))
    }
}
