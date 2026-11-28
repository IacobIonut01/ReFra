package com.dot.gallery.editor.render.photo

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreviewPacerTest {

    @Test
    fun aRenderInsideItsPatienceIsSupersededAsBefore() {
        var t = 0L
        val pacer = PreviewPacer(patienceMs = 100) { t }
        assertTrue(pacer.shouldSubmit())
        pacer.submitted()
        t = 60
        assertTrue(pacer.shouldSubmit(), "a newer request still cancels a young render")
        pacer.submitted()
        t = 150
        assertTrue(pacer.shouldSubmit(), "the patience counts from the newest render")
    }

    @Test
    fun aRenderPastItsPatienceLandsBeforeTheNewestRequestGoesOut() {
        var t = 0L
        val pacer = PreviewPacer(patienceMs = 100) { t }
        pacer.submitted()
        // A drag keeps sending: past the patience each request is parked.
        t = 120
        assertFalse(pacer.shouldSubmit())
        t = 180
        assertFalse(pacer.shouldSubmit())
        assertTrue(pacer.held)
        // The slow render lands, so the canvas shows it, and the newest
        // request is due exactly once.
        assertTrue(pacer.landed())
        assertFalse(pacer.held)
        assertTrue(pacer.shouldSubmit())
    }

    @Test
    fun aRenderThatLandsWithNothingParkedQueuesNothing() {
        var t = 0L
        val pacer = PreviewPacer(patienceMs = 100) { t }
        pacer.submitted()
        t = 500
        assertFalse(pacer.landed())
        assertTrue(pacer.shouldSubmit(), "nothing in flight, so nothing to wait for")
    }

    @Test
    fun anInvalidatedRenderNeverParksTheNextRequest() {
        var t = 0L
        val pacer = PreviewPacer(patienceMs = 100) { t }
        pacer.submitted()
        t = 300
        assertFalse(pacer.shouldSubmit())
        // A source switch drops the render; its result never lands.
        pacer.reset()
        assertFalse(pacer.held)
        assertTrue(pacer.shouldSubmit())
        assertFalse(pacer.landed())
    }
}
