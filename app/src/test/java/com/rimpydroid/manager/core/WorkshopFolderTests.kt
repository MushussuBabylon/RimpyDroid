package com.rimpydroid.manager.core

import com.rimpydroid.manager.core.WorkshopFolders.FolderStyle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Folders of new Workshop downloads: "Title_WorkshopId" (default) or "Title", and what must not change. */
class WorkshopFolderTests {

    private lateinit var mods: File

    @Before
    fun setUp() {
        mods = Files.createTempDirectory("wsfolders").toFile()
    }

    @After
    fun tearDown() {
        mods.deleteRecursively()
    }

    private fun item(id: Long, title: String, fileSize: Long = 0L, result: Int = 1, fileType: Int = 0) = WorkshopItem(
        id = id, title = title, description = "", previewUrl = null, fileSize = fileSize, timeUpdated = 0, timeCreated = 0,
        manifest = "1", consumerAppId = 294100, fileType = fileType, subscriptions = 0, tags = emptyList(), children = emptyList(),
        result = result, visibility = 0, banned = false,
    )

    private fun modFolder(name: String, workshopFile: Long? = null, record: Long? = null, about: Boolean = true): File {
        val d = File(mods, name)
        File(d, "About").mkdirs()
        if (about) File(d, "About/About.xml").writeText("<ModMetaData><name>$name</name><packageId>p.$name</packageId></ModMetaData>")
        if (workshopFile != null) File(d, "About/PublishedFileId.txt").writeText(workshopFile.toString())
        if (record != null) InstallInfo.write(d, InstallInfo.Info(record, "1", 1L, name))
        return d
    }

    private fun entry(dir: File, workshopId: Long?) = ModEntry(
        dir = dir,
        meta = ModMeta("n", "", "p.n", "", "", "", listOf("1.6"), emptyList(), emptyList(), emptyList(), emptyList()),
        source = ModSource.LOCAL, workshopId = workshopId, installedManifest = "1", lastModified = 0L, previewFile = null,
    )

    // ---- sanitizing the title ------------------------------------------------------------------------------

    @Test
    fun anOrdinaryTitleIsKept() {
        assertEquals("Better Vanilla Fishing", WorkshopFolders.sanitizeTitle("Better Vanilla Fishing"))
        assertEquals("[1.6] Mod (Fixed) - v2!", WorkshopFolders.sanitizeTitle("[1.6] Mod (Fixed) - v2!"))
    }

    @Test
    fun charactersAFileSystemRefusesBecomeSpaces() {
        assertEquals("Mod The Sequel", WorkshopFolders.sanitizeTitle("Mod: The Sequel"))
        assertEquals("a b c d e f g h i", WorkshopFolders.sanitizeTitle("a/b\\c:d*e?f\"g<h>i"))
        assertEquals("What", WorkshopFolders.sanitizeTitle("What?|"))
        // nothing a folder name must not contain is left
        val out = WorkshopFolders.sanitizeTitle("a/b\\c:d*e?f\"g<h>i|j")
        assertFalse(out.any { it in "\\/:*?\"<>|" })
    }

    @Test
    fun controlAndInvisibleCharactersAreRemoved() {
        assertEquals("A B", WorkshopFolders.sanitizeTitle("A\u0000\u0007B")) // control characters separate
        assertEquals("A B", WorkshopFolders.sanitizeTitle("A\u0000 \u0007 B"))
        assertEquals("AB", WorkshopFolders.sanitizeTitle("A\u200B\u200E\u202EB")) // zero width, left-to-right mark, right-to-left override
        assertEquals("AB", WorkshopFolders.sanitizeTitle("A\u00ADB\uFEFF")) // soft hyphen, byte order mark
        assertEquals("A B", WorkshopFolders.sanitizeTitle("A\n\t\r B"))
        assertEquals("A B", WorkshopFolders.sanitizeTitle("A\u00A0\u2003B")) // no-break and em space
        assertEquals("AB", WorkshopFolders.sanitizeTitle("A\uE000\uFFFDB")) // private use, replacement character
    }

    @Test
    fun theJoinersThatPersianAndEmojiNeedStay() {
        assertEquals("می\u200Cخواهم", WorkshopFolders.sanitizeTitle("می\u200Cخواهم"))
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69"
        assertEquals(family, WorkshopFolders.sanitizeTitle(family))
    }

