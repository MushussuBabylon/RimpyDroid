package com.rimpydroid.manager.core

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** A mod that was put into the Mods folder from a ZIP. [replaced]: it was an update of a mod that was installed already. */
class ZipInstalledMod(val folder: File, val name: String, val packageId: String, val replaced: Boolean)

/** A mod of a ZIP that could not be put into place ([message] says why); the other mods of the ZIP are not affected. */
class ZipModFailure(val name: String, val message: String)

class ZipInstallResult(
    val installed: List<ZipInstalledMod>,
    /** Entries that were left out because their names were not safe (see [ZipInstaller.safeRelative]). */
    val unsafeEntries: Int,
    /** Mods of the ZIP that were unpacked but could not be moved into place. Empty in the usual case. */
    val failed: List<ZipModFailure> = emptyList(),
)

/**
 * The reverse of [ZipExport]: puts the mods of a ZIP file into the Mods folder. A ZIP of a friend, or one from GitHub,
 * is laid out in many ways, so a mod is found by its About/About.xml, wherever that is in the ZIP:
 *
 *   - the mod folders at the top of the ZIP (what [ZipExport] makes), one or many;
 *   - one folder that holds the mod ("Repo-main/About/About.xml");
 *   - the files of one mod at the top of the ZIP (the name of the ZIP gives the folder its name).
 *
 * Everything else in the ZIP is left out. A mod is unpacked next to the Mods folder under a temporary name and moved
 * into place when it is complete, so a stopped or failed install leaves no half mod. A mod with the package id of one
 * that is installed replaces that one (an update); any other mod whose folder name is taken gets a new name.
 *
 * Nothing in a ZIP is trusted: a name that points out of the folder ("../x", an absolute path, a drive letter) is
 * skipped, links are never made, and the number of files and the size are limited. Pure JVM.
 */
object ZipInstaller {

    const val MAX_ENTRIES = 200_000
    const val MAX_TOTAL_BYTES = 24L * 1024 * 1024 * 1024
    private const val MAX_ABOUT_BYTES = 1024 * 1024
    private const val BUFFER = 64 * 1024
    private const val ABOUT = "about/about.xml"

    /** Hidden folders in the Mods folder: a mod being unpacked, the old copy of a mod that is being replaced, a ZIP that was copied in. */
    const val UNZIP_PREFIX = ".rimpy-unzip-"
    const val OLD_PREFIX = ".rimpy-old-"
    const val INCOMING_DIR = ".rimpy-incoming"

    private val junkNames = setOf(".ds_store", "thumbs.db", "desktop.ini")

    private val stampCounter = AtomicLong()

    /**
     * A name part that is different for every install, even two in the same millisecond or two at once: the temporary
     * folders of two installs must never be the same folder. It has no "-" in it ([sweepLeftovers] splits names at "-").
     */
    internal fun uniqueStamp(): String = "${System.currentTimeMillis()}.${stampCounter.incrementAndGet()}"

    /**
     * [name] from a ZIP as a path with "/" and without a leading "/", or null when it is not safe: it has a ".."
     * part, a drive letter or other ":", or a control character. A trailing "/" (a folder) is kept; "." parts and
     * doubled slashes are dropped.
     */
    fun safeRelative(name: String): String? {
        val unified = name.replace('\\', '/')
        if (unified.any { it < ' ' || it == '\u007f' }) return null
        val parts = ArrayList<String>()
        for (p in unified.split('/')) {
            if (p.isEmpty() || p == ".") continue
            if (p == "..") return null
            if (p.contains(':')) return null
            parts.add(p)
        }
        if (parts.isEmpty()) return null
        val joined = parts.joinToString("/")
        return if (unified.endsWith("/")) "$joined/" else joined
    }

    /**
     * The roots of the mods in a ZIP whose safe entry names are [paths]: the part of the path before "About/About.xml",
     * "" for a mod at the top, otherwise ending with "/". A root inside another root is not a mod of its own.
     */
    fun findModRoots(paths: Collection<String>): List<String> {
        val roots = LinkedHashSet<String>()
        for (p in paths) {
            val lower = p.lowercase()
            if (!lower.endsWith(ABOUT)) continue
            val before = p.substring(0, p.length - ABOUT.length)
            if (before.isNotEmpty() && !before.endsWith("/")) continue
            if (lower.startsWith("__macosx/")) continue
            roots.add(before)
        }
        val sorted = roots.sortedBy { it.length }
        val out = ArrayList<String>()
        for (r in sorted) {
            if (out.none { o -> o.isEmpty() || r.startsWith(o) }) out.add(r)
        }
        return out
    }

