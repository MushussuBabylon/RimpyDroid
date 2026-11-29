package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

/** Reading the mods a RimWorld save was made with, and setting them against what is installed. Pure JVM. */
class SaveGameTests {

    private fun save(
        ids: List<String>,
        names: List<String> = ids,
        steam: List<String> = ids.map { "0" },
        version: String = "1.5.4297 rev1066",
    ): ByteArray {
        fun li(xs: List<String>) = xs.joinToString("") { "<li>${XmlUtil.escape(it)}</li>" }
        return """<?xml version="1.0" encoding="utf-8"?>
<savegame>
<meta>
<gameVersion>$version</gameVersion>
<modIds>${li(ids)}</modIds>
<modNames>${li(names)}</modNames>
<modSteamIds>${li(steam)}</modSteamIds>
</meta>
<game><huge/></game>
</savegame>""".toByteArray(Charsets.UTF_8)
    }

    private fun mod(id: String, workshopId: Long? = null, official: Boolean = false): ModEntry = ModEntry(
        dir = File("/fake/$id"),
        meta = ModMeta(
            name = id, authors = "", packageId = id, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = emptyList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = if (official) ModSource.OFFICIAL else ModSource.LOCAL,
        workshopId = workshopId, installedManifest = null, lastModified = 1000L, previewFile = null,
    )

    @Test
    fun theModListAndVersionAreRead() {
        val info = SaveGame.parse(save(listOf("Ludeon.RimWorld", "Brrainz.Harmony", "x.local"), listOf("Core", "Harmony", "Local"), listOf("0", "2009463077", "0")))
        assertNotNull(info)
        info!!
        assertEquals("1.5", info.shortVersion)
        assertEquals(listOf("ludeon.rimworld", "brrainz.harmony", "x.local"), info.mods.map { it.id })
        assertEquals(listOf("Core", "Harmony", "Local"), info.mods.map { it.name })
        assertEquals(listOf(null, 2009463077L, null), info.mods.map { it.workshopId })
    }

    @Test
    fun namesWithMarkupAreUnescaped() {
        val info = SaveGame.parse(save(listOf("x.a"), listOf("Tom & <Jerry>")))!!
        assertEquals("Tom & <Jerry>", info.mods[0].name)
    }

    @Test
    fun aFileThatIsNotASaveGivesNothing() {
        assertNull(SaveGame.parse("hello".toByteArray()))
        assertNull(SaveGame.parse("<savegame><meta><gameVersion>1.5</gameVersion></meta></savegame>".toByteArray()))
        assertNull(SaveGame.parse(ByteArray(0)))
        assertNull(SaveGame.parse("<xml><meta><modIds><li>a</li></modIds></meta></xml>".toByteArray()))
    }

    @Test
    fun onlyTheHeadOfAHugeFileIsRead() {
        val head = save(listOf("x.a"))
        val huge = head + ByteArray(3 * 1024 * 1024) { 'x'.code.toByte() }
        val read = SaveGame.readHead(ByteArrayInputStream(huge))
        assertEquals(SaveGame.HEAD_BYTES, read.size)
        assertEquals(listOf("x.a"), SaveGame.parse(read)!!.mods.map { it.id })
    }

    @Test
    fun theComparisonTellsActiveDisabledMissingAndExtra() {
        val info = SaveGame.parse(save(listOf("ludeon.rimworld", "x.a", "x.b", "x.c"), steam = listOf("0", "111", "222", "0")))!!
        val installed = listOf(mod("ludeon.rimworld", official = true), mod("x.a", 111L), mod("x.b", 222L), mod("x.extra"))
        val c = SaveGame.compare(info, installed, listOf("ludeon.rimworld", "x.a", "x.extra"), skipOfficial = false)
        assertEquals(
            listOf(SaveModState.ACTIVE, SaveModState.ACTIVE, SaveModState.DISABLED, SaveModState.MISSING),
            c.entries.map { it.state },
        )
        assertEquals(listOf("x.extra"), c.extraActive)
        assertFalse(c.sameOrder)
        assertEquals(listOf("x.b"), c.disabled.map { it.mod.id })
        assertEquals(listOf("x.c"), c.missing.map { it.mod.id })
        assertTrue(c.downloadableIds.isEmpty())
        assertEquals(listOf("x.c"), c.notDownloadable.map { it.mod.id })
    }

    @Test
    fun missingModsWithAWorkshopIdCanBeDownloaded() {
        val info = SaveGame.parse(save(listOf("x.a", "x.b", "x.c"), steam = listOf("111", "222", "222")))!!
        val c = SaveGame.compare(info, emptyList(), emptyList(), skipOfficial = false)
        assertEquals(listOf(111L, 222L), c.downloadableIds)
        assertTrue(c.notDownloadable.isEmpty())
    }

    @Test
    fun theGameItselfIsNotMissingWhenTheAppCannotSeeIt() {
        val info = SaveGame.parse(save(listOf("ludeon.rimworld", "ludeon.rimworld.royalty", "x.a")))!!
        val seen = SaveGame.compare(info, listOf(mod("x.a")), listOf("x.a"), skipOfficial = true)
        assertEquals(listOf(SaveModState.GAME, SaveModState.GAME, SaveModState.ACTIVE), seen.entries.map { it.state })
        assertTrue(seen.missing.isEmpty())
        assertTrue(seen.sameOrder)
        val unseen = SaveGame.compare(info, listOf(mod("x.a")), listOf("x.a"), skipOfficial = false)
        assertEquals(2, unseen.missing.size)
    }

    @Test
    fun theSameModsInTheSameOrderAreTheSame() {
        val info = SaveGame.parse(save(listOf("x.a", "x.b")))!!
        val mods = listOf(mod("x.a"), mod("x.b"))
        assertTrue(SaveGame.compare(info, mods, listOf("x.a", "x.b"), skipOfficial = false).sameOrder)
        assertFalse(SaveGame.compare(info, mods, listOf("x.b", "x.a"), skipOfficial = false).sameOrder)
    }

    @Test
    fun aListAndCollectionCanBeMadeFromTheSave() {
        val info = SaveGame.parse(save(listOf("ludeon.rimworld", "x.a", "x.b", "x.c"), listOf("Core", "A", "B", "C"), listOf("0", "111", "0", "111")))!!
        val list = SaveGame.toList("From save", info, 99L)
        assertEquals("From save", list.name)
        assertEquals(listOf("ludeon.rimworld", "x.a", "x.b", "x.c"), list.packageIds)
        assertEquals(listOf(111L), list.workshopIds)
        assertEquals("1.5", list.gameVersion)
        assertEquals(99L, list.savedAt)
        assertEquals(listOf(CollectionMember(111L, "A")), SaveGame.collectionMembers(info))
    }
}
