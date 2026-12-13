/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Plays a recap of [count] slides, [slideMillis] each. The person's own pause is separate from the
 * [RecapPauseReason]s, so clearing a reason resumes playback but never overrides a pause the person
 * asked for. Once the last slide has run, playback rests on it with every segment full, and
 * [isEnded] tells the chrome to offer Replay.
 */
class RecapPlayback(
    val count: Int,
    val slideMillis: Long,
) {
    var index by mutableIntStateOf(0)
        private set
    var progressMillis by mutableLongStateOf(0L)
        private set
    var isEnded by mutableStateOf(false)
        private set
    var isUserPaused by mutableStateOf(false)
        private set

    private val reasons = mutableSetOf<RecapPauseReason>()
    private var reasonsVersion by mutableIntStateOf(0)

    /** True while the recap does not advance: the person's Pause, any reason, or the end. */
    val isPaused: Boolean
        get() {
            reasonsVersion
            return isUserPaused || reasons.isNotEmpty() || isEnded
        }

    /** Moves the clock; a slide that runs out hands over to the next one. */
    fun advance(deltaMillis: Long) {
        if (isPaused || count == 0 || deltaMillis <= 0L) return
        progressMillis += deltaMillis
        while (progressMillis >= slideMillis) {
            if (index >= count - 1) {
                progressMillis = slideMillis
                isEnded = true
                return
            }
            progressMillis -= slideMillis
            index++
        }
    }

    /** Next slide, or the end when already on the last one. */
    fun next() {
        if (count == 0) return
        if (index < count - 1) {
            index++
            progressMillis = 0L
        } else {
            progressMillis = slideMillis
            isEnded = true
        }
    }

    /** Previous slide, from the start of the current one. */
    fun previous() {
        if (count == 0) return
        if (index > 0) index--
        progressMillis = 0L
        isEnded = false
    }

    /** Pause, resume, or replay from the first slide when the recap has ended. */
    fun togglePause() {
        when {
            isEnded -> replay()
            else -> isUserPaused = !isUserPaused
        }
    }

    /** Puts playback back where a previous instance left it (after recreation); out-of-range input is clamped. */
    fun restore(slide: Int, progress: Long) {
        if (count == 0) return
        index = slide.coerceIn(0, count - 1)
        progressMillis = progress.coerceIn(0L, slideMillis)
        isEnded = slide >= count - 1 && progress >= slideMillis
    }

    fun replay() {
        index = 0
        progressMillis = 0L
        isEnded = false
        isUserPaused = false
    }

    fun pause(reason: RecapPauseReason) {
        if (reasons.add(reason)) reasonsVersion++
    }

    fun resume(reason: RecapPauseReason) {
        if (reasons.remove(reason)) reasonsVersion++
    }

    /** How much of slide [slide] has played: 0 before it, 1 once it is done. */
    fun fill(slide: Int): Float = when {
        slide < index -> 1f
        slide > index -> 0f
        else -> (progressMillis.toFloat() / slideMillis).coerceIn(0f, 1f)
    }
}
