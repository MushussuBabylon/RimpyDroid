package com.rimpydroid.manager.core

import java.io.File
import java.text.Normalizer

/**
 * What the folder of a NEW Workshop download is called. The person chooses in Settings ([FolderStyle]): the name of the mod
 * alone ("Better Vanilla", the default), the name and the Workshop id ("Better Vanilla_1234567890"), or the id alone
 * ("1234567890", the way Steam names it and the way earlier versions of this app did).
 *
 * The folder name is only a label. A mod is known as a Workshop mod by `About/PublishedFileId.txt` and by the record
 * RimpyDroid keeps in the folder (`.rimpydroid.json`, see [InstallInfo]), never by the name of its folder, so any name works
 * and a mod keeps its identity (updates, collections, duplicates) whichever style made the folder. Folders that are
 * already there are never renamed: an update or a repair goes into the folder the mod is in ([ModelOps.plan]). Pure JVM.
 */
object WorkshopFolders {

    /** How a new folder is named. */
    enum class FolderStyle {
        /** "Title". The default. The id is only added when another folder already has that name. */
        NAME_ONLY,

        /** "Title_1234567890". */
        NAME_AND_ID,

        /** "1234567890": the id alone, as Steam and earlier versions of this app name it. */
        ID_ONLY,
        ;

        companion object {
            /** What is used when nothing was chosen. */
            val DEFAULT: FolderStyle = NAME_ONLY

            /** The style saved as [name]; an unknown or missing value is the default. */
            fun parse(text: String?): FolderStyle = entries.firstOrNull { it.name == text } ?: DEFAULT
        }
    }

    /** The longest title that goes into a folder name, in characters, and in bytes of UTF-8 (a file name may have 255 in all). */
    const val MAX_TITLE_CHARS = 60
    const val MAX_TITLE_BYTES = 120
    private const val MAX_INPUT_CHARS = 512

    /** Names Windows keeps for devices; a folder called so cannot be handled there, so the id is added to it. */
    private val reserved = Regex("(?i)^(con|prn|aux|nul|com[0-9]|lpt[0-9])$")

    /** Characters that a file name must not have on Android, on FAT / exFAT storage or on Windows (a mod may be copied there). */
    private val forbidden = Regex("[\\\\/:*?\"<>|]")

    /**
     * [title] made fit for a folder name: no characters a file system refuses, no control or invisible characters (they can
     * hide or reorder the name), spaces collapsed, no dot at the start (a folder that starts with a dot is hidden and is skipped by
     * the scanner), no dot or space at the end, and not longer than [MAX_TITLE_CHARS] / [MAX_TITLE_BYTES]. Letters of every
     * language stay. May return "" (a title of only symbols, or none).
     */
    fun sanitizeTitle(title: String?): String {
        if (title.isNullOrBlank()) return ""
        val input = if (title.length > MAX_INPUT_CHARS) title.substring(0, MAX_INPUT_CHARS) else title // a hostile title is not worked through in full
        val sb = StringBuilder(input.length)
        var lastWasSpace = true // drops spaces at the start
        for (ch in Normalizer.normalize(input, Normalizer.Form.NFC)) {
            val type = Character.getType(ch)
            when {
                // the characters a file system refuses and every kind of space become one space
                forbidden.matches(ch.toString()) || type == Character.CONTROL.toInt() || ch.isWhitespace() ||
                    type == Character.SPACE_SEPARATOR.toInt() || type == Character.LINE_SEPARATOR.toInt() ||
                    type == Character.PARAGRAPH_SEPARATOR.toInt() -> {
                    if (!lastWasSpace) sb.append(' ')
                    lastWasSpace = true
                }
                // invisible characters that can hide or reorder a name (zero-width space, bidi marks and overrides, soft hyphen)
                // are left out; the joiners that Persian and emoji need stay
                type == Character.FORMAT.toInt() -> if (ch == '\u200C' || ch == '\u200D') {
                    sb.append(ch)
                    lastWasSpace = false
                }
                type == Character.PRIVATE_USE.toInt() || type == Character.UNASSIGNED.toInt() || ch == '\uFFFD' -> {}
                else -> {
                    sb.append(ch)
                    lastWasSpace = false
                }
            }
        }
        // lone surrogates (a broken string) are not valid in a file name
        val clean = removeLoneSurrogates(sb.toString())
        return trimEdges(cut(trimEdges(clean)))
    }

