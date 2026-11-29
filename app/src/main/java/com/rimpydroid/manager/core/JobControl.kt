package com.rimpydroid.manager.core

/** Thrown inside a long job when the person has cancelled it. The job cleans up what it had started, then lets this pass. */
class JobCancelled : RuntimeException("cancelled")

/** How far a long job has come: [done] of [total] things (mods), and what it is working on now. */
data class JobProgress(val done: Int, val total: Int, val label: String = "") {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

/**
 * Lets a long file job (a copy, a ZIP) tell how far it is and be stopped. Safe to use from any thread. A job calls
 * [check] between the files it handles; once [cancel] was called, the next [check] throws [JobCancelled].
 */
class JobControl(private val parent: JobControl? = null, private val onProgress: (JobProgress) -> Unit = {}) {

    @Volatile
    private var own: Boolean = false

    /** True once this control, or the one it is a [stage] of, was cancelled. */
    val cancelled: Boolean get() = own || parent?.cancelled == true

    fun cancel() {
        own = true
    }

    fun check() {
        if (cancelled) throw JobCancelled()
    }

    fun report(done: Int, total: Int, label: String = "") {
        onProgress(JobProgress(done, total, label))
    }

    fun report(p: JobProgress) {
        onProgress(p)
    }

    /**
     * A control for one stage of a job that has several: it is cancelled with this one, and what it reports is shown as the
     * part of the whole between [from] and [to] (0 to 1), so a job of two stages has one progress bar that does not start over.
     */
    fun stage(from: Float, to: Float): JobControl = JobControl(this) { p ->
        report(JobProgress(((from + (to - from) * p.fraction) * STEPS).toInt(), STEPS, p.label))
    }

    private companion object {
        const val STEPS = 1000
    }
}
