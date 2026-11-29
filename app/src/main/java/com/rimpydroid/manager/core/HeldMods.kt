package com.rimpydroid.manager.core

import java.io.File

/** A mod whose updates are held back: it stays at the version it has now. */
data class HeldMod(val workshopId: Long, val name: String, val since: Long)

/** The mods with held-back updates, kept in a small JSON file. */
class HeldStore(private val file: File) {

    fun load(): Map<Long, HeldMod> {
        val text = FileUtil.readTextOrNull(file, 2 * 1024 * 1024) ?: return emptyMap()
        val root = Json.parseOrNull(text).asObj() ?: return emptyMap()
        val out = LinkedHashMap<Long, HeldMod>()
        for (o in root["held"].asArr().orEmpty()) {
            val m = o.asObj() ?: continue
            val id = m["id"].asLong()?.takeIf { it > 0 } ?: continue
            out[id] = HeldMod(id, m["name"].asStr().orEmpty(), m["since"].asLong() ?: 0L)
        }
        return out
    }

    fun save(held: Map<Long, HeldMod>) {
        val root = LinkedHashMap<String, Any?>()
        root["version"] = 1
        val list = ArrayList<Any?>()
        for (h in held.values) {
            val m = LinkedHashMap<String, Any?>()
            m["id"] = h.workshopId.toString()
            if (h.name.isNotBlank()) m["name"] = h.name
            m["since"] = h.since
            list.add(m)
        }
        root["held"] = list
        FileUtil.writeTextAtomic(file, Json.stringify(root, pretty = true))
    }
}

/** One entry of the change notes of a Workshop item, newest first. */
data class ChangeNote(val title: String, val text: String)

/**
 * Steam's change notes of a Workshop item (the page ".../changelog/<id>"), read from its HTML. The page has no
 * official interface, so this reads what it can and the screen offers to open the page when nothing was found.
 */
object ChangeNotes {

    fun url(id: Long): String = "https://steamcommunity.com/sharedfiles/filedetails/changelog/$id"

    private const val HEADLINE = "class=\"changelog headline\""
    private val tagRegex = Regex("""<[^>]{0,400}>""")
    private val breaks = Regex("""<\s*br\s*/?\s*>""", RegexOption.IGNORE_CASE)
    private val blockEnds = Regex("""</\s*(?:p|div|li|ul|ol|h[1-6])\s*>""", RegexOption.IGNORE_CASE)
    private val manyBlank = Regex("""\n{3,}""")
    private val spaces = Regex("""[ \t ]+""")

    /** The notes found in [html], newest first, at most [max]; empty when the page holds none. */
    fun parse(html: String?, max: Int = 5): List<ChangeNote> {
        if (html.isNullOrBlank()) return emptyList()
        // every headline starts a note; what follows it up to the next headline is the text of that note
        val starts = ArrayList<Int>()
        var from = 0
        while (true) {
            val at = html.indexOf(HEADLINE, from)
            if (at < 0) break
            starts.add(at)
            from = at + HEADLINE.length
        }
        if (starts.isEmpty()) return emptyList()
        val out = ArrayList<ChangeNote>()
        for ((n, start) in starts.withIndex()) {
            val end = if (n + 1 < starts.size) starts[n + 1] else minOf(html.length, start + 60_000)
            val block = html.substring(start, end)
            // the headline element ends at the first closing div after its opening tag
            val open = block.indexOf('>')
            if (open < 0) continue
            val close = block.indexOf("</div>", open)
            if (close < 0) continue
            val title = plain(block.substring(open + 1, close)).replace('\n', ' ').trim()
            val body = plain(block.substring(close + "</div>".length))
            if (title.isEmpty() && body.isEmpty()) continue
            out.add(ChangeNote(title, body.take(MAX_TEXT)))
            if (out.size >= max) break
        }
        return out
    }

    private const val MAX_TEXT = 2000

    private fun plain(fragment: String): String {
        var t = breaks.replace(fragment, "\n")
        t = blockEnds.replace(t, "\n")
        t = tagRegex.replace(t, "")
        t = XmlUtil.unescape(t)
        t = t.lines().joinToString("\n") { spaces.replace(it, " ").trim() }
        t = manyBlank.replace(t, "\n\n")
        return t.trim()
    }
}
