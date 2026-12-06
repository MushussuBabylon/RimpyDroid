package com.rimpydroid.manager.core

import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Why a search cannot narrow the list. The words are made when they are read ([text]), in the language of that moment: a
 * compiled search is kept for a while, and the language of the app may change meanwhile.
 */
enum class SearchProblem {
    /** The regular expression is not valid. */
    INVALID,

    /** The pattern is longer than [ModSearch.MAX_PATTERN_LENGTH]. */
    TOO_LONG,

    /** The pattern is nested so deeply that it cannot be compiled, or the engine gave up on it. */
    TOO_COMPLICATED,

    /** The pattern has a shape that can take forever (see [RegexGuard]); it is not run. */
    RISKY,

    /** The pass over the list did not finish within [ModSearch.BUDGET_MS] and was stopped. */
    TOO_SLOW,
    ;

    /** The sentence for the person, in the language of the app at this moment. */
    fun text(): String = when (this) {
        INVALID -> Msg.t("Not a valid regular expression. Check that every ( and [ is closed.")
        TOO_LONG -> Msg.t("The pattern is too long.")
        TOO_COMPLICATED -> Msg.t("The pattern is too complicated.")
        RISKY -> Msg.t("This pattern could take too long to run. Do not repeat a group that has an OR (|) or another repeat inside it.")
        TOO_SLOW -> Msg.t("This pattern takes too long to run. Try a simpler one.")
    }
}

/**
 * The ready patterns of the "Regex" button of the search bar. A preset turns what is typed into a pattern by itself, so that
 * nobody has to write one: the text is searched as plain text (every special character of it is escaped) and the preset adds
 * what makes it "starts with", "ends with", "exactly" or "any of the words". [CUSTOM] is the only one that takes the text as a
 * regular expression as it is. [symbol] is the short sign shown on the chip, [label] and [hint] are English texts that the
 * screen translates.
 */
enum class RegexPreset(val symbol: String, val label: String, val hint: String, val placeholder: String) {
    STARTS_WITH("^", "Starts with", "Finds mods whose name, authors, id or folder starts with your text.", "Starts with..."),
    ENDS_WITH("\$", "Ends with", "Finds mods whose name, authors, id or folder ends with your text.", "Ends with..."),
    EXACT("^\$", "Exact match", "Finds mods whose name, authors, id or folder is exactly your text.", "Exactly this text..."),
    ANY_WORD("|", "Any word", "Finds mods whose name, authors, id or folder has any of your words. Separate the words with spaces.", "Any of these words..."),
    CUSTOM(".*", "Custom", "Type a regular expression, for example ^better or fishing\$.", "Regular expression, e.g. ^better"),
    ;

    /**
     * The pattern for the text [text] that was typed, or null when there is nothing to search for. Leading and trailing
     * blanks of the text are not part of what is searched for (except in [CUSTOM], which takes the text as it is).
     */
    fun pattern(text: String): String? {
        if (text.isBlank()) return null
        return when (this) {
            STARTS_WITH -> "^" + escape(text.trim())
            ENDS_WITH -> escape(text.trim()) + "$"
            EXACT -> "^" + escape(text.trim()) + "$"
            ANY_WORD -> text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString("|") { escape(it) }
            CUSTOM -> text
        }
    }

    companion object {
        /** The one that is chosen until the person chooses another. */
        val DEFAULT = STARTS_WITH

        /** The preset called [name] (as saved), or [DEFAULT] when there is none of that name. */
        fun parse(name: String?): RegexPreset = values().firstOrNull { it.name == name } ?: DEFAULT

        private const val SPECIAL = "\\.[]{}()*+?^$|"

        /** [text] with every character that a pattern reads as more than itself put behind a backslash, so that it is found as typed. */
        fun escape(text: String): String {
            val out = StringBuilder(text.length + 8)
            for (c in text) {
                if (SPECIAL.indexOf(c) >= 0) out.append('\\')
                out.append(c)
            }
            return out.toString()
        }
    }
}

/**
 * The search of the Mods tab, ready to be used: made once from the text and the mode by [ModSearch.compile] and then used
 * for every row. In normal mode the words of the text must all be found in the name, authors, package id and folder name
 * of a mod. In regular expression mode the pattern must match one of those four, on its own (so `^better` is "starts with"
 * and `fishing$` is "ends with"). Capitals never matter.
 *
 * A pattern that cannot be used (it is not valid, it is too long, it could run forever) is not an exception: [problem] says
 * so, [error] has the words, and the list is not narrowed while it is like that.
 */
class CompiledSearch internal constructor(
    val query: String,
    val regex: Boolean,
    internal val words: List<String>,
    internal val pattern: Pattern?,
    val problem: SearchProblem? = null,
) {
    /** Why the regular expression cannot be used (in the language of the app now), or null. */
    val error: String? get() = problem?.text()

    /** Whether this search narrows the list at all (an empty text, or a pattern that cannot be used, does not). */
    val narrows: Boolean get() = problem == null && (pattern != null || words.isNotEmpty())
}

