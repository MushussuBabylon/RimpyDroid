package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * The recycle bin when things go wrong: another storage (a rename is not possible), a disk that is full, a delete that
 * fails half way, a note that cannot be written. In every case the mod must be whole in at least one place, and the
 * person must be told why. The operations that fail are injected (see [TrashOps]); the folders are real. Pure JVM.
 */
class TrashHardeningTests {

    private fun tmp(): File = Files.createTempDirectory("rimpydroid-trash2").toFile()

    private fun about(id: String) =
        "<ModMetaData><name>$id</name><packageId>$id</packageId><supportedVersions><li>1.6</li></supportedVersions></ModMetaData>"

    private fun mod(parent: File, folder: String, id: String = folder.lowercase(), stamp: Long = 1_000_000_000L): File {
        val d = File(parent, folder)
        File(d, "About").mkdirs()
        File(d, "Defs/Sub").mkdirs()
        File(d, "About/About.xml").writeText(about(id))
        File(d, "Defs/a.xml").writeText("aaaa")
        File(d, "Defs/Sub/b.xml").writeText("bbbbbb")
        stampTree(d, stamp)
        return d
    }

    /** Gives every file and folder of [d] the time [t] (adding a file changes the time of its folder, so this is done last). */
    private fun stampTree(d: File, t: Long) {
        for (c in d.listFiles().orEmpty()) if (c.isDirectory) stampTree(c, t) else c.setLastModified(t)
        d.setLastModified(t)
    }

    private fun sig(d: File) = FileUtil.signature(d)

    /**
     * Real operations, except the ones a test overrides. A rename of [from] into another folder fails: that is "another
     * storage". A rename inside its own folder (what the bin does to retire an entry) works, as it does on a real disk.
     */
    private open class Ops(private val from: File? = null) : TrashOps {
        var copyCalls = 0
        override fun rename(from: File, to: File): Boolean =
            if (this.from != null && from == this.from && to.parentFile != from.parentFile) false else from.renameTo(to)
        override fun copy(src: File, dst: File) {
            copyCalls++
            FileUtil.copyTree(src, dst, preserveTimes = true)
        }
        override fun delete(f: File): Boolean = FileUtil.deleteRecursive(f)
        override fun freeSpace(dir: File): Long = 0L // unknown
        override fun writeText(file: File, text: String) = FileUtil.writeTextAtomic(file, text)
    }

    private fun binIsClean(bin: File): Boolean = bin.listFiles().orEmpty().isEmpty()

    // ---- the ordinary moves keep working ----------------------------------------------------------------

