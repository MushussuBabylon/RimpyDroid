package com.rimpydroid.manager.core

import java.io.IOException

/**
 * Tells a full disk from other file errors, so the person is told what is wrong ("no room") instead of the raw text
 * of the system, which is not translated and often says nothing ("Operation not permitted"). Pure JVM.
 */
object DiskErrors {

    private val NO_SPACE = listOf(
        "no space left",
        "enospc",
        "not enough space",
        "not enough room",
        "disk quota exceeded",
        "disk full",
    )

    /** Whether [e], or anything that caused it, says that the disk is full. */
    fun isNoSpace(e: Throwable?): Boolean {
        var cur: Throwable? = e
        var depth = 0
        while (cur != null && depth++ < 8) {
            val text = cur.message?.lowercase().orEmpty()
            if (NO_SPACE.any { it in text }) return true
            if (cur.cause === cur) break
            cur = cur.cause
        }
        return false
    }

    /**
     * The error to show for [e] while doing something to [where] (a folder): the one that says "no room" when the disk is full,
     * and [e] itself otherwise.
     */
    fun friendly(e: IOException, where: java.io.File): IOException =
        if (isNoSpace(e)) IOException(Msg.t("Not enough room in {0}. Free some space and try again.", where.path), e) else e
}
