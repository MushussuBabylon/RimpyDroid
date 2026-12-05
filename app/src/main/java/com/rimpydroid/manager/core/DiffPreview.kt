package com.rimpydroid.manager.core

/**
 * How much of one list of differences the compare dialog shows. A long list starts as a short preview, so that the
 * dialog stays easy to read, and shows every line when the person asks ("Show all N", then "Show less"). Nothing is
 * ever cut off for good: the counts in the headings and on the buttons are the real sizes of the lists, and they are
 * the same whether the list is open or closed. Pure.
 */
object DiffPreview {

    /** How many lines a list that is not opened shows. */
    const val PREVIEW_LINES = 40

    /** Whether the list is long enough to need the "Show all" / "Show less" button: a list that fits in the preview has none. */
    fun needsToggle(total: Int, preview: Int = PREVIEW_LINES): Boolean = total > preview

    /** How many of the [total] lines are shown: all of them when the list is [expanded] (or short), the preview otherwise. */
    fun visibleCount(total: Int, expanded: Boolean, preview: Int = PREVIEW_LINES): Int = when {
        total <= 0 -> 0
        expanded || total <= preview -> total
        else -> preview
    }

    /** How many lines the list holds back while it is closed (0 for a short list, or when it is open). */
    fun hiddenCount(total: Int, expanded: Boolean, preview: Int = PREVIEW_LINES): Int = (total - visibleCount(total, expanded, preview)).coerceAtLeast(0)

    /**
     * How many items one list takes in the dialog's lazy list: its heading, the lines that are shown and, for a long list,
     * the button. The dialog adds these up to know where the heading of the next list is.
     */
    fun itemCount(total: Int, expanded: Boolean, preview: Int = PREVIEW_LINES): Int =
        if (total <= 0) 0 else 1 + visibleCount(total, expanded, preview) + if (needsToggle(total, preview)) 1 else 0
}