    @Test
    fun aTitleOfOnlyInvisibleJoinersLeavesNothing() {
        assertEquals("", WorkshopFolders.sanitizeTitle("\u200C\u200D\u200C"))
        assertEquals("123", WorkshopFolders.folderName("\u200D", 123L))
    }

    @Test
    fun spacesAreCollapsedAndTrimmed() {
        assertEquals("A B C", WorkshopFolders.sanitizeTitle("   A    B \t C   "))
    }

    @Test
    fun aDotAtTheStartCannotHideTheFolder() {
        assertEquals("hidden", WorkshopFolders.sanitizeTitle(".hidden"))
        assertEquals("hidden", WorkshopFolders.sanitizeTitle("...hidden..."))
        assertEquals("", WorkshopFolders.sanitizeTitle(".."))
        assertEquals("", WorkshopFolders.sanitizeTitle("."))
        assertFalse(WorkshopFolders.folderName(".secret", 5L).startsWith("."))
        assertFalse(WorkshopFolders.folderName(".secret", 5L, FolderStyle.NAME_ONLY).startsWith("."))
    }

    @Test
    fun trailingDotsSpacesAndSeparatorsAreDropped() {
        assertEquals("Mod", WorkshopFolders.sanitizeTitle("Mod. . "))
        assertEquals("Mod", WorkshopFolders.sanitizeTitle("-_Mod_-"))
    }

    @Test
    fun lettersOfEveryLanguageAndEmojiStay() {
        assertEquals("مود الأسلحة", WorkshopFolders.sanitizeTitle("مود الأسلحة"))
        assertEquals("日本語のMod", WorkshopFolders.sanitizeTitle("日本語のMod"))
        assertEquals("Мод оружия", WorkshopFolders.sanitizeTitle("Мод оружия"))
        assertEquals("Cat 🐱 Mod", WorkshopFolders.sanitizeTitle("Cat 🐱 Mod"))
    }

    @Test
    fun theSameLettersInDifferentUnicodeFormsGiveOneName() {
        val composed = "café"
        val decomposed = "café"
        assertEquals(WorkshopFolders.sanitizeTitle(composed), WorkshopFolders.sanitizeTitle(decomposed))
    }

    @Test
    fun aLoneSurrogateIsDropped() {
        assertEquals("AB", WorkshopFolders.sanitizeTitle("A\uD83DB"))
    }

    @Test
    fun aLongTitleIsCutByCharactersAndByBytesNeverInsideACharacter() {
        val ascii = "x".repeat(300)
        assertEquals(WorkshopFolders.MAX_TITLE_CHARS, WorkshopFolders.sanitizeTitle(ascii).length)
        val cjk = "日".repeat(300) // 3 bytes each
        val c = WorkshopFolders.sanitizeTitle(cjk)
        assertTrue(c.toByteArray(Charsets.UTF_8).size <= WorkshopFolders.MAX_TITLE_BYTES)
        assertEquals(WorkshopFolders.MAX_TITLE_BYTES / 3, c.length)
        val emoji = "🐱".repeat(300) // 4 bytes each, 2 chars each
        val e = WorkshopFolders.sanitizeTitle(emoji)
        assertTrue(e.toByteArray(Charsets.UTF_8).size <= WorkshopFolders.MAX_TITLE_BYTES)
        assertEquals(0, e.length % 2) // no half of a pair
        assertTrue(e.all { !Character.isSurrogate(it) } || e.codePointCount(0, e.length) * 2 == e.length)
        // the whole name stays far below the 255 bytes a file name may have
        assertTrue(WorkshopFolders.folderName(cjk, Long.MAX_VALUE).toByteArray(Charsets.UTF_8).size < 200)
    }

    @Test
    fun aHostileTitleIsHandledQuickly() {
        val t = System.nanoTime()
        WorkshopFolders.sanitizeTitle("a/".repeat(2_000_000))
        assertTrue((System.nanoTime() - t) / 1_000_000 < 2_000)
    }

    // ---- the name of the folder ----------------------------------------------------------------------------

    @Test
    fun theDefaultStyleIsTheNameOnly() {
        assertEquals(FolderStyle.NAME_ONLY, AppConfig().workshopFolders)
        assertEquals(FolderStyle.NAME_ONLY, FolderStyle.DEFAULT)
        assertEquals("Better Vanilla", WorkshopFolders.folderName("Better Vanilla", 2009463077L))
    }