    @Test
    fun sameStorageIsARenameAndKeepsTheTimes() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val before = sig(m)
        val trash = Trash(File(root, "Trash"))
        val res = trash.moveInDetailed(m, "Alpha mod", 7L, 5000L) as TrashMove.Moved
        assertFalse(res.leftover)
        assertFalse(m.exists())
        assertEquals(before, sig(res.entry.dir))
        assertEquals(1_000_000_000L, File(res.entry.dir, "About/About.xml").lastModified())
    }

    @Test
    fun anotherStorageCopiesChecksAndRemovesTheOriginalAndKeepsTheTimes() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val before = sig(m)
        val ops = Ops(from = m)
        val trash = Trash(File(root, "Trash"), ops)
        val res = trash.moveInDetailed(m, "Alpha mod", null, 5000L) as TrashMove.Moved
        assertEquals(1, ops.copyCalls)
        assertFalse(res.leftover)
        assertFalse(m.exists())
        assertEquals(before, sig(res.entry.dir))
        assertEquals(1_000_000_000L, File(res.entry.dir, "About/About.xml").lastModified())
        assertEquals(1_000_000_000L, File(res.entry.dir, "Defs/Sub/b.xml").lastModified())
        assertEquals(1_000_000_000L, res.entry.dir.lastModified())
        // no temporary name is left behind in the entry
        assertEquals(listOf("mod", "trash.json"), res.entry.dir.parentFile.list()!!.sorted())
        assertEquals(1, trash.list().size)
    }

    @Test
    fun aModThatIsNotThereGivesAReasonNotACrash() {
        val root = tmp()
        val res = Trash(File(root, "Trash")).moveInDetailed(File(root, "Nope"), "N", null, 1L)
        assertTrue(res is TrashMove.Failed)
        assertEquals(TrashFailure.MISSING, (res as TrashMove.Failed).why)
    }

    // ---- nothing is lost when the copy goes wrong -----------------------------------------------------------

    @Test
    fun aFullDiskWhileCopyingLeavesTheModAndTheBinClean() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val before = sig(m)
        val ops = object : Ops(from = m) {
            override fun copy(src: File, dst: File) {
                File(dst, "Defs").mkdirs()
                File(dst, "Defs/a.xml").writeText("half") // some of it is written
                throw IOException("No space left on device")
            }
        }
        val bin = File(root, "Trash")
        val res = Trash(bin, ops).moveInDetailed(m, "Alpha mod", null, 5000L) as TrashMove.Failed
        assertEquals(TrashFailure.NO_ROOM, res.why)
        assertTrue(res.message.contains("room", ignoreCase = true))
        assertEquals(before, sig(m))
        assertTrue(binIsClean(bin))
    }

    @Test
    fun anOtherCopyErrorSaysWhatTheSystemSaidAndLeavesEverythingClean() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val before = sig(m)
        val ops = object : Ops(from = m) {
            override fun copy(src: File, dst: File) = throw IOException("Permission denied")
        }
        val bin = File(root, "Trash")
        val res = Trash(bin, ops).moveInDetailed(m, "Alpha mod", null, 5000L) as TrashMove.Failed
        assertEquals(TrashFailure.COPY, res.why)
        assertTrue(res.message.contains("Permission denied"))
        assertEquals(before, sig(m))
        assertTrue(binIsClean(bin))
    }

    @Test
    fun aCopyThatComesOutIncompleteIsNotTrustedAndTheOriginalStays() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val before = sig(m)
        val ops = object : Ops(from = m) {
            override fun copy(src: File, dst: File) {
                FileUtil.copyTree(src, dst, preserveTimes = true)
                File(dst, "Defs/Sub/b.xml").delete() // a file did not make it
            }
        }
        val bin = File(root, "Trash")
        val res = Trash(bin, ops).moveInDetailed(m, "Alpha mod", null, 5000L) as TrashMove.Failed
        assertEquals(TrashFailure.COPY, res.why)
        assertEquals(before, sig(m))
        assertTrue(binIsClean(bin))
    }

    @Test
    fun notEnoughRoomIsToldWithTheNumbersBeforeAnythingIsCopied() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val ops = object : Ops(from = m) {
            override fun freeSpace(dir: File): Long = 1024L
        }
        val bin = File(root, "Trash")
        val res = Trash(bin, ops).moveInDetailed(m, "Alpha mod", null, 5000L) as TrashMove.Failed
        assertEquals(TrashFailure.NO_ROOM, res.why)
        assertEquals(0, ops.copyCalls)
        assertTrue(res.message.contains("1.0 KB") || res.message.contains("1024") || res.message.contains("KB"))
        assertTrue(m.isDirectory)
        assertTrue(binIsClean(bin))
    }

    @Test
    fun theNoteIsWrittenBeforeTheModMovesSoAFailedNoteMovesNothing() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val before = sig(m)
        val ops = object : Ops() {
            override fun writeText(file: File, text: String) = throw IOException("disk error")
        }
        val bin = File(root, "Trash")
        val res = Trash(bin, ops).moveInDetailed(m, "Alpha mod", null, 5000L)
        assertTrue(res is TrashMove.Failed)
        assertEquals(before, sig(m))
        assertTrue(binIsClean(bin))
    }

    @Test
    fun theBinFolderThatCannotBeMadeIsAReason() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        File(root, "Trash").writeText("a file where the folder should be")
        val res = Trash(File(root, "Trash")).moveInDetailed(m, "Alpha mod", null, 5000L)
        assertEquals(TrashFailure.FOLDER, (res as TrashMove.Failed).why)
        assertTrue(m.isDirectory)
    }

    // ---- the original that cannot be removed: the data-loss case ------------------------------------------

    /** A delete that removes everything except [keep] (a file that cannot be deleted), like a read-only file on another storage. */
    private class StubbornDelete(from: File, private val keep: String) : Ops(from) {
        override fun delete(f: File): Boolean {
            if (!f.path.contains("Mods")) return FileUtil.deleteRecursive(f) // only the original is stubborn
            var ok = true
            fun walk(d: File) {
                for (c in d.listFiles().orEmpty()) {
                    if (c.isDirectory) walk(c)
                    else if (c.name == keep) ok = false
                    else c.delete()
                }
                if (d.listFiles().orEmpty().isEmpty()) d.delete()
            }
            walk(f)
            return ok
        }
    }

    @Test
    fun anOriginalThatCannotBeRemovedIsPutBackWholeAndTheMoveFails() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val before = sig(m)
        val bin = File(root, "Trash")
        val res = Trash(bin, StubbornDelete(m, keep = "a.xml")).moveInDetailed(m, "Alpha mod", null, 5000L)
        assertTrue(res is TrashMove.Failed)
        assertEquals(TrashFailure.STAYS, (res as TrashMove.Failed).why)
        // the old code deleted the copy here and left the mod without its other files: now it is whole where it was
        assertEquals(before, sig(m))
        assertEquals("aaaa", File(m, "Defs/a.xml").readText())
        assertEquals("bbbbbb", File(m, "Defs/Sub/b.xml").readText())
        assertTrue(binIsClean(bin))
    }

    @Test
    fun ifTheOriginalCannotBeMadeWholeAgainTheCopyInTheBinIsKept() {
        val root = tmp()
        val m = mod(File(root, "Mods"), "Alpha")
        val before = sig(m)
        val bin = File(root, "Trash")
        val ops = object : Ops(from = m) {
            override fun delete(f: File): Boolean {
                if (!f.path.contains("Mods")) return FileUtil.deleteRecursive(f)
                // removes most of it, and leaves a FILE where the folder "Defs" was, so it cannot be put back
                FileUtil.deleteRecursive(File(f, "Defs"))
                File(f, "Defs").writeText("in the way")
                File(f, "About/About.xml").delete()
                return false
            }
        }
        val res = Trash(bin, ops).moveInDetailed(m, "Alpha mod", null, 5000L)
        assertTrue(res is TrashMove.Moved)
        res as TrashMove.Moved
        assertTrue(res.leftover)
        // nothing is lost: the bin has all of the mod
        assertEquals(before, sig(res.entry.dir))
        assertEquals("bbbbbb", File(res.entry.dir, "Defs/Sub/b.xml").readText())
        assertEquals(1, Trash(bin).list().size)
    }

    // ---- restoring -----------------------------------------------------------------------------------------------

    @Test
    fun restoringAcrossStoragesKeepsTheTimesAndLeavesNoStagingFolder() {
        val root = tmp()
        val mods = File(root, "Mods")
        val m = mod(mods, "Alpha")
        val before = sig(m)
        val bin = File(root, "Trash")
        val trash = Trash(bin)
        val entry = trash.moveIn(m, "Alpha mod", null, 5000L)!!

        val ops = object : Ops(from = entry.dir) {}
        val res = Trash(bin, ops).restoreDetailed(entry, mods)
        assertTrue(res is TrashRestore.Restored)
        res as TrashRestore.Restored
        assertEquals(1, ops.copyCalls)
        assertEquals(File(mods, "Alpha"), res.folder)
        assertEquals(before, sig(res.folder))
        assertEquals(1_000_000_000L, File(res.folder, "About/About.xml").lastModified())
        assertEquals(1_000_000_000L, res.folder.lastModified())
        assertEquals(listOf("Alpha"), mods.list()!!.toList())
        assertTrue(Trash(bin).list().isEmpty())
        assertTrue(binIsClean(bin))
    }

    @Test
    fun aRestoreThatCannotDeleteTheEntryStillRestoresAndTheBrokenEntryIsNotListed() {
        val root = tmp()
        val mods = File(root, "Mods")
        val m = mod(mods, "Alpha")
        val bin = File(root, "Trash")
        val entry = Trash(bin).moveIn(m, "Alpha mod", null, 5000L)!!
        val ops = object : Ops(from = entry.dir) {
            override fun delete(f: File): Boolean {
                if (f.path.contains("Trash")) {
                    File(f, "trash.json").delete() // most of it goes, the entry cannot go completely
                    return false
                }
                return FileUtil.deleteRecursive(f)
            }
        }
        val res = Trash(bin, ops).restoreDetailed(entry, mods) as TrashRestore.Restored
        assertTrue(res.leftover)
        assertTrue(File(mods, "Alpha/About/About.xml").isFile)
        // what is left in the bin does not look like a whole mod that could be "restored" a second time
        assertTrue(Trash(bin).list().isEmpty())
    }

    @Test
    fun aRestoreThatComesOutIncompleteKeepsTheModInTheBinAndRemovesTheStaging() {
        val root = tmp()
        val mods = File(root, "Mods")
        val m = mod(mods, "Alpha")
        val bin = File(root, "Trash")
        val entry = Trash(bin).moveIn(m, "Alpha mod", null, 5000L)!!
        val before = sig(entry.dir)
        val ops = object : Ops(from = entry.dir) {
            override fun copy(src: File, dst: File) {
                FileUtil.copyTree(src, dst, preserveTimes = true)
                File(dst, "Defs/a.xml").delete()
            }
        }
        val res = Trash(bin, ops).restoreDetailed(entry, mods)
        assertEquals(TrashFailure.COPY, (res as TrashRestore.Failed).why)
        assertEquals(before, sig(entry.dir))
        assertTrue(mods.list().orEmpty().isEmpty())
        assertEquals(1, Trash(bin).list().size)
    }

    @Test
    fun aRestoreWithNoRoomSaysSoAndChangesNothing() {
        val root = tmp()
        val mods = File(root, "Mods")
        val m = mod(mods, "Alpha")
        val bin = File(root, "Trash")
        val entry = Trash(bin).moveIn(m, "Alpha mod", null, 5000L)!!
        val ops = object : Ops(from = entry.dir) {
            override fun freeSpace(dir: File): Long = 10L
        }
        val res = Trash(bin, ops).restoreDetailed(entry, mods) as TrashRestore.Failed
        assertEquals(TrashFailure.NO_ROOM, res.why)
        assertEquals(0, ops.copyCalls)
        assertEquals(1, Trash(bin).list().size)
    }

    @Test
    fun aFolderNameThatIsTakenGetsRestoredAsAnotherName() {
        val root = tmp()
        val mods = File(root, "Mods")
        val bin = File(root, "Trash")
        val entry = Trash(bin).moveIn(mod(mods, "Alpha"), "Alpha", null, 5000L)!!
        mod(mods, "Alpha", id = "other.alpha")
        val res = Trash(bin).restoreDetailed(entry, mods) as TrashRestore.Restored
        assertEquals("Alpha (restored)", res.folder.name)
    }

    // ---- leftovers of a move that was cut short ---------------------------------------------------------------

    @Test
    fun anEntryWithoutAModIsSweptOnlyWhenItIsOldEnough() {
        val root = tmp()
        val bin = File(root, "Trash")
        val whole = Trash(bin).moveIn(mod(File(root, "Mods"), "Whole"), "Whole", null, 5000L)!!
        val oldCut = File(bin, "111-cut").also { File(it, "mod.part").mkdirs(); it.setLastModified(1_000L) }
        val freshCut = File(bin, "222-cut").also { File(it, "mod.part").mkdirs(); it.setLastModified(1_000_000L) }
        val n = Trash(bin).sweepIncomplete(now = 1_000_000L + 60_000L, olderThanMs = 10 * 60_000L)
        assertEquals(1, n)
        assertFalse(oldCut.exists())
        assertTrue(freshCut.exists())
        assertTrue(whole.dir.isDirectory)
    }

    @Test
    fun aRestoreStagingFolderInTheModsFolderIsSweptWithTheOtherLeftovers() {
        val mods = File(tmp(), "Mods")
        val stage = File(mods, Trash.RESTORE_PREFIX + "123-Alpha")
        File(stage, "About").mkdirs()
        val real = mod(mods, "Real")
        assertEquals(1, ZipInstaller.sweepLeftovers(mods))
        assertFalse(stage.exists())
        assertTrue(real.isDirectory)
    }

    @Test
    fun theScannerDoesNotTakeAStagingFolderForAMod() {
        val mods = File(tmp(), "Mods")
        mod(mods, "Real")
        val stage = File(mods, Trash.RESTORE_PREFIX + "123-Alpha")
        File(stage, "About").mkdirs()
        File(stage, "About/About.xml").writeText(about("alpha"))
        val found = ModScanner.scan(null, mods, GameVersion.parse("1.6.4633 rev1261")).mods
        assertEquals(listOf("Real"), found.map { it.dir.name })
    }

    @Test
    fun manyModsMovedAtTheSameMomentGetOwnEntries() {
        val root = tmp()
        val mods = File(root, "Mods")
        val trash = Trash(File(root, "Trash"))
        repeat(4) { i -> assertNotNull(trash.moveIn(mod(mods, "Same", id = "same$i"), "Same $i", null, 777L)) }
        assertEquals(4, trash.list().size)
    }

    // ---- the flow of the report: Clean up -> Duplicate copies -> Recycle -> Undo ----------------------------

    private fun scan(mods: File) = ModScanner.scan(null, mods, GameVersion.parse("1.6.4633 rev1261")).mods

    @Test
    fun recyclingTheExtraCopyAndUndoingItDoesNotChangeWhichCopyIsKept() {
        val root = tmp()
        val mods = File(root, "Mods")
        val old = mod(mods, "FunOld", id = "same.fun", stamp = 1_000_000_000L)
        val new = mod(mods, "FunNew", id = "same.fun", stamp = 1_500_000_000L)
        val first = Cleanup.select(CleanupKind.DUPLICATES, scan(mods), emptyList(), null)
        assertEquals(listOf(old), first.map { it.dir })

        val bin = File(root, "Trash")
        // the bin is on another storage than the Mods folder (that is what breaks a plain rename)
        val toBin = Trash(bin, Ops(from = old))
        val entry = (toBin.moveInDetailed(old, first[0].name, null, 5000L) as TrashMove.Moved).entry
        assertFalse(old.exists())
        assertEquals(listOf("FunNew"), scan(mods).map { it.dir.name })

        val back = Trash(bin, Ops(from = entry.dir)).restoreDetailed(entry, mods) as TrashRestore.Restored
        assertEquals(old, back.folder)
        // the copy that comes back is as old as it was, so it is still the extra one and the new one is still the one that is used
        val second = Cleanup.select(CleanupKind.DUPLICATES, scan(mods), emptyList(), null)
        assertEquals(listOf(old), second.map { it.dir })
    }

    @Test
    fun aDuplicateWithAFileThatCannotBeDeletedStaysWholeAndNothingIsLost() {
        val root = tmp()
        val mods = File(root, "Mods")
        val old = mod(mods, "FunOld", id = "same.fun", stamp = 1_000_000_000L)
        mod(mods, "FunNew", id = "same.fun", stamp = 1_500_000_000L)
        val before = sig(old)
        val extra = Cleanup.select(CleanupKind.DUPLICATES, scan(mods), emptyList(), null).single()
        val bin = File(root, "Trash")
        val res = Trash(bin, StubbornDelete(old, "a.xml")).moveInDetailed(extra.dir, extra.name, null, 5000L)
        assertTrue(res is TrashMove.Failed)
        assertEquals(before, sig(old))
        assertEquals(2, scan(mods).size)
    }
}
