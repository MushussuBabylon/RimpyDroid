package com.rimpydroid.manager.core

import java.io.File

/**
 * One problem the person chose to hide: the kind of problem, the mod it is about, and, for a problem that names
 * another mod (a missing or disabled dependency, an incompatible mod), which one. The same kind of problem about the
 * same mod comes back under the same key whenever the checker finds it again, so a hidden problem stays hidden.
 */
data class IgnoreKey(val type: IssueType, val modId: String, val detail: String)

object IgnoredProblems {

    /** The kinds of problem whose message names other mods, so that "ignore" is for that mod only. */
    private val namesOthers = setOf(IssueType.MISSING_DEPENDENCY, IssueType.DEPENDENCY_INACTIVE, IssueType.INCOMPATIBLE)

    fun keyOf(issue: Issue): IgnoreKey {
        val detail = when {
            issue.type in namesOthers -> issue.relatedIds.map { it.trim().lowercase() }.sorted().joinToString(",")
            // a mod without a package id is told apart by its name
            issue.modId.isEmpty() -> issue.modName
            else -> ""
        }
        return IgnoreKey(issue.type, issue.modId, detail)
    }

    class Split(val shown: List<Issue>, val ignored: List<Issue>)

    /** [issues] divided into the ones that are shown and the ones that were hidden. */
    fun split(issues: List<Issue>, hidden: Set<IgnoreKey>): Split {
        if (hidden.isEmpty()) return Split(issues, emptyList())
        val shown = ArrayList<Issue>()
        val ignored = ArrayList<Issue>()
        for (i in issues) if (keyOf(i) in hidden) ignored.add(i) else shown.add(i)
        return Split(shown, ignored)
    }
}

/** The hidden problems, kept in a small JSON file so that they are still hidden after the app was closed. */
class IgnoreStore(private val file: File) {

    fun load(): Set<IgnoreKey> {
        val text = FileUtil.readTextOrNull(file, 2 * 1024 * 1024) ?: return emptySet()
        val root = Json.parseOrNull(text).asObj() ?: return emptySet()
        val out = LinkedHashSet<IgnoreKey>()
        for (o in root["ignored"].asArr().orEmpty()) {
            val m = o.asObj() ?: continue
            val type = m["type"].asStr()?.let { name -> IssueType.values().firstOrNull { it.name == name } } ?: continue
            out.add(IgnoreKey(type, m["mod"].asStr().orEmpty(), m["detail"].asStr().orEmpty()))
        }
        return out
    }

    fun save(keys: Set<IgnoreKey>) {
        val root = LinkedHashMap<String, Any?>()
        root["version"] = 1
        val list = ArrayList<Any?>()
        for (k in keys) {
            val m = LinkedHashMap<String, Any?>()
            m["type"] = k.type.name
            m["mod"] = k.modId
            if (k.detail.isNotEmpty()) m["detail"] = k.detail
            list.add(m)
        }
        root["ignored"] = list
        FileUtil.writeTextAtomic(file, Json.stringify(root, pretty = true))
    }
}
