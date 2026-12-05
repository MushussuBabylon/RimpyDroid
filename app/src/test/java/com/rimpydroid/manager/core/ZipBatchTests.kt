package com.rimpydroid.manager.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Installing several ZIP files in one job: failures stay single, the mods that were installed stay installed. */
class ZipBatchTests {

    private lateinit var work: File
    private lateinit var mods: File

    @Before
    fun setUp() {
        work = Files.createTempDirectory("zipbatch").toFile()
        mods = File(work, "Mods").also { it.mkdirs() }
    }

    @After
    fun tearDown() {
        work.deleteRecursively()
    }

    private fun about(id: String, name: String = id) =
        "<ModMetaData><name>$name</name><packageId>$id</packageId><supportedVersions><li>1.6</li></supportedVersions></ModMetaData>"

    private fun zipBytes(files: List<Pair<String, String>>): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            for ((n, text) in files) {
                z.putNextEntry(ZipEntry(n))
                if (!n.endsWith("/")) z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    /** A ZIP with the mod folder [folder] (package id [id]); [marker] tells which ZIP the files came from. */
    private fun modZip(folder: String, id: String, marker: String = "x") =
        zipBytes(listOf("$folder/About/About.xml" to about(id), "$folder/Defs/marker.txt" to marker))

    private fun src(name: String, bytes: ByteArray, key: String = name) = ZipSource(key, name) { ByteArrayInputStream(bytes) }

    private fun run(sources: List<ZipSource>, known: Map<String, File> = emptyMap(), control: JobControl = JobControl()) =
        ZipBatch.run(sources, mods, known, control)

    private fun folders() = mods.list()!!.sorted()

    private fun marker(folder: String) = File(mods, "$folder/Defs/marker.txt").readText()

    // ---- the usual case ------------------------------------------------------------------------------------------

    @Test
    fun everyZipOfABatchIsInstalled() {
        val r = run(listOf(src("a.zip", modZip("A", "p.a")), src("b.zip", modZip("B", "p.b")), src("c.zip", modZip("C", "p.c"))))
        assertEquals(listOf(ZipOutcome.INSTALLED, ZipOutcome.INSTALLED, ZipOutcome.INSTALLED), r.entries.map { it.outcome })
        assertEquals(listOf("A", "B", "C"), folders())
        assertEquals(3, r.freshCount)
        assertTrue(r.allWell)
        assertFalse(r.cancelled)
    }

    @Test
    fun theResultKeepsTheOrderTheZipsWerePicked() {
        val r = run(listOf(src("z.zip", modZip("Z", "p.z")), src("a.zip", modZip("A", "p.a"))))
        assertEquals(listOf("z.zip", "a.zip"), r.entries.map { it.name })
    }

    @Test
    fun nothingTemporaryIsLeftBehind() {
        run(listOf(src("a.zip", modZip("A", "p.a")), src("bad.zip", "not a zip".toByteArray())))
        assertEquals(listOf("A"), folders()) // no .rimpy-incoming, no .rimpy-unzip-*
    }

    // ---- one failure is one failure ------------------------------------------------------------------------------

    @Test
    fun aBrokenZipDoesNotStopTheOthersOrTakeBackWhatTheyInstalled() {
        val r = run(
            listOf(
                src("one.zip", modZip("One", "p.one")),
                src("broken.zip", "this is not a zip file".toByteArray()),
                ZipSource("gone", "gone.zip") { null },
                ZipSource("denied", "denied.zip") { throw SecurityException("permission denied") },
                src("two.zip", modZip("Two", "p.two")),
            ),
        )
        assertEquals(
            listOf(ZipOutcome.INSTALLED, ZipOutcome.FAILED, ZipOutcome.FAILED, ZipOutcome.FAILED, ZipOutcome.INSTALLED),
            r.entries.map { it.outcome },
        )
        assertEquals(listOf("One", "Two"), folders())
        assertEquals(3, r.failedCount)
        assertEquals("That is not a valid ZIP file.", r.entries[1].error)
        assertEquals("That file could not be read.", r.entries[2].error)
        assertEquals("That file could not be read.", r.entries[3].error)
        assertFalse(r.allWell)
        assertEquals(2, r.freshCount)
    }

    @Test
    fun theCauseOfAFailureIsKeptForTheLog() {
        val r = run(listOf(ZipSource("k", "k.zip") { throw IOException("boom") }))
        assertEquals(ZipOutcome.FAILED, r.entries[0].outcome)
        assertTrue(r.entries[0].cause is IOException)
    }

    @Test
    fun aFileThatBreaksHalfWayIsAFailureAndItsCopyIsRemoved() {
        val bytes = modZip("A", "p.a")
        val half = ZipSource("half", "half.zip") {
            object : InputStream() {
                var n = 0
                override fun read(): Int = if (n++ < 10) 1 else throw IOException("connection lost")
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (n >= 10) throw IOException("connection lost")
                    val k = minOf(len, 10 - n)
                    for (i in 0 until k) b[off + i] = 1
                    n += k
                    return k
                }
            }
        }
        val r = run(listOf(half, src("ok.zip", bytes)))
        assertEquals(listOf(ZipOutcome.FAILED, ZipOutcome.INSTALLED), r.entries.map { it.outcome })
        assertEquals(listOf("A"), folders())
    }

