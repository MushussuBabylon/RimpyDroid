package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Putting the mods of a ZIP into the Mods folder, safely. Pure JVM. */
class ZipInstallerTests {

    private fun tmp(): File = Files.createTempDirectory("rimpydroid-zip").toFile()

    private fun about(id: String, name: String = id) =
        "<ModMetaData><name>$name</name><packageId>$id</packageId><supportedVersions><li>1.6</li></supportedVersions></ModMetaData>"

    private fun zipOf(dir: File, name: String, files: List<Pair<String, String>>): File {
        val f = File(dir, name)
        ZipOutputStream(f.outputStream()).use { z ->
            for ((n, text) in files) {
                z.putNextEntry(ZipEntry(n))
                if (!n.endsWith("/")) z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return f
    }

    @Test
    fun namesThatPointOutOfTheFolderAreNotSafe() {
        assertNull(ZipInstaller.safeRelative("../evil.txt"))
        assertNull(ZipInstaller.safeRelative("a/../../evil"))
        assertNull(ZipInstaller.safeRelative("..\\evil"))
        assertNull(ZipInstaller.safeRelative("C:/windows/x"))
        assertNull(ZipInstaller.safeRelative("a/b\u0000c"))
        assertNull(ZipInstaller.safeRelative(""))
        assertNull(ZipInstaller.safeRelative("/"))
        assertEquals("etc/passwd", ZipInstaller.safeRelative("/etc/passwd"))
        assertEquals("a/b/c.txt", ZipInstaller.safeRelative("a\\b//./c.txt"))
        assertEquals("a/b/", ZipInstaller.safeRelative("a/b/"))
    }

    @Test
    fun modRootsAreFoundWhereverTheyAre() {
        assertEquals(listOf("A/", "B/"), ZipInstaller.findModRoots(listOf("A/About/About.xml", "A/Defs/x.xml", "B/about/about.xml")))
        assertEquals(listOf("Repo-main/"), ZipInstaller.findModRoots(listOf("Repo-main/About/About.xml", "Repo-main/Sub/About/About.xml")))
        assertEquals(listOf(""), ZipInstaller.findModRoots(listOf("About/About.xml", "Defs/a.xml")))
        assertTrue(ZipInstaller.findModRoots(listOf("Defs/a.xml", "readme.txt", "NotAbout/About.xml")).isEmpty())
        assertTrue(ZipInstaller.findModRoots(listOf("__MACOSX/A/About/About.xml")).isEmpty())
    }

    @Test
    fun theFolderGetsAGoodName() {
        assertEquals("MyMod", ZipInstaller.folderNameFor("Pack/MyMod/", "zip"))
        assertEquals("MyMod", ZipInstaller.folderNameFor("MyMod-main/", "zip"))
        assertEquals("friends_pack", ZipInstaller.folderNameFor("", "friends_pack"))
    }

    @Test
    fun aZipOfModFoldersIsInstalled() {
        val work = tmp()
        val mods = File(work, "Mods")
        val zip = zipOf(
            work, "pack.zip",
            listOf(
                "ModA/About/About.xml" to about("x.a", "Mod A"), "ModA/Defs/d.xml" to "<Defs/>",
                "ModB/About/About.xml" to about("x.b"), "ModB/Textures/" to "", ".DS_Store" to "junk",
            ),
        )
        val r = ZipInstaller.install(zip, mods)
        assertEquals(setOf("x.a", "x.b"), r.installed.map { it.packageId }.toSet())
        assertTrue(r.installed.none { it.replaced })
        assertTrue(File(mods, "ModA/Defs/d.xml").isFile)
        assertTrue(File(mods, "ModB/Textures").isDirectory)
        assertEquals("Mod A", r.installed.first { it.packageId == "x.a" }.name)
        assertTrue(mods.listFiles()!!.none { it.name.startsWith(".rimpy-") })
    }

    @Test
    fun aRepoZipWithOneWrapperFolderIsInstalledUnderTheRepoName() {
        val work = tmp()
        val mods = File(work, "Mods")
        val zip = zipOf(work, "x.zip", listOf("CoolMod-main/About/About.xml" to about("x.cool"), "CoolMod-main/Assemblies/a.dll" to "bin", "CoolMod-main/README.md" to "hi"))
        val r = ZipInstaller.install(zip, mods)
        assertEquals(1, r.installed.size)
        assertEquals("CoolMod", r.installed[0].folder.name)
        assertTrue(File(mods, "CoolMod/Assemblies/a.dll").isFile)
    }

    @Test
    fun aModAtTheTopOfTheZipTakesTheNameOfTheZip() {
        val work = tmp()
        val mods = File(work, "Mods")
        val zip = zipOf(work, "Single Mod.zip", listOf("About/About.xml" to about("x.single"), "Defs/d.xml" to "<Defs/>"))
        val r = ZipInstaller.install(zip, mods)
        assertEquals(1, r.installed.size)
        assertEquals("Single Mod", r.installed[0].folder.name)
        assertTrue(File(mods, "Single Mod/Defs/d.xml").isFile)
    }

    @Test
    fun aModThatIsInstalledAlreadyIsReplacedByItsPackageId() {
        val work = tmp()
        val mods = File(work, "Mods")
        val old = File(mods, "OldFolder")
        File(old, "About").mkdirs()
        File(old, "About/About.xml").writeText(about("x.a"))
        File(old, "obsolete.txt").writeText("old")
        val zip = zipOf(work, "new.zip", listOf("NewName/About/About.xml" to about("X.A"), "NewName/new.txt" to "new"))
        val r = ZipInstaller.install(zip, mods, mapOf("x.a" to old))
        assertEquals(1, r.installed.size)
        assertTrue(r.installed[0].replaced)
        assertEquals(old, r.installed[0].folder)
        assertTrue(File(old, "new.txt").isFile)
        assertFalse(File(old, "obsolete.txt").exists())
        assertEquals(listOf("OldFolder"), mods.list()!!.toList())
    }

    @Test
    fun aTakenFolderNameGetsANumber() {
        val work = tmp()
        val mods = File(work, "Mods")
        File(mods, "ModA").mkdirs()
        val zip = zipOf(work, "z.zip", listOf("ModA/About/About.xml" to about("x.other")))
        val r = ZipInstaller.install(zip, mods)
        assertEquals("ModA (2)", r.installed[0].folder.name)
        assertTrue(File(mods, "ModA").isDirectory)
    }

    @Test
    fun namesThatLeaveTheFolderAreSkippedAndNothingIsWrittenOutside() {
        val work = tmp()
        val mods = File(work, "Mods")
        val zip = zipOf(
            work, "evil.zip",
            listOf("ModA/About/About.xml" to about("x.a"), "ModA/../../escaped.txt" to "bad", "../escaped2.txt" to "bad", "ModA/ok.txt" to "ok"),
        )
        val r = ZipInstaller.install(zip, mods)
        assertEquals(2, r.unsafeEntries)
        assertEquals(1, r.installed.size)
        assertTrue(File(mods, "ModA/ok.txt").isFile)
        assertFalse(File(work, "escaped.txt").exists())
        assertFalse(File(work, "escaped2.txt").exists())
        assertFalse(File(mods, "escaped.txt").exists())
    }

    @Test
    fun aZipWithoutModsGivesNothing() {
        val work = tmp()
        val mods = File(work, "Mods")
        val r = ZipInstaller.install(zipOf(work, "n.zip", listOf("readme.txt" to "hi", "Defs/a.xml" to "<Defs/>")), mods)
        assertTrue(r.installed.isEmpty())
        assertTrue(mods.list().isNullOrEmpty())
    }

    @Test
    fun aFileThatIsNotAZipFailsCleanly() {
        val work = tmp()
        val mods = File(work, "Mods")
        val bad = File(work, "bad.zip")
        bad.writeText("this is not a zip")
        try {
            ZipInstaller.install(bad, mods)
            fail("should have thrown")
        } catch (e: IOException) {
            // expected (ZipException is an IOException)
        }
        assertTrue(mods.list().isNullOrEmpty())
    }

    @Test
    fun tooManyFilesAndTooBigStopTheInstallAndLeaveNoTrace() {
        val work = tmp()
        val mods = File(work, "Mods")
        val files = listOf("M/About/About.xml" to about("x.m")) + (1..20).map { "M/f$it.txt" to "x".repeat(1000) }
        val zip = zipOf(work, "big.zip", files)
        try {
            ZipInstaller.install(zip, mods, maxEntries = 10)
            fail("too many files")
        } catch (e: IOException) {
        }
        try {
            ZipInstaller.install(zip, mods, maxBytes = 5000)
            fail("too big")
        } catch (e: IOException) {
        }
        assertTrue(mods.list().isNullOrEmpty())
    }

    @Test
    fun aCancelledInstallLeavesNoHalfMod() {
        val work = tmp()
        val mods = File(work, "Mods")
        val zip = zipOf(work, "c.zip", listOf("M/About/About.xml" to about("x.m"), "M/a.txt" to "a"))
        val control = JobControl()
        control.cancel()
        try {
            ZipInstaller.install(zip, mods, control = control)
            fail("cancelled")
        } catch (e: JobCancelled) {
        }
        assertTrue(mods.list().isNullOrEmpty())
    }

    @Test
    fun leftoversOfACutShortInstallAreSweptAndAReplacedModComesBack() {
        val work = tmp()
        val mods = File(work, "Mods")
        File(mods, ".rimpy-unzip-1-0/About").mkdirs()
        File(mods, ".rimpy-incoming").mkdirs()
        File(mods, ".rimpy-incoming/x.zip").writeText("zip")
        // a mod moved aside whose place is empty: it comes back; one whose place was taken is dropped
        File(mods, ".rimpy-old-5-0-Lost Mod/About").mkdirs()
        File(mods, ".rimpy-old-5-1-Taken").mkdirs()
        File(mods, "Taken").mkdirs()
        val n = ZipInstaller.sweepLeftovers(mods)
        assertEquals(4, n)
        assertEquals(setOf("Lost Mod", "Taken"), mods.list()!!.toSet())
        assertTrue(File(mods, "Lost Mod/About").isDirectory)
    }
}
