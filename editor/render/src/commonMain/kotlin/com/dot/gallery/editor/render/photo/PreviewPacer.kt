package com.dot.gallery.editor.render.photo

/**
 * Paces CPU preview requests against a renderer slower than they arrive.
 *
 * The preview scheduler cancels the in-flight render for every newer
 * request. While a slider or straighten drag sends requests faster than the
 * CPU renders them (an older phone or tablet without the shader path), every
 * render is cancelled and the canvas shows nothing new until the drag stops.
 * Once a render has run for [patienceMs], a newer request waits for it
 * instead: that render lands, then the newest request goes out. A renderer
 * that finishes inside the patience is paced exactly as before.
 *
 * Confined to the session's owner thread, like the rest of its preview state.
 */
internal class PreviewPacer(
    private val patienceMs: Long = PATIENCE_MS,
    private val now: () -> Long
) {
    private var inFlight = false
    private var startedAt = 0L

    /** Whether a request is parked until the current render lands. */
    var held = false
        private set

    /**
     * Whether a new request should go out now. False parks it: the render
     * in flight has run past its patience and lands first ([landed]).
     */
    fun shouldSubmit(): Boolean {
        if (inFlight && now() - startedAt >= patienceMs) {
            held = true
            return false
        }
        return true
    }

    /** A render was submitted, superseding any in flight. */
    fun submitted() {
        inFlight = true
        startedAt = now()
        held = false
    }

    /**
     * The current render landed or failed. Returns whether a parked request
     * is now due.
     */
    fun landed(): Boolean {
        inFlight = false
        val due = held
        held = false
        return due
    }

    /** In-flight work was invalidated: a source switch, the shader taking over, close. */
    fun reset() {
        inFlight = false
        held = false
    }

    companion object {
        /** How long a render may run before a newer request waits for it. */
        const val PATIENCE_MS = 100L
    }
}