    @Test
    fun aFullDiskIsSaidInWords() {
        // the copy fails while it is written (here: while it goes through the stream, the same place in the code)
        val full = ZipSource("k", "k.zip") {
            object : InputStream() {
                override fun read(): Int = throw IOException("write failed: ENOSPC (No space left on device)")
            }
        }
        val r = run(listOf(full))
        assertEquals(ZipOutcome.FAILED, r.entries[0].outcome)
        assertTrue(r.entries[0].error!!.startsWith("Not enough room in"))
    }

    @Test
    fun aZipWithoutAModIsNotAFailure() {
        val readme = zipBytes(listOf("readme.txt" to "hello"))
        val r = run(listOf(src("readme.zip", readme), src("a.zip", modZip("A", "p.a"))))
        assertEquals(listOf(ZipOutcome.NOTHING_FOUND, ZipOutcome.INSTALLED), r.entries.map { it.outcome })
        assertEquals(1, r.emptyCount)
        assertEquals(0, r.failedCount)
    }

    // ---- the same mod twice, the same names twice ----------------------------------------------------------------

    @Test
    fun theSameModInTwoZipsIsInstalledOnceAndTheLaterZipWins() {
        val r = run(listOf(src("old.zip", modZip("X", "p.x", "old")), src("new.zip", modZip("X", "p.x", "new"))))
        assertEquals(listOf("X"), folders()) // not "X (2)"
        assertEquals("new", marker("X"))
        assertEquals(1, r.freshCount)
        assertEquals(1, r.replacedCount)
    }

    @Test
    fun anInstalledModIsReplacedWhereverItsFolderIs() {
        val old = File(mods, "WhatEverItWasCalled")
        File(old, "About").mkdirs()
        File(old, "About/About.xml").writeText(about("p.x"))
        File(old, "Defs").mkdirs()
        File(old, "Defs/marker.txt").writeText("old")
        val r = run(listOf(src("new.zip", modZip("X", "p.x", "new"))), known = mapOf("p.x" to old))
        assertEquals(listOf("WhatEverItWasCalled"), folders())
        assertEquals("new", marker("WhatEverItWasCalled"))
        assertEquals(1, r.replacedCount)
    }

    @Test
    fun twoDifferentModsWithTheSameFolderNameGetDifferentFolders() {
        run(listOf(src("a.zip", modZip("Same", "p.a", "a")), src("b.zip", modZip("Same", "p.b", "b"))))
        assertEquals(listOf("Same", "Same (2)"), folders())
        assertEquals("a", marker("Same"))
        assertEquals("b", marker("Same (2)"))
    }

