package com.rimpydroid.manager.core

import java.io.File
import java.io.IOException

/** What became of one mod that was to be copied into the folder of a collection. */
enum class CopyOutcome { COPIED, UP_TO_DATE, NO_SPACE, FAILED }

/** What [CollectionFolders.sync] did for one collection. */
data class FolderSync(
    val copied: Int = 0,
    val upToDate: Int = 0,
    val noSpace: Int = 0,
    val failed: Int = 0,
    /** Mods of the collection that are not installed (so there is nothing to copy yet). */
    val notInstalled: Int = 0,
) {
    val problems: Int get() = noSpace + failed
}

/** What [CollectionFolders.restoreMissing] did: the mods it brought back, and the ones no folder has a copy of. */
data class FolderRestore(
    val restored: List<Long> = emptyList(),
    /** The mod folders that were brought back, in the Mods folder. */
    val restoredDirs: List<File> = emptyList(),
    val notFound: List<Long> = emptyList(),
    val noSpace: Int = 0,
    val failed: Int = 0,
) {
    val problems: Int get() = noSpace + failed
}

/** How the folder of a collection stands: its name in the Collections folder and how many installed mods it holds. */
data class FolderInfo(val name: String, val copied: Int)

/**
 * The folder of each collection inside the Collections folder of the RimpyDroid folder:
 *
 *   RimpyDroid/Collections/<collection>/Mods/<mod folders>
 *
 * Every collection has its own copies of its mods, so deleting a collection (or a mod in the Mods folder) never takes
 * mods away from another collection or from the Mods folder, and a collection can be played on its own by zipping the
 * Mods folder inside its folder. The folders are named after the collection; a small marker file inside each one says
 * which collection it belongs to, so the folder is found again after the collection was renamed on Steam, or added
 * again after it was removed. Pure JVM.
 */
object CollectionFolders {

    /** A file in the folder of a collection that holds the Workshop id of the collection. */
    const val MARKER = ".rimpydroid-collection"

    const val MODS = "Mods"

    private const val MAX_NAME = 80

    /** Left free on the phone after a copy, so that a copy never fills the storage up. */
    private const val SPACE_MARGIN = 256L * 1024 * 1024

    /** DepotDownloader's bookkeeping: it is of no use in a copy. */
    private const val SKIPPED = ".DepotDownloader"
    private val SKIP = setOf(SKIPPED)

    /** A mod that is being copied is named like this until it is complete; the old copy is called ".old-" meanwhile. */
    private const val COPYING = ".copying-"
    private const val OLD = ".old-"

    /**
     * The name of the folder for a collection titled [title]. Characters that a phone's shared storage (or Windows,
     * where the folder may end up) does not allow are replaced: "Convergence: era of cultivation" becomes
     * "Convergence - era of cultivation".
     */
    fun folderName(title: String, id: Long): String {
        var s = title.trim()
        s = s.replace(Regex("\\s*:\\s*"), " - ")
        s = s.replace(Regex("[\\\\/*?\"<>|\\p{Cntrl}]"), "-")
        s = s.replace(Regex("\\s+"), " ")
        s = s.take(MAX_NAME).trim().trimStart('.', ' ').trimEnd('.', ' ', '-')
        return if (s.isEmpty()) id.toString() else s
    }

    fun modsDirOf(folder: File): File = File(folder, MODS)

    private fun readMarker(folder: File): Long? =
        FileUtil.readTextOrNull(File(folder, MARKER), 1024)?.trim()?.toLongOrNull()

    /** The folder that belongs to collection [id], wherever it is called now, or null when it has none. */
    fun findFolder(collectionsDir: File, id: Long): File? {
        val dirs = collectionsDir.listFiles { f -> f.isDirectory } ?: return null
        return dirs.sortedBy { it.name }.firstOrNull { readMarker(it) == id }
    }