    /** The name for the folder of the mod that lives at [root] of a ZIP called [zipName] (without ".zip"). */
    fun folderNameFor(root: String, zipName: String): String {
        val last = root.trimEnd('/').substringAfterLast('/').ifEmpty { zipName }
        val trimmed = last.replace(Regex("""(?i)[-_](main|master)$"""), "").ifBlank { last }
        return FileUtil.safeFileName(trimmed)
    }

    private fun open(zip: File): ZipFile =
        try {
            ZipFile(zip, Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            ZipFile(zip, Charsets.ISO_8859_1)
        } catch (e: ZipException) {
            if (e.message?.contains("MALFORMED", ignoreCase = true) == true) ZipFile(zip, Charsets.ISO_8859_1) else throw e
        }

    private class Item(val entry: ZipEntry, val path: String)

    /**
     * Installs the mods of [zip] into [modsDir]. [installedById] maps the package id of every mod that is installed in
     * [modsDir] to its folder: a mod of the ZIP with one of these ids replaces that folder. Throws [IOException] when
     * the ZIP cannot be read or is over a limit, or there is no room, and [JobCancelled] when [control] was cancelled;
     * what was begun is cleaned up in both cases. A ZIP without any mod gives a result with an empty list.
     */
    fun install(
        zip: File,
        modsDir: File,
        installedById: Map<String, File> = emptyMap(),
        control: JobControl = JobControl(),
        maxEntries: Int = MAX_ENTRIES,
        maxBytes: Long = MAX_TOTAL_BYTES,
    ): ZipInstallResult {
        if (!modsDir.isDirectory && !modsDir.mkdirs() && !modsDir.isDirectory) throw IOException(Msg.t("Could not create {0}", modsDir.path))
        val zipName = zip.name.removeSuffix(".zip").removeSuffix(".ZIP")
        val stamp = uniqueStamp()
        val temps = ArrayList<File>()
        try {
            open(zip).use { zf ->
                val items = ArrayList<Item>()
                var unsafe = 0
                var count = 0
                val all = zf.entries()
                while (all.hasMoreElements()) {
                    control.check()
                    val e = all.nextElement()
                    if (++count > maxEntries) throw IOException(Msg.t("This ZIP has too many files."))
                    val path = safeRelative(e.name)
                    if (path == null) {
                        unsafe++
                        continue
                    }
                    if (path.lowercase().startsWith("__macosx/")) continue
                    items.add(Item(e, path))
                }
                val roots = findModRoots(items.map { it.path })
                if (roots.isEmpty()) return ZipInstallResult(emptyList(), unsafe)

                // the room: what the mods take once unpacked, with some to spare
                var needed = 0L
                for (item in items) {
                    if (item.entry.isDirectory || item.path.endsWith("/")) continue
                    if (roots.none { r -> item.path.startsWith(r) }) continue
                    needed += item.entry.size.coerceAtLeast(0L)
                    if (needed > maxBytes) throw IOException(Msg.t("This ZIP is too big."))
                }
                val free = modsDir.usableSpace
                if (free > 0 && needed + needed / 10 + 32L * 1024 * 1024 > free) {
                    throw IOException(Msg.t("Not enough room on the phone: {0} needed, {1} free.", FileUtil.humanSize(needed), FileUtil.humanSize(free)))
                }

                // unpack every mod next to its place under a temporary name
                class Unpacked(val root: File, val tmp: File, val name: String, val meta: ModMeta)
                val unpacked = ArrayList<Unpacked>()
                var written = 0L
                for ((n, root) in roots.withIndex()) {
                    control.check()
                    val tmp = File(modsDir, "$UNZIP_PREFIX$stamp-$n")
                    FileUtil.deleteRecursive(tmp)
                    if (!tmp.mkdirs() && !tmp.isDirectory) throw IOException(Msg.t("Could not create {0}", tmp.path))
                    temps.add(tmp)
                    val tmpCanon = tmp.canonicalPath + File.separator
                    val buf = ByteArray(BUFFER)
                    for (item in items) {
                        if (!item.path.startsWith(root)) continue
                        val rel = item.path.substring(root.length)
                        if (rel.isEmpty()) continue
                        if (rel.substringAfterLast('/').lowercase() in junkNames) continue
                        val dest = File(tmp, rel)
                        // the check that matters: whatever the name looked like, the file must end up inside the folder
                        if (!dest.canonicalPath.startsWith(tmpCanon)) continue
                        if (item.entry.isDirectory || rel.endsWith("/")) {
                            dest.mkdirs()
                            continue
                        }
                        control.check()
                        val parent = dest.parentFile
                        if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                            throw IOException(Msg.t("Could not create {0}", parent.path))
                        }
                        zf.getInputStream(item.entry).use { ins ->
                            dest.outputStream().use { out ->
                                while (true) {
                                    val read = ins.read(buf)
                                    if (read < 0) break
                                    written += read
                                    if (written > maxBytes) throw IOException(Msg.t("This ZIP is too big."))
                                    out.write(buf, 0, read)
                                }
                            }
                        }
                    }
                    val aboutFile = FileUtil.childIgnoreCase(FileUtil.childIgnoreCase(tmp, "About"), "About.xml")
                    val aboutText = aboutFile?.let { f -> FileUtil.readTextOrNull(f, MAX_ABOUT_BYTES) }
                    val name = folderNameFor(root, zipName)
                    val meta = AboutParser.parseText(aboutText.orEmpty(), null, name)
                    unpacked.add(Unpacked(File(modsDir, name), tmp, name, meta))
                }

                // all of them are complete: now they move into place. A mod that cannot be moved is reported and the
                // others go on: a mod that is in place stays in place, and is listed in the result
                val modsCanon = modsDir.canonicalFile
                val installed = ArrayList<ZipInstalledMod>()
                val failed = ArrayList<ZipModFailure>()
                for ((n, u) in unpacked.withIndex()) {
                    val id = u.meta.packageId.trim().lowercase()
                    val existing = if (id.isNotEmpty()) installedById[id] else null
                    val replaceable = existing != null && existing.isDirectory && existing.canonicalFile.parentFile == modsCanon
                    try {
                        val target: File
                        if (replaceable && existing != null) {
                            target = existing
                            val old = File(modsDir, "$OLD_PREFIX$stamp-$n-${target.name}")
                            FileUtil.deleteRecursive(old)
                            if (!target.renameTo(old)) throw IOException(Msg.t("Could not replace {0}", target.name))
                            if (!u.tmp.renameTo(target)) {
                                old.renameTo(target)
                                throw IOException(Msg.t("Could not write {0}", target.path))
                            }
                            temps.remove(u.tmp)
                            FileUtil.deleteRecursive(old)
                        } else {
                            target = freeName(modsDir, u.name)
                            if (!u.tmp.renameTo(target)) throw IOException(Msg.t("Could not write {0}", target.path))
                            temps.remove(u.tmp)
                        }
                        installed.add(ZipInstalledMod(target, u.meta.name.ifBlank { u.name }, id, replaceable))
                    } catch (e: IOException) {
                        failed.add(ZipModFailure(u.meta.name.ifBlank { u.name }, e.message ?: e.javaClass.simpleName))
                    }
                }
                // nothing could be put in place at all: that is a failure of the ZIP, as it always was
                if (installed.isEmpty() && failed.isNotEmpty()) throw IOException(failed[0].message)
                return ZipInstallResult(installed, unsafe, failed)
            }
        } finally {
            for (t in temps) FileUtil.deleteRecursive(t)
        }
    }

