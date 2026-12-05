package com.rimpydroid.manager.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException

/**
 * One ZIP of an install that has many. [key] says which file it is (two picks of the same file are one), [name] is what the
 * person sees, [open] gives the bytes: a `content:` Uri of the file picker is read through it. It may return null or throw
 * when the file cannot be read.
 */
class ZipSource(val key: String, val name: String, val open: () -> InputStream?)

/** How one ZIP of a batch ended. */
enum class ZipOutcome {
    /** At least one mod was put into the Mods folder. */
    INSTALLED,

    /** The ZIP is fine but has no mod in it (no About/About.xml). */
    NOTHING_FOUND,

    /** The ZIP could not be read, is not a ZIP, is too big, or there was no room: [ZipBatchEntry.error] says. */
    FAILED,

    /** The person cancelled while this one was being installed: nothing of it is left. */
    CANCELLED,

    /** The job was cancelled before it came to this one. */
    NOT_STARTED,
}

/** What became of one ZIP. [cause] is only for the log. */
class ZipBatchEntry(
    val name: String,
    val outcome: ZipOutcome,
    val install: ZipInstallResult? = null,
    val error: String? = null,
    val cause: Throwable? = null,
)

/** What became of all the ZIPs of a batch, in the order they were picked. Every one of them has an entry. */
class ZipBatchResult(val entries: List<ZipBatchEntry>, val cancelled: Boolean) {

    /** Every mod that was put into the Mods folder, whichever ZIP it came from. */
    val installedMods: List<ZipInstalledMod> get() = entries.flatMap { it.install?.installed.orEmpty() }

    val freshCount: Int get() = installedMods.count { !it.replaced }
    val replacedCount: Int get() = installedMods.count { it.replaced }
    val failedCount: Int get() = entries.count { it.outcome == ZipOutcome.FAILED }
    val emptyCount: Int get() = entries.count { it.outcome == ZipOutcome.NOTHING_FOUND }
    val notInstalledByCancelCount: Int get() = entries.count { it.outcome == ZipOutcome.CANCELLED || it.outcome == ZipOutcome.NOT_STARTED }

    /** Mods that were unpacked but could not be put in place, over all the ZIPs. */
    val partialFailures: List<ZipModFailure> get() = entries.flatMap { it.install?.failed.orEmpty() }

    /** Whether everything that was asked for was done. */
    val allWell: Boolean
        get() = !cancelled && entries.all { it.outcome == ZipOutcome.INSTALLED && it.install?.failed.isNullOrEmpty() }

    /**
     * The totals as a few short sentences: "Mods installed: 5. ZIP files with a problem: 1." Parts that are zero are left
     * out. The text goes through [Msg] (the language of the app).
     */
    fun summary(): String {
        val parts = ArrayList<String>()
        if (freshCount > 0) parts.add(Msg.t("Mods installed: {0}.", freshCount))
        if (replacedCount > 0) parts.add(Msg.t("Mods replaced by a newer copy: {0}.", replacedCount))
        if (partialFailures.isNotEmpty()) parts.add(Msg.t("Mods that could not be put in place: {0}.", partialFailures.size))
        if (failedCount > 0) parts.add(Msg.t("ZIP files with a problem: {0}.", failedCount))
        if (emptyCount > 0) parts.add(Msg.t("ZIP files without a mod: {0}.", emptyCount))
        if (notInstalledByCancelCount > 0) parts.add(Msg.t("ZIP files not installed (cancelled): {0}.", notInstalledByCancelCount))
        val unsafe = entries.sumOf { it.install?.unsafeEntries ?: 0 }
        if (unsafe > 0) parts.add(Msg.t("Unsafe files skipped: {0}.", unsafe))
        return parts.joinToString(" ")
    }
}

/**
 * Installs several ZIP files into the Mods folder, one after the other, as ONE job (so one progress bar, one cancel and one
 * report). Each ZIP is installed on its own by [ZipInstaller], so everything that protects a single install protects
 * each of these: unsafe names are skipped, the size and the number of files are limited, a mod is unpacked next to its
 * place and moved in when it is complete. On top of that:
 *
 *  - a ZIP that cannot be installed does not stop the others, and does not take anything back that the others installed;
 *  - a mod with the package id of one that is installed, or of one an earlier ZIP of the batch just installed, replaces it,
 *    so two ZIPs with the same mod do not leave two copies of it (the later ZIP wins);
 *  - every ZIP is copied to a staging name of its own (so two files with the same name cannot meet) and the copy is
 *    deleted as soon as the ZIP is done, so the room it took is free for the next one;
 *  - a cancel stops after the ZIP that is in progress is cleaned up; what the ZIPs before it installed stays and is reported.
 *
 * Pure JVM.
 */
object ZipBatch {

    private const val BUFFER = 64 * 1024

    /** [sources] without the repeats (the same file picked twice), in the order they came. */
    fun distinct(sources: List<ZipSource>): List<ZipSource> = sources.distinctBy { it.key }

    /**
     * The staging name for the ZIP number [index] called [name]: the number makes it different from every other of the
     * batch, and the name is made safe for a file system.
     */
    fun stagingName(index: Int, name: String): String {
        val safe = FileUtil.safeFileName(name.ifBlank { "mods.zip" })
        return "$index-" + if (safe.lowercase().endsWith(".zip")) safe else "$safe.zip"
    }