    @Test
    fun theThreeStylesNameAFolderLikeThis() {
        assertEquals("Better Vanilla", WorkshopFolders.folderName("Better Vanilla", 2009463077L, FolderStyle.NAME_ONLY))
        assertEquals("Better Vanilla_2009463077", WorkshopFolders.folderName("Better Vanilla", 2009463077L, FolderStyle.NAME_AND_ID))
        assertEquals("2009463077", WorkshopFolders.folderName("Better Vanilla", 2009463077L, FolderStyle.ID_ONLY))
    }

    @Test
    fun theIdOnlyStyleIgnoresTheTitleWhateverItIs() {
        for (t in listOf("", "A/B", "日本語", ".hidden", "x".repeat(500))) {
            assertEquals("42", WorkshopFolders.folderName(t, 42L, FolderStyle.ID_ONLY))
        }
    }

    @Test
    fun aTitleThatLeavesNothingGivesTheIdAlone() {
        for (style in FolderStyle.entries) {
            assertEquals("123456", WorkshopFolders.folderName("", 123456L, style))
            assertEquals("123456", WorkshopFolders.folderName(null, 123456L, style))
            assertEquals("123456", WorkshopFolders.folderName("   ", 123456L, style))
            assertEquals("123456", WorkshopFolders.folderName("???", 123456L, style))
            assertEquals("123456", WorkshopFolders.folderName("...", 123456L, style))
        }
    }

    @Test
    fun aNameWindowsKeepsForDevicesGetsTheIdEvenWithTheNameOnlyStyle() {
        assertEquals("CON_77", WorkshopFolders.folderName("CON", 77L, FolderStyle.NAME_ONLY))
        assertEquals("nul_77", WorkshopFolders.folderName("nul", 77L, FolderStyle.NAME_ONLY))
        assertEquals("Console", WorkshopFolders.folderName("Console", 77L, FolderStyle.NAME_ONLY))
    }

    @Test
    fun theStyleIsSavedByNameAndAnUnknownValueIsTheDefault() {
        for (s in FolderStyle.entries) assertEquals(s, FolderStyle.parse(s.name))
        assertEquals(FolderStyle.NAME_ONLY, FolderStyle.parse(null))
        assertEquals(FolderStyle.NAME_ONLY, FolderStyle.parse("something from the future"))
        assertEquals(FolderStyle.NAME_AND_ID, FolderStyle.parse("NAME_AND_ID"))
        assertEquals(FolderStyle.ID_ONLY, FolderStyle.parse("ID_ONLY"))
    }

    // ---- choosing the folder -------------------------------------------------------------------------------

    private fun choose(title: String?, id: Long, style: FolderStyle = FolderStyle.NAME_AND_ID) =
        WorkshopFolders.choose(mods, title, id, style, WorkshopFolders.listNames(mods))

    @Test
    fun aNewDownloadGetsANewFolderInTheModsFolder() {
        assertEquals(File(mods, "Cool Mod_555"), choose("Cool Mod", 555L))
        assertEquals(File(mods, "Cool Mod"), choose("Cool Mod", 555L, FolderStyle.NAME_ONLY))
    }

    @Test
    fun twoModsWithTheSameTitleNeverShareAFolder() {
        // with the id in the name they cannot collide
        assertEquals(File(mods, "Same_1"), choose("Same", 1L))
        assertEquals(File(mods, "Same_2"), choose("Same", 2L))
        // with the name only, the second one gets its id once the first one is there
        val first = choose("Same", 1L, FolderStyle.NAME_ONLY)
        assertEquals(File(mods, "Same"), first)
        modFolder("Same", record = 1L)
        assertEquals(File(mods, "Same_2"), choose("Same", 2L, FolderStyle.NAME_ONLY))
        // and the first mod keeps finding its own folder
        assertEquals(first, choose("Same", 1L, FolderStyle.NAME_ONLY))
    }

    @Test
    fun aFolderThatOnlyLooksLikeItIsNotTaken() {
        // somebody's own folder with the name that the download would get (no record, no PublishedFileId)
        modFolder("Mine_900")
        assertEquals(File(mods, "Mine_900-2"), choose("Mine", 900L))
        modFolder("Mine_900-2")
        assertEquals(File(mods, "Mine_900-3"), choose("Mine", 900L))
        // and the plain name of the name-only style
        modFolder("Other")
        assertEquals(File(mods, "Other_901"), choose("Other", 901L, FolderStyle.NAME_ONLY))
    }

