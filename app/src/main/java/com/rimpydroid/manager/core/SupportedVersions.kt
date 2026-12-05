package com.rimpydroid.manager.core

/**
 * The RimWorld versions a mod says it supports (`supportedVersions` of its About.xml, [ModMeta.supportedVersions]), worded
 * for the Mods list and the details. These are versions of the GAME, not the version of the mod itself ([ModMeta.modVersion]):
 * the list says so ("For RimWorld 1.4, 1.5, 1.6") so that the two are never mixed up. Pure.
 */
object SupportedVersions {

    /** The longest list that is written out; a mod does not have more than a handful, this only guards against a hostile About.xml. */
    const val DEFAULT_LIMIT = 30

    /** A version that is not like "1.6" (this app never makes one) is shortened to this many characters. */
    private const val MAX_ODD_LENGTH = 24

    /**
     * The versions of [raw], tidied: blanks and repeats dropped (so "1.6" and "v1.6.4630" are one), the oldest first and
     * by number (1.9 before 1.10, which text order gets wrong). A text that is not a version at all is not thrown away:
     * it stays, shortened if it is very long, after the versions. [raw] is not changed.
     */
    fun clean(raw: List<String>): List<String> {
        val versions = HashMap<String, GameVersion>() // short form -> version, to drop repeats
        val odd = LinkedHashSet<String>()
        for (r in raw) {
            val t = r.trim()
            if (t.isEmpty()) continue
            val v = GameVersion.parse(t)
            if (v != null) {
                versions.putIfAbsent(v.short, v)
            } else {
                odd.add(if (t.length > MAX_ODD_LENGTH) t.take(MAX_ODD_LENGTH - 1) + "…" else t)
            }
        }
        val sorted = versions.values.sortedWith(compareBy<GameVersion>({ it.major }, { it.minor })).map { it.short }
        return sorted + odd
    }

    /**
     * "1.4, 1.5, 1.6" for the versions of [raw], or "" when there are none (the line is then left out altogether). More
     * than [limit] versions end in "+N" with the number that are not written out.
     */
    fun text(raw: List<String>, limit: Int = DEFAULT_LIMIT): String {
        val v = clean(raw)
        if (v.isEmpty()) return ""
        if (limit <= 0 || v.size <= limit) return v.joinToString(", ")
        return v.take(limit).joinToString(", ") + " +" + (v.size - limit)
    }

    /** One version of a [VersionList]. [isGame] is true for the version of the game that is installed (it is shown in a colour of its own). */
    class VersionPart(val text: String, val isGame: Boolean)

    /** The versions of a mod ready to be coloured: the ones that are written out, and how many more there are ([hidden]). */
    class VersionList(val parts: List<VersionPart>, val hidden: Int) {
        val isEmpty: Boolean get() = parts.isEmpty()

        /** The same words as [text], in one piece. */
        fun plain(): String {
            if (parts.isEmpty()) return ""
            val list = parts.joinToString(", ") { it.text }
            return if (hidden > 0) "$list +$hidden" else list
        }
    }

    /**
     * The versions of [raw] as [text] writes them, one by one, so that each can have its colour: the version of the installed
     * [game] is marked (a mod that names it is made for the game that is running). A text that is not a version never
     * matches. Whatever [game] is, the words and their order are those of [text].
     */
    fun list(raw: List<String>, game: GameVersion? = null, limit: Int = DEFAULT_LIMIT): VersionList {
        val v = clean(raw)
        val shown = if (limit <= 0 || v.size <= limit) v else v.take(limit)
        val parts = shown.map { VersionPart(it, game != null && it == game.short) }
        return VersionList(parts, v.size - shown.size)
    }
}