    /**
     * Adds to [known] (package id -> folder) the mods that earlier jobs installed from ZIP files ([recent]) and that the
     * library may not know yet. A folder only counts when it still is a mod of that package id: it may have been deleted
     * or replaced by another mod since. What [known] has already is not overridden.
     */
    fun addRecent(known: MutableMap<String, File>, recent: Map<String, File>) {
        for ((id, dir) in recent) {
            if (id.isEmpty() || known.containsKey(id)) continue
            if (packageIdOf(dir) == id) known[id] = dir
        }
    }

    /** The lower-case package id in the About.xml of [dir], or null when it has no readable one. */
    fun packageIdOf(dir: File): String? {
        if (!dir.isDirectory) return null
        val about = FileUtil.childIgnoreCase(dir, "About") ?: return null
        val xml = FileUtil.childIgnoreCase(about, "About.xml") ?: return null
        if (!xml.isFile) return null
        return AboutParser.parseFile(xml, null, dir.name).packageId.trim().lowercase().ifEmpty { null }
    }

    /**
     * Installs [sources] (already without repeats, see [distinct]) into [modsDir]. [installedById] maps the package id of
     * every installed mod to its folder. Never throws for a problem of a ZIP: it is an entry of the result. A cancel does not
     * throw either: the result says [ZipBatchResult.cancelled] and lists what was done.
     */
    fun run(sources: List<ZipSource>, modsDir: File, installedById: Map<String, File>, control: JobControl): ZipBatchResult {
        val staging = File(modsDir, ZipInstaller.INCOMING_DIR)
        val known = LinkedHashMap(installedById)
        val entries = ArrayList<ZipBatchEntry>(sources.size)
        var stopped = false
        try {
            for ((i, source) in sources.withIndex()) {
                if (stopped || control.cancelled) {
                    stopped = true
                    entries.add(ZipBatchEntry(source.name, ZipOutcome.NOT_STARTED))
                    continue
                }
                control.report(i, sources.size, source.name)
                val stage = control.stage(i.toFloat() / sources.size, (i + 1f) / sources.size)
                try {
                    val entry = installOne(i, source, staging, modsDir, known, stage)
                    // what this ZIP put in place is known to the ZIPs after it
                    for (m in entry.install?.installed.orEmpty()) if (m.packageId.isNotEmpty()) known[m.packageId] = m.folder
                    entries.add(entry)
                } catch (e: JobCancelled) {
                    stopped = true
                    entries.add(ZipBatchEntry(source.name, ZipOutcome.CANCELLED))
                }
            }
            control.report(sources.size, sources.size)
        } finally {
            FileUtil.deleteRecursive(staging)
        }
        return ZipBatchResult(entries, stopped)
    }

    /** One ZIP. Throws [JobCancelled]; every other problem is the outcome of the entry. */
    private fun installOne(
        index: Int,
        source: ZipSource,
        staging: File,
        modsDir: File,
        known: Map<String, File>,
        control: JobControl,
    ): ZipBatchEntry {
        var copy: File? = null
        try {
            if (!staging.isDirectory && !staging.mkdirs() && !staging.isDirectory) {
                return failed(source, Msg.t("Could not create {0}", staging.path))
            }
            val file = File(staging, stagingName(index, source.name))
            copy = file
            val stream = try {
                source.open()
            } catch (e: JobCancelled) {
                throw e
            } catch (e: Exception) {
                return failed(source, Msg.t("That file could not be read."), e)
            }
            if (stream == null) return failed(source, Msg.t("That file could not be read."))
            try {
                stream.use { ins ->
                    file.outputStream().use { out ->
                        val buffer = ByteArray(BUFFER)
                        while (true) {
                            control.check()
                            val n = ins.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                        }
                    }
                }
            } catch (e: JobCancelled) {
                throw e
            } catch (e: IOException) {
                // no room is the usual reason a copy fails: say so in words, not as an errno
                return failed(source, DiskErrors.friendly(e, modsDir).message ?: e.javaClass.simpleName, e)
            } catch (e: Exception) {
                return failed(source, Msg.t("That file could not be read."), e)
            }
            return try {
                val r = ZipInstaller.install(file, modsDir, known, control)
                when {
                    r.installed.isEmpty() -> ZipBatchEntry(source.name, ZipOutcome.NOTHING_FOUND, install = r)
                    else -> ZipBatchEntry(source.name, ZipOutcome.INSTALLED, install = r)
                }
            } catch (e: JobCancelled) {
                throw e
            } catch (e: ZipException) {
                failed(source, Msg.t("That is not a valid ZIP file."), e)
            } catch (e: IOException) {
                failed(source, DiskErrors.friendly(e, modsDir).message ?: e.javaClass.simpleName, e)
            } catch (e: Exception) {
                // a surprise in one ZIP (a broken file that the reader chokes on) must not end the others
                failed(source, e.message ?: e.javaClass.simpleName, e)
            }
        } finally {
            copy?.delete()
        }
    }

    private fun failed(source: ZipSource, message: String, cause: Throwable? = null) =
        ZipBatchEntry(source.name, ZipOutcome.FAILED, error = message, cause = cause)
}