    @Test
    fun capitalsDoNotMatterBecauseSomeStorageIgnoresThem() {
        modFolder("TITLE")
        assertEquals(File(mods, "Title_5"), choose("Title", 5L, FolderStyle.NAME_ONLY))
        modFolder("TITLE_5")
        // a record makes it the item's own folder, whatever the capitals
        InstallInfo.write(File(mods, "TITLE_5"), InstallInfo.Info(5L, null, null, "Title"))
        assertEquals(File(mods, "TITLE_5"), choose("Title", 5L))
    }

    @Test
    fun anInterruptedFirstDownloadIsContinuedEvenWhenTheTitleChanged() {
        // the first try left a folder with the record and no About.xml yet
        val husk = File(mods, "Old Title_777")
        husk.mkdirs()
        InstallInfo.write(husk, InstallInfo.Info(777L, null, null, "Old Title"))
        assertEquals(husk, choose("New Title", 777L))
        assertEquals(husk, choose("New Title", 777L, FolderStyle.NAME_AND_ID))
    }

    @Test
    fun theFolderOfAnotherStyleIsReusedNotDuplicated() {
        // downloaded when the style was the name only; now the style is title and id
        val old = modFolder("Cool Mod", record = 321L)
        assertEquals(old, choose("Cool Mod", 321L, FolderStyle.NAME_AND_ID))
        // downloaded under the old numeric name
        val numeric = modFolder("2009463077", record = null)
        assertEquals(numeric, choose("Anything", 2009463077L, FolderStyle.NAME_AND_ID))
        assertEquals(numeric, choose("Anything", 2009463077L, FolderStyle.NAME_ONLY))
    }

    @Test
    fun theIdOnlyStyleGivesTheFolderSteamWouldMake() {
        assertEquals(File(mods, "555"), choose("Cool Mod", 555L, FolderStyle.ID_ONLY))
        val plans = ModelOps.plans(listOf(item(1L, "Same"), item(2L, "Same")), emptyList(), mods, FolderStyle.ID_ONLY)
        assertEquals(listOf("1", "2"), plans.map { it.installDir.name })
    }

    @Test
    fun theDefaultPlanNamesANewFolderAfterTheMod() {
        val plans = ModelOps.plans(listOf(item(1L, "Alpha"), item(2L, "Beta")), emptyList(), mods)
        assertEquals(listOf("Alpha", "Beta"), plans.map { it.installDir.name })
    }

    @Test
    fun changingTheStyleNeverMovesAnInstalledMod() {
        val installed = modFolder("Alpha", record = 1L, workshopFile = 1L)
        for (style in FolderStyle.entries) {
            val p = ModelOps.plans(listOf(item(1L, "Alpha")), listOf(entry(installed, 1L)), mods, style)[0]
            assertEquals(installed, p.installDir)
            assertTrue(p.isUpdate)
        }
        assertEquals(listOf("Alpha"), mods.list()!!.toList())
    }

    @Test
    fun aMissingOrUnreadableModsFolderStillGivesAName() {
        val gone = File(mods, "does-not-exist")
        assertEquals(File(gone, "T_9"), WorkshopFolders.choose(gone, "T", 9L, FolderStyle.NAME_AND_ID, WorkshopFolders.listNames(gone)))
        assertEquals(File(gone, "T"), WorkshopFolders.choose(gone, "T", 9L, FolderStyle.NAME_ONLY, WorkshopFolders.listNames(gone)))
    }

    // ---- the plans of a download ---------------------------------------------------------------------------

    @Test
    fun anUpdateGoesIntoTheFolderTheModIsIn_WhateverItIsCalled() {
        val installed = modFolder("whatever the user named it", workshopFile = 42L)
        val plans = ModelOps.plans(listOf(item(42L, "Shiny New Title")), listOf(entry(installed, 42L)), mods, FolderStyle.NAME_AND_ID)
        assertEquals(1, plans.size)
        assertEquals(installed, plans[0].installDir)
        assertTrue(plans[0].isUpdate)
        // and the folder is not renamed or touched
        assertTrue(installed.isDirectory)
    }