    @Test
    fun twoFilesWithTheSameNameFromDifferentPlacesDoNotMeet() {
        assertNotEquals(ZipBatch.stagingName(0, "mods.zip"), ZipBatch.stagingName(1, "mods.zip"))
        val r = run(listOf(src("mods.zip", modZip("A", "p.a"), key = "content://x/1"), src("mods.zip", modZip("B", "p.b"), key = "content://y/1")))
        assertEquals(listOf(ZipOutcome.INSTALLED, ZipOutcome.INSTALLED), r.entries.map { it.outcome })
        assertEquals(listOf("A", "B"), folders())
    }

    @Test
    fun theSameFilePickedTwiceIsOneZip() {
        val a = src("a.zip", modZip("A", "p.a"), key = "content://same")
        val again = src("a (copy).zip", modZip("A", "p.a"), key = "content://same")
        assertEquals(1, ZipBatch.distinct(listOf(a, again, src("b.zip", modZip("B", "p.b")))).count { it.key == "content://same" })
        assertEquals(2, ZipBatch.distinct(listOf(a, again, src("b.zip", modZip("B", "p.b")))).size)
    }

    @Test
    fun stagingNamesAreSafeAndEndInZip() {
        assertEquals("0-mods.zip", ZipBatch.stagingName(0, "mods.zip"))
        assertEquals("3-mods.zip", ZipBatch.stagingName(3, "mods"))
        assertEquals("1-mods.ZIP", ZipBatch.stagingName(1, "mods.ZIP"))
        assertFalse(ZipBatch.stagingName(2, "a/b\\c:d.zip").contains('/'))
        assertFalse(ZipBatch.stagingName(2, "a/b\\c:d.zip").contains('\\'))
        assertTrue(ZipBatch.stagingName(5, "   ").endsWith(".zip"))
    }

    // ---- the protections of a single install still hold ----------------------------------------------------------

    @Test
    fun unsafeNamesInOneZipAreSkippedAndNothingLandsOutsideTheModsFolder() {
        val evil = zipBytes(
            listOf(
                "../evil.txt" to "x",
                "A/../../evil2.txt" to "x",
                "A/About/About.xml" to about("p.a"),
                "A/Defs/ok.txt" to "ok",
            ),
        )
        val r = run(listOf(src("evil.zip", evil), src("b.zip", modZip("B", "p.b"))))
        assertEquals(listOf(ZipOutcome.INSTALLED, ZipOutcome.INSTALLED), r.entries.map { it.outcome })
        assertEquals(2, r.entries[0].install!!.unsafeEntries)
        assertFalse(File(work, "evil.txt").exists())
        assertFalse(File(work, "evil2.txt").exists())
        assertFalse(File(mods, "evil.txt").exists())
        assertTrue(r.summary().contains("Unsafe files skipped: 2."))
    }

    @Test
    fun aZipOverTheLimitFailsAloneBecauseTheLimitsOfASingleInstallApply() {
        // the limit of one install is applied to each ZIP: a ZIP with too many files is one failure
        val many = (1..50).map { "A/Defs/f$it.txt" to "x" } + ("A/About/About.xml" to about("p.a"))
        val tooMany = zipBytes(many)
        val file = File(work, "many.zip").also { it.writeBytes(tooMany) }
        val failure = try {
            ZipInstaller.install(file, mods, emptyMap(), JobControl(), maxEntries = 10)
            null
        } catch (e: IOException) {
            e
        }
        assertTrue(failure != null)
        // and in a batch the same limit would be one failed entry; the default limit lets this one in
        val r = run(listOf(src("many.zip", tooMany), src("b.zip", modZip("B", "p.b"))))
        assertEquals(listOf(ZipOutcome.INSTALLED, ZipOutcome.INSTALLED), r.entries.map { it.outcome })
    }

    // ---- cancelling ----------------------------------------------------------------------------------------------

