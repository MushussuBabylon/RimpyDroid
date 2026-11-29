package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The folder of each collection inside the Collections folder, with its own copies of the mods. Pure JVM. */
class CollectionFolderTests {

    private fun tmp(): File = Files.createTempDirectory("rimpydroid-collfolders").toFile()

    /** A mod folder with an About.xml-less body, a recorded manifest and one more file, as RimpyDroid leaves it. */
    private fun modDir(parent: File, name: String, manifest: String? = "100", body: String = "v1"): File {
        val dir = File(parent, name)
        File(dir, "About").mkdirs()
        File(dir, "About/About.xml").writeText("<ModMetaData><name>$name</name></ModMetaData>")
        File(dir, "Defs").mkdirs()
        File(dir, "Defs/a.xml").writeText(body)
        File(dir, ".DepotDownloader").mkdirs()
        File(dir, ".DepotDownloader/depot.config").writeText("{}")
        if (manifest != null) InstallInfo.write(dir, InstallInfo.Info(name.toLongOrNull(), manifest, 1L, name))
        return dir
    }

    private fun entry(dir: File, packageId: String = dir.name): ModEntry = ModEntry(
        dir = dir,
        meta = ModMeta(
            name = packageId, authors = "", packageId = packageId, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = emptyList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = ModSource.LOCAL,
        workshopId = dir.name.toLongOrNull(),
        installedManifest = null,
        lastModified = 1000L,
        previewFile = null,
    )

    private fun record(id: Long, title: String, vararg members: Long) = CollectionRecord(
        id = id,
        title = title,
        members = members.map { CollectionMember(it, "Mod $it") },
        addedAt = 1L,
        updatedAt = 2L,
    )

    // ---- names ---------------------------------------------------------------------------------------------

    @Test
    fun aColonIsWrittenAsADashBecauseSharedStorageDoesNotAllowIt() {
        assertEquals("Convergence - era of cultivation", CollectionFolders.folderName("Convergence: era of cultivation", 1L))
        assertEquals("A - B", CollectionFolders.folderName("A:B", 1L))
    }

    @Test
    fun otherForbiddenCharactersAreReplacedAndTheNameIsTidied() {
        assertEquals("a-b-c-d-e-f-g", CollectionFolders.folderName("a/b\\c*d?e\"f<g", 1L))
        val name = CollectionFolders.folderName("What?  \"Mods\" <for> me|you", 1L)
        for (c in "\\/:*?\"<>|") assertFalse(name.contains(c))
        assertFalse(name.contains("  "))
        assertEquals("Pack", CollectionFolders.folderName("  .Pack. ", 1L))
    }

    @Test
    fun aTitleWithNothingUsableFallsBackToTheId() {
        assertEquals("42", CollectionFolders.folderName("   ", 42L))
        assertEquals("42", CollectionFolders.folderName("...", 42L))
        assertEquals("42", CollectionFolders.folderName("?*", 42L))
    }

    @Test
    fun aLongTitleIsCut() {
        assertTrue(CollectionFolders.folderName("x".repeat(300), 1L).length <= 80)
    }

    // ---- the folder ----------------------------------------------------------------------------------------

    @Test
    fun theFolderHasAModsFolderAndAMarker() {
        val root = tmp()
        val folder = CollectionFolders.ensureFolder(root, record(7, "Convergence: era of cultivation", 1))!!
        assertEquals("Convergence - era of cultivation", folder.name)
        assertTrue(File(folder, "Mods").isDirectory)
        assertEquals("7", File(folder, CollectionFolders.MARKER).readText().trim())
    }

    @Test
    fun theSameCollectionAlwaysGetsTheSameFolderEvenAfterARename() {
        val root = tmp()
        val first = CollectionFolders.ensureFolder(root, record(7, "Old name", 1))!!
        val again = CollectionFolders.ensureFolder(root, record(7, "New name on Steam", 1))!!
        assertEquals(first.absolutePath, again.absolutePath)
        assertEquals(1, root.listFiles()!!.count { it.isDirectory })
    }

    @Test
    fun aFolderOfThePersonsOwnWithTheSameNameIsNotTakenOver() {
        val root = tmp()
        File(root, "My pack/Mods").mkdirs()
        val folder = CollectionFolders.ensureFolder(root, record(9, "My pack", 1))!!
        assertEquals("My pack (9)", folder.name)
        assertTrue(File(root, "My pack/Mods").isDirectory)
        assertNull(CollectionFolders.findFolder(root, 123L))
    }

    @Test
    fun twoCollectionsWithTheSameTitleGetTwoFolders() {
        val root = tmp()
        val a = CollectionFolders.ensureFolder(root, record(1, "Same", 1))!!
        val b = CollectionFolders.ensureFolder(root, record(2, "Same", 2))!!
        assertNotEquals(a.absolutePath, b.absolutePath)
        assertEquals(a.absolutePath, CollectionFolders.findFolder(root, 1)!!.absolutePath)
        assertEquals(b.absolutePath, CollectionFolders.findFolder(root, 2)!!.absolutePath)
    }

    // ---- copying -------------------------------------------------------------------------------------------

    @Test
    fun aModIsCopiedWithItsFilesButWithoutTheDepotDownloaderFolder() {
        val mods = tmp()
        val dest = File(tmp(), "Mods")
        val src = modDir(mods, "111")
        assertEquals(CopyOutcome.COPIED, CollectionFolders.copyMod(src, dest))
        assertEquals("v1", File(dest, "111/Defs/a.xml").readText())
        assertTrue(File(dest, "111/About/About.xml").isFile)
        assertTrue(File(dest, "111/${InstallInfo.FILE_NAME}").isFile)
        assertFalse(File(dest, "111/.DepotDownloader").exists())
        // the original is untouched
        assertTrue(File(src, ".DepotDownloader/depot.config").isFile)
        assertEquals(listOf("111"), dest.list()!!.toList())
    }

    @Test
    fun aCopyThatIsUpToDateIsLeftAlone() {
        val mods = tmp()
        val dest = File(tmp(), "Mods")
        val src = modDir(mods, "111")
        assertEquals(CopyOutcome.COPIED, CollectionFolders.copyMod(src, dest))
        File(dest, "111/Defs/a.xml").writeText("edited by hand")
        assertEquals(CopyOutcome.UP_TO_DATE, CollectionFolders.copyMod(src, dest))
        assertEquals("edited by hand", File(dest, "111/Defs/a.xml").readText())
    }

    @Test
    fun aNewerVersionOfTheModReplacesTheCopy() {
        val mods = tmp()
        val dest = File(tmp(), "Mods")
        val src = modDir(mods, "111", manifest = "100", body = "v1")
        CollectionFolders.copyMod(src, dest)
        File(src, "Defs/a.xml").writeText("version two")
        File(src, "Defs/old.xml").writeText("x")
        InstallInfo.write(src, InstallInfo.Info(111L, "200", 2L, "111"))
        assertEquals(CopyOutcome.COPIED, CollectionFolders.copyMod(src, dest))
        assertEquals("version two", File(dest, "111/Defs/a.xml").readText())
        assertEquals("200", InstallInfo.read(File(dest, "111"))!!.manifest)
        assertEquals(listOf("111"), dest.list()!!.toList()) // no half-made copy left behind
    }

    @Test
    fun aModWithoutARecordedManifestIsComparedByItsFiles() {
        val mods = tmp()
        val dest = File(tmp(), "Mods")
        val src = modDir(mods, "222", manifest = null, body = "same")
        assertEquals(CopyOutcome.COPIED, CollectionFolders.copyMod(src, dest))
        assertEquals(CopyOutcome.UP_TO_DATE, CollectionFolders.copyMod(src, dest))
        File(src, "Defs/b.xml").writeText("a new file")
        assertEquals(CopyOutcome.COPIED, CollectionFolders.copyMod(src, dest))
        assertTrue(File(dest, "222/Defs/b.xml").isFile)
    }

    @Test
    fun aMissingSourceFails() {
        assertEquals(CopyOutcome.FAILED, CollectionFolders.copyMod(File(tmp(), "nothing"), File(tmp(), "Mods")))
    }

    // ---- the whole collection ------------------------------------------------------------------------------

    @Test
    fun syncCopiesTheInstalledModsOfACollectionIntoItsFolder() {
        val main = tmp()
        val coll = tmp()
        val a = entry(modDir(main, "1"))
        val b = entry(modDir(main, "2"))
        val installed = mapOf(1L to a, 2L to b)
        val r = record(5, "Pack: one", 1, 2, 3)
        val res = CollectionFolders.sync(coll, r, installed)
        assertEquals(2, res.copied)
        assertEquals(1, res.notInstalled)
        assertEquals(0, res.problems)
        val mods = File(coll, "Pack - one/Mods")
        assertTrue(File(mods, "1/Defs/a.xml").isFile)
        assertTrue(File(mods, "2/Defs/a.xml").isFile)
        // a second run changes nothing
        val again = CollectionFolders.sync(coll, r, installed)
        assertEquals(0, again.copied)
        assertEquals(2, again.upToDate)
    }

    @Test
    fun syncCanBeLimitedToTheModsThatWereJustInstalled() {
        val main = tmp()
        val coll = tmp()
        val installed = mapOf(1L to entry(modDir(main, "1")), 2L to entry(modDir(main, "2")))
        val r = record(5, "Pack", 1, 2)
        val res = CollectionFolders.sync(coll, r, installed, only = setOf(2L))
        assertEquals(1, res.copied)
        assertFalse(File(coll, "Pack/Mods/1").exists())
        assertTrue(File(coll, "Pack/Mods/2").isDirectory)
    }

    @Test
    fun aCollectionWithNothingInstalledGetsNoFolder() {
        val coll = tmp()
        val res = CollectionFolders.sync(coll, record(5, "Empty", 1, 2), emptyMap())
        assertEquals(2, res.notInstalled)
        assertEquals(0, res.copied)
        assertEquals(0, coll.listFiles()!!.size)
    }

    @Test
    fun deletingACollectionDeletesOnlyItsOwnCopies() {
        val main = tmp()
        val coll = tmp()
        val shared = entry(modDir(main, "10"))
        val only = entry(modDir(main, "11"))
        val installed = mapOf(10L to shared, 11L to only)
        val a = record(1, "A", 10, 11)
        val b = record(2, "B", 10)
        CollectionFolders.sync(coll, a, installed)
        CollectionFolders.sync(coll, b, installed)

        assertTrue(CollectionFolders.deleteFolder(coll, 1))

        // the Mods folder is untouched, and so is the other collection's copy of the shared mod
        assertTrue(File(main, "10/Defs/a.xml").isFile)
        assertTrue(File(main, "11/Defs/a.xml").isFile)
        assertFalse(File(coll, "A").exists())
        assertTrue(File(coll, "B/Mods/10/Defs/a.xml").isFile)
    }

    @Test
    fun deletingAModInTheModsFolderDoesNotTouchTheCopy() {
        val main = tmp()
        val coll = tmp()
        val m = entry(modDir(main, "30"))
        CollectionFolders.sync(coll, record(1, "A", 30), mapOf(30L to m))
        FileUtil.deleteRecursive(File(main, "30"))
        assertTrue(File(coll, "A/Mods/30/Defs/a.xml").isFile)
    }

    @Test
    fun aFolderWithoutTheMarkerIsNeverDeleted() {
        val coll = tmp()
        File(coll, "Mine/Mods/x").mkdirs()
        assertTrue(CollectionFolders.deleteFolder(coll, 77))
        assertTrue(File(coll, "Mine/Mods/x").isDirectory)
    }

    @Test
    fun aRemovedCollectionFindsItsFolderAgainWhenItIsAddedAgain() {
        val main = tmp()
        val coll = tmp()
        val installed = mapOf(1L to entry(modDir(main, "1")))
        val r = record(5, "Pack", 1)
        CollectionFolders.sync(coll, r, installed)
        // "Remove only" keeps the folder; adding it again reuses it
        val res = CollectionFolders.sync(coll, r.copy(title = "Pack (renamed)"), installed)
        assertEquals(1, res.upToDate)
        assertEquals(1, coll.listFiles()!!.count { it.isDirectory })
    }

    @Test
    fun infoSaysHowManyInstalledModsTheFolderHolds() {
        val main = tmp()
        val coll = tmp()
        val installed = mapOf(1L to entry(modDir(main, "1")), 2L to entry(modDir(main, "2")))
        val r = record(5, "Pack", 1, 2, 3)
        assertNull(CollectionFolders.info(coll, r, installed))
        CollectionFolders.sync(coll, r, installed, only = setOf(1L))
        val info = CollectionFolders.info(coll, r, installed)
        assertNotNull(info)
        assertEquals("Pack", info!!.name)
        assertEquals(1, info.copied)
        CollectionFolders.sync(coll, r, installed)
        assertEquals(2, CollectionFolders.info(coll, r, installed)!!.copied)
    }
}
