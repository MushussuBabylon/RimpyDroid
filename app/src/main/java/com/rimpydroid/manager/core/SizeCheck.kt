package com.rimpydroid.manager.core

/**
 * What a batch of downloads will take, set against the room on the phone, for the question "this will be about 2.3 GB
 * and you have 1.1 GB free: go on?". An update only fetches what changed and has no size of its own (see
 * [ModelOps.plan]), so it counts as unknown and adds nothing. Pure JVM.
 */
class SizeCheck(
    /** The bytes of the new mods in the batch (Steam's size of each item). */
    val totalBytes: Long,
    /** How many downloads the batch has. */
    val downloads: Int,
    /** How many of them have no known size (updates, or items Steam gave no size for). */
    val unknown: Int,
    /** Free bytes where the mods go; 0 or less when that could not be read. */
    val freeBytes: Long,
) {
    /** The room needed for [totalBytes]: the mods unpacked with some to spare. */
    val neededBytes: Long get() = SizeChecks.neededFor(totalBytes)

    /** False when the batch certainly does not fit. When the free room is not known it is assumed that it fits. */
    val fits: Boolean get() = freeBytes <= 0L || neededBytes <= freeBytes

    /** Worth a question before the downloads start: a big batch, or one that does not fit. */
    val worthAsking: Boolean get() = downloads > 0 && (totalBytes >= SizeChecks.ASK_FROM_BYTES || !fits)
}

object SizeChecks {

    /** A batch of this size or more is announced before it starts. */
    const val ASK_FROM_BYTES = 300L * 1024 * 1024

    /** The room one download needs: its size, a quarter more for the files being unpacked, and some for the system. */
    fun neededFor(size: Long): Long = if (size <= 0L) 0L else size + size / 4 + 20L * 1024 * 1024

    fun check(plans: List<DownloadPlan>, freeBytes: Long): SizeCheck {
        var total = 0L
        var unknown = 0
        for (p in plans) {
            if (p.sizeHint > 0L) total += p.sizeHint else unknown++
        }
        return SizeCheck(total, plans.size, unknown, freeBytes)
    }
}