    private fun removeLoneSurrogates(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) {
                out.append(c).append(s[i + 1])
                i += 2
            } else {
                if (!Character.isSurrogate(c)) out.append(c)
                i++
            }
        }
        return out.toString()
    }

    /** Cuts at [MAX_TITLE_CHARS] characters and [MAX_TITLE_BYTES] bytes, never inside a character. */
    private fun cut(s: String): String {
        var chars = 0
        var bytes = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            val b = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (chars + 1 > MAX_TITLE_CHARS || bytes + b > MAX_TITLE_BYTES) break
            chars++
            bytes += b
            i += n
        }
        return s.substring(0, i)
    }

    /** Dots, spaces, hyphens and underscores at the ends of a title read as clutter, and a leading dot hides the folder. */
    private fun trimEdges(s: String): String = s.trim { it == ' ' || it == '.' || it == '-' || it == '_' || it == '\u200C' || it == '\u200D' }

    /**
     * The name for a new folder of the item [id] called [title]: "Title" ([FolderStyle.NAME_ONLY]), "Title_123"
     * ([FolderStyle.NAME_AND_ID]) or "123" ([FolderStyle.ID_ONLY]). A title that leaves nothing after [sanitizeTitle] gives
     * the id alone, whatever the style.
     */
    fun folderName(title: String?, id: Long, style: FolderStyle = FolderStyle.DEFAULT): String {
        if (style == FolderStyle.ID_ONLY) return id.toString()
        val t = sanitizeTitle(title)
        return when {
            t.isEmpty() -> id.toString()
            style == FolderStyle.NAME_ONLY && !reserved.matches(t) -> t
            else -> t + "_" + id
        }
    }

    /** The names of what is in [modsDir] (empty when it cannot be listed). */
    fun listNames(modsDir: File): List<String> = modsDir.list()?.toList() ?: emptyList()

    /**
     * Whether [dir] is the folder of the Workshop item [id]: it is named by the id alone, or its `PublishedFileId.txt` or
     * the record of RimpyDroid says so. A folder that merely has a name like it is not.
     */
    fun isFolderOf(dir: File, id: Long): Boolean {
        if (!dir.isDirectory) return false
        if (dir.name == id.toString()) return true
        if (InstallInfo.read(dir)?.workshopId == id) return true
        val about = FileUtil.childIgnoreCase(dir, "About") ?: return false
        val f = FileUtil.childIgnoreCase(about, "PublishedFileId.txt") ?: return false
        return FileUtil.readTextOrNull(f, 1024)?.trim()?.toLongOrNull() == id
    }

    /**
     * A folder in [modsDir] that already belongs to the item [id] but that no scanned mod accounts for: what an interrupted
     * first download left (it has no About.xml yet). A new download continues in it instead of starting a second folder,
     * whatever the title is now. Looks only at names that can be this item's: the id, "Title_id", "Title".
     */
    fun findExisting(modsDir: File, id: Long, title: String?, names: List<String>): File? {
        val t = sanitizeTitle(title)
        val idText = id.toString()
        val wanted = HashSet<String>()
        wanted.add(idText)
        if (t.isNotEmpty()) {
            wanted.add(t.lowercase())
            wanted.add((t + "_" + id).lowercase())
        }
        val candidates = names.filter { n ->
            val low = n.lowercase()
            !n.startsWith(".") && (low in wanted || low.endsWith("_$idText") || low.contains("_$idText-"))
        }.sorted()
        for (n in candidates) {
            val dir = File(modsDir, n)
            if (isFolderOf(dir, id)) return dir
        }
        return null
    }

    /**
     * The folder a new download of [id] goes into: the one that is already this item's ([findExisting]), otherwise a new name
     * made by [folderName]. A name that something else has (a folder of another mod, or of the same name on a file system
     * that ignores capitals) is not taken: with [FolderStyle.NAME_ONLY] the id is added; if even that is taken, "-2", "-3" ...
     * follow. [names] is the listing of [modsDir] ([listNames]); pass it when choosing for many items so it is read once.
     */
    fun choose(modsDir: File, title: String?, id: Long, style: FolderStyle, names: List<String>): File {
        findExisting(modsDir, id, title, names)?.let { return it }
        val taken = HashSet<String>(names.size * 2)
        for (n in names) taken.add(n.lowercase())
        val first = folderName(title, id, style)
        if (first.lowercase() !in taken) return File(modsDir, first)
        // the plain name is in use by something that is not this item's: add the id, then count
        val withId = if (first == id.toString() || first.endsWith("_$id")) first else first + "_" + id
        if (withId.lowercase() !in taken) return File(modsDir, withId)
        var n = 2
        while (n < 10_000) {
            val candidate = "$withId-$n"
            if (candidate.lowercase() !in taken) return File(modsDir, candidate)
            n++
        }
        return File(modsDir, withId + "-" + System.currentTimeMillis())
    }
}
