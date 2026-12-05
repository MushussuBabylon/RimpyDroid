package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipFile

/** The ZIP that is made from the Mods tab: what goes in, what it is called, and that another launcher (or this app) can unpack it. Pure JVM. */
class ModsZipTests {

    private fun tmp(): File = Files.createTempDirectory("rimpydroid-modszip").toFile()

    private fun about(id: String, name: String = id) =
        "<ModMetaData><name>$name</name><packageId>$id</packageId><supportedVersions><li>1.6</li></supportedVersions></ModMetaData>"

    private fun modDir(parent: File, folder: String, id: String = folder.lowercase(), body: String = "x"): File {
        val d = File(parent, folder)
        File(d, "About").mkdirs()
        File(d, "Defs").mkdirs()
        File(d, "About/About.xml").writeText(about(id))
        File(d, "Defs/a.xml").writeText(body)
        return d
    }

    private fun entry(dir: File, official: Boolean = false, id: String = dir.name.lowercase()) = ModEntry(
        dir = dir,
        meta = ModMeta(
            name = dir.name, authors = "", packageId = id, description = "", url = "", modVersion = "",
            supportedVersions = listOf("1.6"), dependencies = emptyList(),
            loadBefore = emptyList(), loadAfter = emptyList(), incompatibleWith = emptyList(),
        ),
        source = if (official) ModSource.OFFICIAL else ModSource.LOCAL,
        workshopId = null, installedManifest = null, lastModified = 1000L, previewFile = null,
    )

    // ---- what goes in ------------------------------------------------------------------------------------

    @Test
    fun coreAndTheDlcAreNeverPacked() {
        val root = tmp()
        val core = modDir(root, "Core")
        val mod = modDir(root, "Fun")
        val pick = ModsZip.pick(listOf(entry(core, official = true, id = "ludeon.rimworld"), entry(mod)))
        assertEquals(listOf(mod), pick.dirs)
        assertEquals(1, pick.officialSkipped)
        assertEquals(1, pick.skipped)
    }

    @Test
    fun aModWhoseFolderIsGoneIsCountedNotDropped() {
        val root = tmp()
        val here = modDir(root, "Here")
        val pick = ModsZip.pick(listOf(entry(here), entry(File(root, "Gone"))))
        assertEquals(listOf(here), pick.dirs)
        assertEquals(1, pick.missingSkipped)
        assertEquals(0, pick.officialSkipped)
    }

    @Test
    fun twoFoldersOfOneNameCannotShareAZipAndTheSecondIsCounted() {
        val a = tmp()
        val b = tmp()
        val first = modDir(a, "Same", id = "one.same")
        val second = modDir(b, "same", id = "two.same")
        val other = modDir(a, "Other")
        val pick = ModsZip.pick(listOf(entry(first), entry(second), entry(other)))
        assertEquals(listOf(first, other), pick.dirs)
        assertEquals(1, pick.sameNameSkipped)
    }

    @Test
    fun theSameFolderTwiceIsOneModAndNotAProblem() {
        val root = tmp()
        val m = modDir(root, "Once")
        val pick = ModsZip.pick(listOf(entry(m), entry(m)))
        assertEquals(1, pick.mods.size)
        assertEquals(0, pick.skipped)
    }

    @Test
    fun theOrderOfTheModsIsKept() {
        val root = tmp()
        val names = listOf("Zed", "Alpha", "Mid")
        val pick = ModsZip.pick(names.map { entry(modDir(root, it)) })
        assertEquals(names, pick.dirs.map { it.name })
    }

    @Test
    fun nothingToPackGivesAnEmptyPickNotAnError() {
        val pick = ModsZip.pick(emptyList())
        assertTrue(pick.mods.isEmpty())
        assertEquals(0, pick.skipped)
    }

    // ---- the name ----------------------------------------------------------------------------------------

    @Test
    fun theDefaultNameSaysHowManyModsAndWhen() {
        assertEquals("Mods (12) 2026-12-01 1550", ModsZip.defaultName(12, "2026-12-01 1550"))
        assertEquals("Mod 2026-12-01 1550", ModsZip.defaultName(1, "2026-12-01 1550"))
    }

