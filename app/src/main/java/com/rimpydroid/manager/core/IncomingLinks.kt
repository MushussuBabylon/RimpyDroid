package com.rimpydroid.manager.core

import java.net.URLDecoder

/**
 * Finds Steam Workshop links in text that came from outside the app: what another app shares into RimpyDroid, a link
 * that was opened with it, or what is on the clipboard. Unlike [WorkshopUtil.extractIds] this accepts only real
 * Workshop links, not bare numbers: a number on the clipboard is most likely something else. Pure JVM.
 */
object IncomingLinks {

    /** At most this many ids come out of one text. */
    const val MAX_IDS = 200

    /** Text longer than this is not a link that somebody shared or copied (and is not read any further). */
    private const val MAX_TEXT = 20_000

    // https://steamcommunity.com/sharedfiles/filedetails/?id=123 and the older .../workshop/filedetails/?id=123,
    // with other parameters before the id (?l=english&id=123)
    private val web = Regex(
        """https?://(?:[a-z0-9-]+\.)?steamcommunity\.com/(?:sharedfiles|workshop)/filedetails/?\?(?:[^\s#"'<>]*?&)?id=(\d{6,12})""",
        RegexOption.IGNORE_CASE,
    )

    // steam://url/CommunityFilePage/123
    private val steamUrl = Regex("""steam://url/CommunityFilePage/(\d{6,12})""", RegexOption.IGNORE_CASE)

    // steam://openurl/https%3A%2F%2Fsteamcommunity.com%2Fsharedfiles%2Ffiledetails%2F%3Fid%3D123 (or the plain form)
    private val steamOpenUrl = Regex("""steam://openurl/([^\s"'<>]+)""", RegexOption.IGNORE_CASE)

    /** The Workshop ids of the links in [text], in order, without duplicates; empty when there is no Workshop link. */
    fun workshopIds(text: String?): List<Long> {
        if (text.isNullOrBlank() || text.length > MAX_TEXT) return emptyList()
        val found = ArrayList<Pair<Int, Long>>()
        fun add(pos: Int, digits: String) {
            val id = digits.toLongOrNull() ?: return
            if (id > 0) found.add(pos to id)
        }
        for (m in web.findAll(text)) add(m.range.first, m.groupValues[1])
        for (m in steamUrl.findAll(text)) add(m.range.first, m.groupValues[1])
        for (m in steamOpenUrl.findAll(text)) {
            val inner = try {
                URLDecoder.decode(m.groupValues[1], "UTF-8")
            } catch (e: IllegalArgumentException) {
                continue
            }
            for (n in web.findAll(inner)) add(m.range.first, n.groupValues[1])
        }
        val out = LinkedHashSet<Long>()
        for ((_, id) in found.sortedBy { it.first }) {
            out.add(id)
            if (out.size >= MAX_IDS) break
        }
        return out.toList()
    }

    /** True when [text] holds at least one Workshop link. */
    fun hasWorkshopLink(text: String?): Boolean = workshopIds(text).isNotEmpty()

    /**
     * The text to put in the Workshop search box for [text]: one clean link for every Workshop item in it, with a
     * space between, so the search reads them as links (a collection link is unfolded by the search). Null when there is none.
     */
    fun searchText(text: String?): String? {
        val ids = workshopIds(text)
        if (ids.isEmpty()) return null
        return ids.joinToString(" ") { WorkshopUtil.itemUrl(it) }
    }
}
