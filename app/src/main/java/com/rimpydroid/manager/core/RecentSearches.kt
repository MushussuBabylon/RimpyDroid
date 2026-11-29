package com.rimpydroid.manager.core

/** The last searches of the Workshop tab: newest first, no duplicates, a limited number. Pure JVM. */
object RecentSearches {

    const val MAX = 12

    /** Searches longer than this are not remembered (a pasted list of links, not something to type again). */
    private const val MAX_LENGTH = 80

    /** [list] with [query] at the front; a query that is blank, too long or a link is not added. */
    fun add(list: List<String>, query: String, max: Int = MAX): List<String> {
        val q = query.trim().replace(Regex("\\s+"), " ")
        if (q.isEmpty() || q.length > MAX_LENGTH) return list
        if (WorkshopUtil.extractIds(q).isNotEmpty() && q.contains("steamcommunity", ignoreCase = true)) return list
        if (q.all { it.isDigit() }) return list
        val out = ArrayList<String>()
        out.add(q)
        for (s in list) if (!s.equals(q, ignoreCase = true)) out.add(s)
        return out.take(max)
    }

    fun remove(list: List<String>, query: String): List<String> = list.filter { it != query }

    /** One search per line, for the settings file. */
    fun encode(list: List<String>): String = list.joinToString("\n")

    fun decode(text: String?): List<String> =
        text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX)
}