    /**
     * The folder of [record], made (with its Mods folder and the marker) when it does not exist yet. A name that is
     * taken by something else, such as a folder of the person's own, is not used: "<name> (<id>)" is.
     * Returns null when it cannot be made.
     */
    fun ensureFolder(collectionsDir: File, record: CollectionRecord): File? {
        findFolder(collectionsDir, record.id)?.let { found ->
            modsDirOf(found).mkdirs()
            return found
        }
        try {
            val base = folderName(record.title, record.id)
            var dir = File(collectionsDir, base)
            var n = 1
            while (dir.exists()) {
                dir = File(collectionsDir, if (n == 1) "$base (${record.id})" else "$base (${record.id}) $n")
                n++
            }
            if (!modsDirOf(dir).mkdirs() && !modsDirOf(dir).isDirectory) return null
            FileUtil.writeTextAtomic(File(dir, MARKER), record.id.toString())
            return dir
        } catch (e: IOException) {
            return null
        } catch (e: SecurityException) {
            return null
        }
    }

    /**
     * Whether the copy in [dst] is missing or older than [src]. The manifest that RimpyDroid recorded when it
     * downloaded the mod decides; a mod without one is compared by its number of files and their size.
     */
    fun needsCopy(src: File, dst: File): Boolean {
        if (!dst.isDirectory) return true
        val s = InstallInfo.installedManifest(src)
        val d = InstallInfo.read(dst)?.manifest
        if (s != null && d != null) return s != d
        return signature(src) != signature(dst)
    }

    /** Number of files and their size below [dir], without DepotDownloader's folder. */
    private fun signature(dir: File): Pair<Int, Long> = FileUtil.signature(dir, SKIP)

    /**
     * Copies the mod folder [src] into [modsDir] under the same name, unless the copy there is up to date. A mod is
     * copied beside the old copy, checked (the same number of files and bytes), and then swapped in, so that a copy that
     * fails or is stopped halfway leaves the old copy as it was. Throws [JobCancelled] when [control] was cancelled.
     */
    fun copyMod(src: File, modsDir: File, control: JobControl = JobControl()): CopyOutcome {
        if (!src.isDirectory) return CopyOutcome.FAILED
        val tmp = File(modsDir, COPYING + src.name)
        val old = File(modsDir, OLD + src.name)
        try {
            control.check()
            if (!modsDir.isDirectory && !modsDir.mkdirs() && !modsDir.isDirectory) return CopyOutcome.FAILED
            val dst = File(modsDir, src.name)
            if (!needsCopy(src, dst)) return CopyOutcome.UP_TO_DATE
            if (modsDir.usableSpace < FileUtil.dirSize(src) + SPACE_MARGIN) return CopyOutcome.NO_SPACE
            FileUtil.deleteRecursive(tmp)
            FileUtil.deleteRecursive(old)
            FileUtil.copyTree(src, tmp, SKIP, control)
            if (signature(src) != signature(tmp)) {
                FileUtil.deleteRecursive(tmp)
                return CopyOutcome.FAILED
            }
            if (dst.exists()) {
                if (!dst.renameTo(old)) {
                    FileUtil.deleteRecursive(tmp)
                    return CopyOutcome.FAILED
                }
            }
            if (!tmp.renameTo(dst)) {
                // put the old copy back: a failed swap must not cost the copy that was there
                if (old.exists()) old.renameTo(dst)
                FileUtil.deleteRecursive(tmp)
                return CopyOutcome.FAILED
            }
            FileUtil.deleteRecursive(old)
            return CopyOutcome.COPIED
        } catch (e: JobCancelled) {
            FileUtil.deleteRecursive(tmp)
            throw e
        } catch (e: IOException) {
            FileUtil.deleteRecursive(tmp)
            return CopyOutcome.FAILED
        } catch (e: SecurityException) {
            return CopyOutcome.FAILED
        }
    }