    @Test
    fun aNumericFolderOfAnEarlierVersionIsStillUpdatedInPlace() {
        val old = modFolder("1234567", workshopFile = 1234567L)
        val plans = ModelOps.plans(listOf(item(1234567L, "Title")), listOf(entry(old, 1234567L)), mods)
        assertEquals(old, plans[0].installDir)
        assertEquals(listOf("1234567"), mods.list()!!.toList())
    }

    @Test
    fun newItemsOfOneBatchGetOwnFoldersEvenWithTheSameTitle() {
        val items = listOf(item(1L, "Dup"), item(2L, "Dup"), item(3L, "Dup"))
        val names = ModelOps.plans(items, emptyList(), mods, FolderStyle.NAME_ONLY).map { it.installDir.name }
        assertEquals(3, names.map { it.lowercase() }.toSet().size)
        assertEquals("Dup", names[0])
        assertEquals("Dup_2", names[1])
        assertEquals("Dup_3", names[2])
    }

    @Test
    fun collectionsUnavailableItemsAndRepeatsAreSkippedAsBefore() {
        val plans = ModelOps.plans(
            listOf(item(1L, "A"), item(1L, "A"), item(2L, "Coll", fileType = 2), item(3L, "Gone", result = 9)),
            emptyList(), mods,
        )
        assertEquals(listOf(1L), plans.map { it.workshopId })
        assertEquals("A", plans[0].installDir.name)
    }

    @Test
    fun aBlankTitleStillGetsAFolderAndADisplayTitle() {
        val p = ModelOps.plans(listOf(item(99L, "  ")), emptyList(), mods)[0]
        assertEquals("99", p.installDir.name)
        assertTrue(p.title.isNotBlank())
    }

    @Test
    fun updatePlansUseTheStyleOnlyForModsWithoutAFolder() {
        val m = entry(modFolder("installed", workshopFile = 7L), 7L)
        val info = UpdateInfo(UpdateState.UPDATE_AVAILABLE, item(7L, "Seven"))
        val plans = ModelOps.updatePlans(listOf(m), mapOf(m.key to info), mods, false, emptySet(), FolderStyle.NAME_ONLY)
        assertEquals(m.dir, plans[0].installDir)
    }

    // ---- a mod is known by its id, not by the name of its folder -------------------------------------------

    @Test
    fun aTitleFolderIsAWorkshopModThroughPublishedFileId() {
        val d = modFolder("Cool Mod_555", workshopFile = 555L)
        val e = ModScanner.loadOne(d, ModSource.LOCAL, GameVersion(1, 6))
        assertNotNull(e)
        assertEquals(555L, e!!.workshopId)
    }

    @Test
    fun aTitleFolderIsStillAWorkshopModWhenOnlyTheRecordSaysSo() {
        val d = modFolder("Cool Mod", record = 556L)
        assertEquals(556L, ModScanner.loadOne(d, ModSource.LOCAL, GameVersion(1, 6))!!.workshopId)
    }

    @Test
    fun aLocalFolderThatMerelyEndsInANumberIsNotAWorkshopMod() {
        val d = modFolder("MyOwnMod_1234567")
        assertNull(ModScanner.loadOne(d, ModSource.LOCAL, GameVersion(1, 6))!!.workshopId)
    }

    @Test
    fun theNumericFolderNameStillIdentifiesAWorkshopMod() {
        val d = modFolder("2009463077")
        assertEquals(2009463077L, ModScanner.loadOne(d, ModSource.LOCAL, GameVersion(1, 6))!!.workshopId)
    }

    @Test
    fun publishedFileIdWinsOverTheRecordAndTheName() {
        val d = modFolder("2009463077", workshopFile = 11L, record = 22L)
        assertEquals(11L, ModScanner.loadOne(d, ModSource.LOCAL, GameVersion(1, 6))!!.workshopId)
    }

    @Test
    fun theFolderOfAnItemIsRecognisedByItsMarks() {
        assertTrue(WorkshopFolders.isFolderOf(modFolder("a", workshopFile = 1L), 1L))
        assertTrue(WorkshopFolders.isFolderOf(modFolder("b", record = 2L), 2L))
        assertTrue(WorkshopFolders.isFolderOf(modFolder("3"), 3L))
        assertFalse(WorkshopFolders.isFolderOf(modFolder("c_4"), 4L)) // the name alone does not say so
        assertFalse(WorkshopFolders.isFolderOf(File(mods, "nothing"), 5L))
    }
}