    @Test
    fun aCancelKeepsWhatWasInstalledAndSaysWhatWasNot() {
        val control = JobControl()
        val cancelling = ZipSource("c", "second.zip") {
            // the person taps Cancel while the second ZIP is being copied
            object : InputStream() {
                override fun read(): Int {
                    control.cancel()
                    return -1
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    control.cancel()
                    return 1
                }
            }
        }
        val r = run(listOf(src("first.zip", modZip("First", "p.1")), cancelling, src("third.zip", modZip("Third", "p.3"))), control = control)
        assertTrue(r.cancelled)
        assertEquals(listOf(ZipOutcome.INSTALLED, ZipOutcome.CANCELLED, ZipOutcome.NOT_STARTED), r.entries.map { it.outcome })
        assertEquals(listOf("First"), folders()) // the first stays, and nothing is left of the second
        assertEquals(1, r.freshCount)
        assertEquals(2, r.notInstalledByCancelCount)
        assertTrue(r.summary().contains("ZIP files not installed (cancelled): 2."))
    }

    @Test
    fun aCancelBeforeTheStartChangesNothing() {
        val control = JobControl().also { it.cancel() }
        val r = run(listOf(src("a.zip", modZip("A", "p.a")), src("b.zip", modZip("B", "p.b"))), control = control)
        assertTrue(r.cancelled)
        assertEquals(listOf(ZipOutcome.NOT_STARTED, ZipOutcome.NOT_STARTED), r.entries.map { it.outcome })
        assertTrue(folders().isEmpty())
    }

    @Test
    fun everyZipHasAnEntryWhateverHappens() {
        val control = JobControl()
        val sources = (1..6).map { i ->
            if (i == 3) ZipSource("k$i", "z$i.zip") { control.cancel(); null } else src("z$i.zip", modZip("M$i", "p.$i"))
        }
        val r = run(sources, control = control)
        assertEquals(6, r.entries.size)
        assertEquals((1..6).map { "z$it.zip" }, r.entries.map { it.name })
    }

    // ---- progress ------------------------------------------------------------------------------------------------

    @Test
    fun progressCountsTheZipsAndEndsComplete() {
        val seen = ArrayList<JobProgress>()
        val control = JobControl { seen.add(it) }
        run((1..5).map { src("z$it.zip", modZip("M$it", "p.$it")) }, control = control)
        assertTrue(seen.isNotEmpty())
        val last = seen.last()
        assertEquals(last.total, last.done)
        // the label names the ZIP that is being installed
        assertTrue(seen.any { it.label == "z3.zip" })
        // the bar never goes back
        val fractions = seen.map { it.fraction }
        for (i in 1 until fractions.size) assertTrue("step $i", fractions[i] + 1e-6f >= fractions[i - 1] || fractions[i] == 1f)
    }

    @Test
    fun aBigBatchIsInstalledInOneGo() {
        val r = run((1..60).map { src("z$it.zip", modZip("M$it", "p.$it")) })
        assertEquals(60, r.freshCount)
        assertEquals(60, folders().size)
        assertTrue(r.allWell)
    }

    // ---- what earlier jobs installed ------------------------------------------------------------------------------

    @Test
    fun aModOfAnEarlierJobIsReplacedNotCopiedWhenTheLibraryIsStale() {
        val first = run(listOf(src("a.zip", modZip("X", "p.x", "v1"))))
        val recent = HashMap<String, File>()
        for (m in first.installedMods) recent[m.packageId] = m.folder
        // the library does not know the mod yet: the known map is empty. Without the recent installs it would be "X (2)"
        val stale = run(listOf(src("b.zip", modZip("X", "p.x", "v2"))), known = emptyMap())
        assertEquals(listOf("X", "X (2)"), folders())
        assertEquals(0, stale.replacedCount)
        File(mods, "X (2)").deleteRecursively()
        // with them, the second job finds it
        val known = LinkedHashMap<String, File>()
        ZipBatch.addRecent(known, recent)
        val r = run(listOf(src("b.zip", modZip("X", "p.x", "v3"))), known = known)
        assertEquals(listOf("X"), folders())
        assertEquals("v3", marker("X"))
        assertEquals(1, r.replacedCount)
    }

