package com.rimpydroid.manager.core

/**
 * A look at a regular expression BEFORE it is run on the mods, for the shapes that make a backtracking engine take
 * forever. The engine of Android (ICU) has no time limit and cannot be interrupted, and the search runs while the screen is
 * drawn, so one such pattern typed into the search field would freeze the app. A pattern that is refused here costs the
 * person almost nothing: nobody searches a list of mod names with `(a+)+$`.
 *
 * A pattern is risky when
 *  - a group that is repeated more than once (`( )+`, `( )*`, `( ){2,}`) has a repeat of its own inside it (`(a+)+`,
 *    `(\w+\s?)*`, `(a?){40}`) or an alternation (`(a|aa)+`): the engine can split the same text in a number of ways that
 *    grows with every character; or
 *  - it has more than [MAX_REPEATS] repeats that can match a different number of characters (`*`, `+`, `?`, `{n,}`, `{n,m}`):
 *    they multiply each other when the text does not match.
 *
 * Everything else is let through: `^better`, `fishing$`, `rocket|expanded`, `colou?r`, `(?:foo|bar)`, `[a-z]+\.[a-z]+`, `\d{10}`.
 * The pattern must already be a valid one (it was compiled); the scan is not a parser and trusts that. Pure JVM.
 */
object RegexGuard {

    /** The most repeats that can match a varying number of characters that one pattern may have. */
    const val MAX_REPEATS = 5

    private class Frame {
        /** A repeat that matches a varying number of characters is somewhere inside (also inside a group inside). */
        var variable = false

        /** An `|` is somewhere inside. */
        var alternation = false
    }

    /** What one quantifier says: whether it can match a varying length, and whether it can repeat more than once. */
    private class Quantifier(val length: Int, val variable: Boolean, val repeats: Boolean)

    /** Whether [pattern] has one of the shapes described above. */
    fun isRisky(pattern: String): Boolean {
        val stack = ArrayList<Frame>()
        stack.add(Frame()) // the pattern itself
        var closed: Frame? = null // the group that was just closed, until the next character says whether it is repeated
        var variables = 0
        var i = 0
        val n = pattern.length
        while (i < n) {
            val c = pattern[i]
            when {
                c == '\\' -> {
                    closed = null
                    i = skipEscape(pattern, i)
                    continue
                }
                c == '[' -> {
                    closed = null
                    i = skipClass(pattern, i)
                    continue
                }
                c == '(' -> {
                    closed = null
                    stack.add(Frame())
                    i = skipGroupPrefix(pattern, i + 1)
                    continue
                }
                c == ')' -> {
                    if (stack.size > 1) {
                        val done = stack.removeAt(stack.size - 1)
                        val parent = stack[stack.size - 1]
                        parent.variable = parent.variable || done.variable
                        parent.alternation = parent.alternation || done.alternation
                        closed = done
                    }
                    i++
                    continue
                }
                c == '|' -> {
                    closed = null
                    stack[stack.size - 1].alternation = true
                    i++
                    continue
                }
                c == '*' || c == '+' || c == '?' || c == '{' -> {
                    val q = quantifierAt(pattern, i)
                    val group = closed
                    closed = null
                    if (group != null && q.repeats && (group.variable || group.alternation)) return true
                    if (q.variable) {
                        variables++
                        if (variables > MAX_REPEATS) return true
                        stack[stack.size - 1].variable = true
                    }
                    i += q.length
                    // a lazy ("?") or possessive ("+") mark after the quantifier belongs to it
                    if (i < n && (pattern[i] == '?' || pattern[i] == '+')) i++
                    continue
                }
                else -> {
                    closed = null
                    i++
                }
            }
        }
        return false
    }

    /** The index after the escape that starts at [start] (a backslash). `\Q...\E` is skipped whole, `\p{..}` with its braces. */
    private fun skipEscape(p: String, start: Int): Int {
        var i = start + 1
        if (i >= p.length) return p.length
        val c = p[i]
        if (c == 'Q') {
            val end = p.indexOf("\\E", i + 1)
            return if (end < 0) p.length else end + 2
        }
        i++
        // \p{L}  \P{L}  \x{1F600}  \N{name}: the braces are not a repeat
        if ((c == 'p' || c == 'P' || c == 'x' || c == 'N') && i < p.length && p[i] == '{') {
            val close = p.indexOf('}', i + 1)
            return if (close < 0) p.length else close + 1
        }
        return i
    }

    /** The index after the character class that starts at [start] (a `[`), nested classes included. */
    private fun skipClass(p: String, start: Int): Int {
        var depth = 0
        var i = start
        while (i < p.length) {
            when (p[i]) {
                '\\' -> i++ // the next character is not special, whatever it is
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
            i++
        }
        return p.length
    }

    /** The index after what opens a group: `(`, `(?:`, `(?=`, `(?<name>`, `(?i)` ... The `?` there is not a repeat. */
    private fun skipGroupPrefix(p: String, afterParen: Int): Int {
        var i = afterParen
        if (i >= p.length || p[i] != '?') return i
        i++ // the "?"
        if (i >= p.length) return i
        when (p[i]) {
            ':', '=', '!', '>' -> return i + 1
            '<' -> {
                // look-behind "(?<=" and "(?<!", or a name "(?<name>"
                if (i + 1 < p.length && (p[i + 1] == '=' || p[i + 1] == '!')) return i + 2
                val close = p.indexOf('>', i + 1)
                return if (close < 0) p.length else close + 1
            }
        }
        return i // flags such as "(?i)" or "(?i:": letters that mean nothing here
    }

    /** The quantifier that starts at [at] (one of `* + ? {`). */
    private fun quantifierAt(p: String, at: Int): Quantifier {
        when (p[at]) {
            '*' -> return Quantifier(1, variable = true, repeats = true)
            '+' -> return Quantifier(1, variable = true, repeats = true)
            '?' -> return Quantifier(1, variable = true, repeats = false)
        }
        // {n}  {n,}  {n,m}; the pattern is valid, so a "{" here is one of these
        val close = p.indexOf('}', at + 1)
        if (close < 0) return Quantifier(1, variable = false, repeats = false)
        val body = p.substring(at + 1, close)
        val comma = body.indexOf(',')
        val min = (if (comma < 0) body else body.substring(0, comma)).trim().toIntOrNull()
        val length = close - at + 1
        if (min == null) return Quantifier(length, variable = false, repeats = false)
        if (comma < 0) return Quantifier(length, variable = false, repeats = min > 1)
        val maxText = body.substring(comma + 1).trim()
        if (maxText.isEmpty()) return Quantifier(length, variable = true, repeats = true) // {n,}
        val max = maxText.toIntOrNull() ?: return Quantifier(length, variable = true, repeats = true)
        return Quantifier(length, variable = max > min, repeats = max > 1)
    }
}