    @Test
    fun aTypedNameLosesItsZipEndingAndBadCharacters() {
        assertEquals("My pack", ModsZip.baseName("My pack.zip", "fb"))
        assertEquals("My pack", ModsZip.baseName("  My pack.ZIP.zip ", "fb"))
        assertEquals("a_b", ModsZip.baseName("a:b", "fb"))
        assertEquals("fb", ModsZip.baseName("", "fb"))
        assertEquals("fb", ModsZip.baseName("   ", "fb"))
        assertEquals("fb", ModsZip.baseName(".zip", "fb"))
        assertEquals("fb", ModsZip.baseName("...", "fb"))
        assertTrue(ModsZip.baseName("x".repeat(300), "fb").length <= 80)
    }

    @Test
    fun theFileNameOfTheZipEndsInZipOnce() {
        assertEquals("My pack.zip", ZipExport.fileName(ModsZip.baseName("My pack.zip", "fb"), 1, 1))
    }

    // ---- the ZIP itself ----------------------------------------------------------------------------------

    @Test
    fun aZipMadeFromThePickUnpacksIntoTheModsFolderOfAnotherInstall() {
        val root = tmp()
        val mods = File(root, "Mods")
        val a = modDir(mods, "ModA", id = "x.a")
        val b = modDir(mods, "ModB", id = "x.b", body = "bb")
        val core = modDir(mods, "Core", id = "ludeon.rimworld")
        val pick = ModsZip.pick(listOf(entry(core, official = true), entry(a), entry(b)))
        val zip = ZipExport.export(pick.dirs, File(root, "Exports"), ModsZip.baseName("Pack.zip", "fb")).files.single()
        assertEquals("Pack.zip", zip.name)

        ZipFile(zip).use { z -> assertTrue(z.entries().toList().none { it.name.startsWith("Core/") }) }

        val other = File(root, "OtherMods")
        val res = ZipInstaller.install(zip, other)
        assertEquals(listOf("ModA", "ModB"), res.installed.map { it.folder.name }.sorted())
        assertEquals("bb", File(other, "ModB/Defs/a.xml").readText())
        assertFalse(File(other, "Core").exists())
    }

    @Test
    fun theFolderOfTheModIsNotChangedByPacking() {
        val root = tmp()
        val a = modDir(File(root, "Mods"), "ModA")
        val before = FileUtil.signature(a, emptySet())
        ZipExport.export(listOf(a), File(root, "Exports"), "P")
        assertEquals(before, FileUtil.signature(a, emptySet()))
    }

    // ---- a full disk -------------------------------------------------------------------------------------

    @Test
    fun aFullDiskIsRecognisedWhereverTheTextIs() {
        assertTrue(DiskErrors.isNoSpace(IOException("No space left on device")))
        assertTrue(DiskErrors.isNoSpace(IOException("write failed: ENOSPC (No space left on device)")))
        assertTrue(DiskErrors.isNoSpace(IOException("wrapper", IOException("Disk quota exceeded"))))
        assertFalse(DiskErrors.isNoSpace(IOException("Operation not permitted")))
        assertFalse(DiskErrors.isNoSpace(IOException()))
        assertFalse(DiskErrors.isNoSpace(null))
    }

    @Test
    fun aFullDiskGetsAFriendlyMessageAndOtherErrorsStayAsTheyAre() {
        val where = File("/somewhere/Exports")
        val full = DiskErrors.friendly(IOException("No space left on device"), where)
        assertTrue(full.message!!.contains("Not enough room"))
        assertTrue(full.message!!.contains("Exports"))
        val other = IOException("Operation not permitted")
        assertSame(other, DiskErrors.friendly(other, where))
    }

    @Test
    fun aCircularCauseChainDoesNotLoopForever() {
        val a = IOException("a")
        val b = IOException("b", a)
        a.initCause(b)
        assertFalse(DiskErrors.isNoSpace(a))
    }
}