    /**
     * Removes what a copy that was cut short (the app was closed, the phone switched off) left in [modsDir]: the
     * half-made ".copying-" folders and, when the swap itself was cut, the ".old-" folder is put back as the mod
     * when the mod is gone. Returns how many leftovers were dealt with.
     */
    fun sweepLeftovers(modsDir: File): Int {
        var n = 0
        for (d in modsDir.listFiles { f -> f.isDirectory }.orEmpty()) {
            if (d.name.startsWith(COPYING)) {
                if (FileUtil.deleteRecursive(d)) n++
            } else if (d.name.startsWith(OLD)) {
                val mod = File(modsDir, d.name.removePrefix(OLD))
                if (mod.exists()) {
                    if (FileUtil.deleteRecursive(d)) n++
                } else if (d.renameTo(mod)) {
                    n++
                }
            }
        }
        return n
    }

    /** [sweepLeftovers] in the Mods folder of every collection folder. */
    fun sweepAll(collectionsDir: File): Int {
        var n = 0
        for (folder in collectionsDir.listFiles { f -> f.isDirectory }.orEmpty()) {
            val mods = modsDirOf(folder)
            if (mods.isDirectory) n += sweepLeftovers(mods)
        }
        return n
    }

    /** The Workshop id of the mod in folder [dir]: what RimpyDroid recorded, About/PublishedFileId.txt, or a numeric folder name. */
    fun workshopIdOf(dir: File): Long? {
        InstallInfo.read(dir)?.workshopId?.takeIf { it > 0 }?.let { return it }
        val about = FileUtil.childIgnoreCase(dir, "About") ?: dir
        return ModScanner.readWorkshopId(dir, about)
    }

    /**
     * The mod folders in [modsDir] by the id they have in collections: the Workshop id, or for a folder that has none
     * (a mod from outside the Workshop) the id made from its name (see [LocalIds]). Leftovers (dot folders) are skipped.
     */
    fun copiesIn(modsDir: File): Map<Long, File> {
        val out = LinkedHashMap<Long, File>()
        for (d in modsDir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().sortedBy { it.name }) {
            val id = workshopIdOf(d) ?: LocalIds.of(d.name)
            out.putIfAbsent(id, d)
        }
        return out
    }

    /** All the collection folders: those with a marker file, whatever they are called. */
    fun allFolders(collectionsDir: File): List<File> =
        collectionsDir.listFiles { f -> f.isDirectory && readMarker(f) != null }.orEmpty().sortedBy { it.name }

    /**
     * Brings mods that are gone from the Mods folder back from the folders of the collections: the mods of
     * [wanted] that are not in [installed]. The folder of collection [preferred] is looked in first, then the others.
     * A mod that no folder has a copy of is listed in [FolderRestore.notFound]; it has to be downloaded.
     */
    fun restoreMissing(
        collectionsDir: File,
        modsDir: File,
        wanted: Collection<Long>,
        installed: Set<Long>,
        preferred: Long? = null,
        control: JobControl = JobControl(),
    ): FolderRestore {
        val todo = wanted.filter { it !in installed }.distinct()
        if (todo.isEmpty()) return FolderRestore()
        val folders = allFolders(collectionsDir).sortedBy { if (preferred != null && readMarker(it) == preferred) 0 else 1 }
        val indexes = folders.map { modsDirOf(it) }.filter { it.isDirectory }.map { copiesIn(it) }
        val restored = ArrayList<Long>()
        val restoredDirs = ArrayList<File>()
        val notFound = ArrayList<Long>()
        var noSpace = 0
        var failed = 0
        for ((i, id) in todo.withIndex()) {
            control.check()
            control.report(i, todo.size)
            val copy = indexes.firstNotNullOfOrNull { it[id] }
            if (copy == null) {
                notFound.add(id)
                continue
            }
            when (copyMod(copy, modsDir, control)) {
                CopyOutcome.COPIED, CopyOutcome.UP_TO_DATE -> {
                    restored.add(id)
                    restoredDirs.add(File(modsDir, copy.name))
                }
                CopyOutcome.NO_SPACE -> noSpace++
                CopyOutcome.FAILED -> failed++
            }
        }
        control.report(todo.size, todo.size)
        return FolderRestore(restored, restoredDirs, notFound, noSpace, failed)
    }