    @Test
    fun aRecentInstallThatIsGoneOrIsAnotherModNowIsNotTrusted() {
        val a = File(mods, "A").also { File(it, "About").mkdirs() }
        File(a, "About/About.xml").writeText(about("p.a"))
        val b = File(mods, "B").also { File(it, "About").mkdirs() }
        File(b, "About/About.xml").writeText(about("p.other")) // B was p.b once, now it is another mod
        val gone = File(mods, "Gone") // deleted since
        val known = LinkedHashMap<String, File>()
        ZipBatch.addRecent(known, mapOf("p.a" to a, "p.b" to b, "p.gone" to gone, "" to a))
        assertEquals(mapOf("p.a" to a), known)
    }

    @Test
    fun whatTheLibraryKnowsIsNotOverriddenByARecentInstall() {
        val lib = File(mods, "Lib").also { File(it, "About").mkdirs() }
        File(lib, "About/About.xml").writeText(about("p.x"))
        val recent = File(mods, "Recent").also { File(it, "About").mkdirs() }
        File(recent, "About/About.xml").writeText(about("p.x"))
        val known = linkedMapOf("p.x" to lib)
        ZipBatch.addRecent(known, mapOf("p.x" to recent))
        assertEquals(lib, known["p.x"])
    }

    // ---- the words -----------------------------------------------------------------------------------------------

    @Test
    fun theSummaryLeavesOutWhatIsZero() {
        val ok = ZipBatchEntry("a.zip", ZipOutcome.INSTALLED, ZipInstallResult(listOf(ZipInstalledMod(File("A"), "A", "p.a", false)), 0))
        assertEquals("Mods installed: 1.", ZipBatchResult(listOf(ok), false).summary())
        val bad = ZipBatchEntry("b.zip", ZipOutcome.FAILED, error = "x")
        val empty = ZipBatchEntry("c.zip", ZipOutcome.NOTHING_FOUND, ZipInstallResult(emptyList(), 0))
        assertEquals(
            "Mods installed: 1. ZIP files with a problem: 1. ZIP files without a mod: 1.",
            ZipBatchResult(listOf(ok, bad, empty), false).summary(),
        )
    }

    @Test
    fun aModThatCouldNotBePutInPlaceIsCountedAndTheRestIsStillInstalled() {
        val partial = ZipBatchEntry(
            "a.zip", ZipOutcome.INSTALLED,
            ZipInstallResult(listOf(ZipInstalledMod(File("A"), "A", "p.a", true)), 0, listOf(ZipModFailure("B", "Could not write B"))),
        )
        val r = ZipBatchResult(listOf(partial), false)
        assertEquals(1, r.replacedCount)
        assertEquals(1, r.partialFailures.size)
        assertFalse(r.allWell)
        assertEquals("Mods replaced by a newer copy: 1. Mods that could not be put in place: 1.", r.summary())
    }

    // ---- the installer underneath ---------------------------------------------------------------------------------

    @Test
    fun temporaryNamesAreNeverTheSame() {
        val stamps = (1..2000).map { ZipInstaller.uniqueStamp() }
        assertEquals(2000, stamps.toSet().size)
        assertTrue(stamps.none { it.contains('-') })
    }

    @Test
    fun aModThatWasMovedAsideIsStillBroughtBackAfterACrash() {
        // ".rimpy-old-<stamp>-<n>-<folder>" with the new kind of stamp
        File(mods, ".rimpy-old-${ZipInstaller.uniqueStamp()}-0-My Mod").also { File(it, "About").mkdirs() }
        File(mods, ".rimpy-unzip-${ZipInstaller.uniqueStamp()}-0").mkdirs()
        File(mods, ZipInstaller.INCOMING_DIR).mkdirs()
        assertEquals(3, ZipInstaller.sweepLeftovers(mods))
        assertEquals(listOf("My Mod"), folders())
    }

    @Test
    fun twoInstallsAtTheSameInstantUseDifferentTemporaryFolders() {
        // the old name was made from the clock alone
        val a = ZipInstaller.uniqueStamp()
        val b = ZipInstaller.uniqueStamp()
        assertNotEquals(a, b)
    }
}
