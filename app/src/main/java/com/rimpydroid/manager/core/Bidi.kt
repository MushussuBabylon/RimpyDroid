package com.rimpydroid.manager.core

/**
 * Right-to-left languages (Arabic, Persian) mixed with left-to-right data (mod names, package ids, versions, sizes).
 *
 * The Unicode bidirectional algorithm lays out a line that mixes the two by the direction of the line, so a size such as
 * "7.5 MB" inside an Arabic sentence comes out as "MB 7.5" and a trailing "…" jumps to the other side. Three small
 * tools keep that from happening: [isolate] puts a value in an island that is laid out on its own, [anchorRtl] makes a
 * translation that starts with a Latin word still read from the right, and [firstStrong] tells which way a text starts.
 * Pure JVM, no Android.
 */
object Bidi {

    /** FIRST STRONG ISOLATE: starts an island whose direction is that of its first letter (digits alone read left to right). */
    const val FSI = '⁨'

    /** POP DIRECTIONAL ISOLATE: ends the island that [FSI] started. */
    const val PDI = '⁩'

    /** RIGHT-TO-LEFT MARK: an invisible letter that reads from the right. */
    const val RLM = '‏'

    enum class Direction { LTR, RTL }

    /** [text] as an island of its own: what is in it is laid out by itself, and what is around it cannot reorder it. */
    fun isolate(text: String): String = if (text.isEmpty()) text else "$FSI$text$PDI"

    /** The direction of the first strong letter of [text], not looking inside islands; null when there is no letter. */
    fun firstStrong(text: String): Direction? {
        var depth = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                0x2066, 0x2067, 0x2068 -> depth++ // LRI, RLI, FSI
                0x2069 -> if (depth > 0) depth-- // PDI
                else -> if (depth == 0) {
                    when (Character.getDirectionality(cp)) {
                        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return Direction.LTR
                        Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                        Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return Direction.RTL
                        else -> {}
                    }
                }
            }
        }
        return null
    }

    /** True when [text] has a letter that reads from the right. */
    fun hasRtl(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val d = Character.getDirectionality(cp)
            if (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true
        }
        return false
    }

    /**
     * True when a text of a right-to-left language is read from the right by its first letter: that letter reads from the
     * right and no value ({0}) comes before it (a value can be a Latin name, and a text is read by its first letter).
     */
    fun startsRtl(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            if (text[i] == '{' && i + 2 < text.length && text[i + 1].isDigit() && text[i + 2] == '}') return false
            val cp = text.codePointAt(i)
            when (Character.getDirectionality(cp)) {
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
                else -> {}
            }
            i += Character.charCount(cp)
        }
        return true // no letter at all: nothing to read wrongly
    }

    /**
     * A translation into a right-to-left language. A text is read by its first letter, so an Arabic sentence that starts
     * with a Latin word ("Core غير موجود…") or with a value ("{0} مودات", the value may be a Latin name) would be laid out
     * from the left. Such a text gets an invisible right-to-left mark in front; every other text is returned as it is.
     */
    fun anchorRtl(text: String): String = if (hasRtl(text) && !startsRtl(text)) RLM + text else text

    /** [text] without the invisible marks and isolates of this object (for comparing or searching). */
    fun strip(text: String): String = text.filter { it != RLM && it != FSI && it != PDI }
}