    /**
     * Cleans up after an install that was cut short (the app was closed in the middle of it): half unpacked mods and
     * copied ZIP files go, and a mod that had been moved aside for a replacement comes back unless its place was taken.
     * Returns how many leftovers were dealt with.
     */
    fun sweepLeftovers(modsDir: File): Int {
        var n = 0
        for (f in modsDir.listFiles().orEmpty()) {
            val name = f.name
            if (name.startsWith(UNZIP_PREFIX) || name == INCOMING_DIR || name.startsWith(Trash.RESTORE_PREFIX)) {
                if (FileUtil.deleteRecursive(f)) n++
            } else if (name.startsWith(OLD_PREFIX) && f.isDirectory) {
                // ".rimpy-old-<stamp>-<n>-<folder name>"
                val rest = name.removePrefix(OLD_PREFIX)
                val parts = rest.split('-', limit = 3)
                val original = if (parts.size == 3) parts[2] else ""
                val place = if (original.isNotEmpty()) File(modsDir, original) else null
                if (place != null && !place.exists()) {
                    if (f.renameTo(place)) n++
                } else if (FileUtil.deleteRecursive(f)) {
                    n++
                }
            }
        }
        return n
    }

    /** [name] in [dir], or "name (2)", "name (3)", ... when that folder exists. */
    private fun freeName(dir: File, name: String): File {
        var f = File(dir, name)
        var n = 2
        while (f.exists()) {
            f = File(dir, "$name ($n)")
            n++
        }
        return f
    }
}