    /** Which of the mods [wanted] have a copy in the folder of some collection (so they need not be downloaded again). */
    fun available(collectionsDir: File, wanted: Collection<Long>): Set<Long> {
        if (wanted.isEmpty()) return emptySet()
        val want = wanted.toHashSet()
        val found = HashSet<Long>()
        for (folder in allFolders(collectionsDir)) {
            val mods = modsDirOf(folder)
            if (!mods.isDirectory) continue
            for (id in copiesIn(mods).keys) if (id in want) found.add(id)
            if (found.size == want.size) break
        }
        return found
    }

    /**
     * Deletes the copy of the mod [workshopId] from the folder of [record]; nothing else. True when it is gone (or was
     * never there).
     */
    fun removeCopy(collectionsDir: File, record: CollectionRecord, workshopId: Long): Boolean {
        val folder = findFolder(collectionsDir, record.id) ?: return true
        val copy = copiesIn(modsDirOf(folder))[workshopId] ?: return true
        return FileUtil.deleteRecursive(copy)
    }

    /** Gives the folder of [record] the name that fits its title, after the collection was renamed. False when it could not be. */
    fun renameFolder(collectionsDir: File, record: CollectionRecord): Boolean {
        val folder = findFolder(collectionsDir, record.id) ?: return true
        val base = folderName(record.title, record.id)
        if (folder.name == base) return true
        val target = File(collectionsDir, base)
        if (target.exists()) return false
        return folder.renameTo(target)
    }

    /**
     * Copies the installed mods of [record] into its folder in [collectionsDir]: all of them, or only the ones whose
     * Workshop id is in [only]. [installed] maps Workshop ids to the mods on disk. The folder is made when something
     * is to be copied into it; a collection with nothing installed gets no folder.
     */
    fun sync(
        collectionsDir: File,
        record: CollectionRecord,
        installed: Map<Long, ModEntry>,
        only: Set<Long>? = null,
        control: JobControl = JobControl(),
    ): FolderSync {
        val wanted = record.members.filter { only == null || it.id in only }
        val have = wanted.mapNotNull { installed[it.id] }.distinctBy { it.key }
        val notInstalled = wanted.size - have.size
        if (have.isEmpty()) return FolderSync(notInstalled = notInstalled)
        val folder = ensureFolder(collectionsDir, record) ?: return FolderSync(failed = have.size, notInstalled = notInstalled)
        val modsDir = modsDirOf(folder)
        var copied = 0
        var upToDate = 0
        var noSpace = 0
        var failed = 0
        sweepLeftovers(modsDir)
        for ((i, mod) in have.withIndex()) {
            control.check()
            control.report(i, have.size, mod.name)
            when (copyMod(mod.dir, modsDir, control)) {
                CopyOutcome.COPIED -> copied++
                CopyOutcome.UP_TO_DATE -> upToDate++
                CopyOutcome.NO_SPACE -> noSpace++
                CopyOutcome.FAILED -> failed++
            }
        }
        control.report(have.size, have.size)
        return FolderSync(copied, upToDate, noSpace, failed, notInstalled)
    }

    /** How the folder of [record] stands, or null when it has none yet. */
    fun info(collectionsDir: File, record: CollectionRecord, installed: Map<Long, ModEntry>): FolderInfo? {
        val folder = findFolder(collectionsDir, record.id) ?: return null
        val modsDir = modsDirOf(folder)
        val copied = record.members.mapNotNull { installed[it.id] }.distinctBy { it.key }
            .count { File(modsDir, it.dir.name).isDirectory }
        return FolderInfo(folder.name, copied)
    }

    /** Deletes the folder of collection [id] with the copies in it, and nothing else. True when it is gone (or never was). */
    fun deleteFolder(collectionsDir: File, id: Long): Boolean {
        val folder = findFolder(collectionsDir, id) ?: return true
        return FileUtil.deleteRecursive(folder)
    }
}