/** The rows that match. When the search could not be done, [rows] are all the rows that were given and [problem] says why. */
class SearchResult(val rows: List<ModRow>, val problem: SearchProblem? = null) {
    /** The sentence for [problem] in the language of the app now, or null. */
    val error: String? get() = problem?.text()
}

object ModSearch {

    /** A pattern longer than this is refused: nobody types one by hand, and a huge one is slow to compile. */
    const val MAX_PATTERN_LENGTH = 200

    /**
     * The time that one pass over the list may take. It is checked between two rows (a row is never cut in the middle: the
     * engine of Android cannot be interrupted, which is why [RegexGuard] keeps the patterns that could take forever away).
     */
    const val BUDGET_MS = 400L

    private const val CACHE_SIZE = 16

    private val cache = object : LinkedHashMap<String, CompiledSearch>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CompiledSearch>?) = size > CACHE_SIZE
    }

    /**
     * The search for [query] in the given mode ([preset] says how the text of the regular expression mode is turned into a
     * pattern; it is not looked at in the normal mode). The last few are kept, so asking again for the same text (every redraw of
     * the screen does) does not compile the pattern again. Never throws.
     */
    fun compile(query: String, regex: Boolean, preset: RegexPreset = RegexPreset.CUSTOM): CompiledSearch {
        val key = (if (regex) "r${preset.ordinal}:" else "n:") + query
        synchronized(cache) { cache[key]?.let { return it } }
        val made = make(query, regex, preset)
        synchronized(cache) { cache[key] = made }
        return made
    }

    private fun make(query: String, regex: Boolean, preset: RegexPreset): CompiledSearch {
        if (!regex) {
            val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return CompiledSearch(query, false, words, null)
        }
        if (query.isBlank()) return CompiledSearch(query, true, emptyList(), null)
        if (query.length > MAX_PATTERN_LENGTH) return CompiledSearch(query, true, emptyList(), null, SearchProblem.TOO_LONG)
        // a preset makes the pattern from the text; "Custom" takes the text as the pattern
        val source = preset.pattern(query) ?: return CompiledSearch(query, true, emptyList(), null)
        val compiled = try {
            Pattern.compile(source, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
        } catch (e: PatternSyntaxException) {
            return CompiledSearch(query, true, emptyList(), null, SearchProblem.INVALID)
        } catch (e: StackOverflowError) {
            // a pattern nested so deeply that the compiler runs out of room
            return CompiledSearch(query, true, emptyList(), null, SearchProblem.TOO_COMPLICATED)
        } catch (e: RuntimeException) {
            // an engine that fails in another way than it says it will: the pattern is not usable all the same
            return CompiledSearch(query, true, emptyList(), null, SearchProblem.INVALID)
        }
        if (RegexGuard.isRisky(source)) return CompiledSearch(query, true, emptyList(), null, SearchProblem.RISKY)
        return CompiledSearch(query, true, emptyList(), compiled)
    }

    /**
     * The rows of [rows] that [search] matches, in their order. A search that cannot be used gives all the rows and its
     * [SearchResult.problem]; a pass that does not finish within [budgetMs] is stopped and gives the same.
     */
    fun filter(rows: List<ModRow>, search: CompiledSearch, budgetMs: Long = BUDGET_MS): SearchResult {
        if (search.problem != null) return SearchResult(rows, search.problem)
        if (!search.narrows) return SearchResult(rows)
        val pattern = search.pattern
        if (pattern == null) {
            val words = search.words
            return SearchResult(rows.filter { r -> words.all { r.searchText.contains(it) } })
        }
        val deadline = System.nanoTime() + budgetMs * 1_000_000L
        // one matcher for the whole pass: a new text is put into it for every field, nothing is made per row
        val matcher = pattern.matcher("")
        return try {
            val found = ArrayList<ModRow>()
            for ((i, r) in rows.withIndex()) {
                // the clock is read before every row but the first, so that a pass always does some work
                if (i > 0 && System.nanoTime() > deadline) return SearchResult(rows, SearchProblem.TOO_SLOW)
                if (matches(matcher, r)) found.add(r)
            }
            SearchResult(found)
        } catch (e: StackOverflowError) {
            // a pattern like (a|b)* on a very long text can run a matcher out of stack
            SearchResult(rows, SearchProblem.TOO_COMPLICATED)
        } catch (e: RuntimeException) {
            // ICU reports its own limits (a stack that is full, a pattern that is too heavy) as exceptions
            SearchResult(rows, SearchProblem.TOO_COMPLICATED)
        }
    }

    /**
     * Whether the pattern is found in the name, the authors, the package id or the name of the folder of the row, each tried on
     * its own and as it is written (the pattern ignores capitals by itself, so classes like `[A-Z]` keep their meaning). The
     * same four texts that a normal search looks in. A mod that is not installed has its package id and, for the game, its name.
     */
    private fun matches(m: Matcher, row: ModRow): Boolean {
        val mod = row.mod
        if (mod == null) {
            if (m.reset(row.id).find()) return true
            val official = ModelOps.officialName(row.id) ?: return false
            return m.reset(official).find()
        }
        return m.reset(mod.name).find() || m.reset(mod.meta.authors).find() || m.reset(mod.id).find() || m.reset(mod.dir.name).find()
    }
}
