package com.dot.gallery.core.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryFeedbackTest {

    // Text direction (1, 0): the text score of an item is its first coordinate. Threshold is 0.5 at any sensitivity.
    private val rule = CategoryRule(
        path = CategoryPath.USER,
        vector = floatArrayOf(1f, 0f),
        confuserVectors = emptyList(),
        confuserLambda = 0.25f,
        baseThreshold = 0.5f,
        slope = 0f,
        referenceThreshold = 0.8f,
    )

    /**
     * Item i has text score i / 30; items 0..29. Item 0 is unit length so that it can serve as a reference photo
     * (the reference rule compares dot products of unit vectors); its text score is still 0.
     */
    private val library: List<Pair<Long, FloatArray>> = (0 until 30).map { i ->
        i.toLong() to if (i == 0) floatArrayOf(0f, 1f) else floatArrayOf(i / 30f, 0.1f)
    }

    private fun labels(positives: Map<Long, Long> = emptyMap(), negatives: Map<Long, Long> = emptyMap()) =
        CategoryLabels(positives, negatives)

    @Test
    fun probeAdmitsExactlyTheAnchoredCount() {
        // Items 15..29 are at or above the threshold (K from counting) and the high items 25..29 are positive;
        // the low items 0..4 are removed, which does not change the count.
        val result = rule.classifyWithFeedback(
            sensitivity = 0.25f,
            library = library,
            referenceIds = emptySet(),
            labels = labels(
                positives = (25L..29L).associateWith { 1L },
                negatives = (0L..4L).associateWith { 1L },
            ),
        )

        assertTrue(result.probe)
        assertEquals(10, result.labelCount)
        assertEquals(15, result.anchorK)
        assertEquals((15L..29L).toSet(), result.matches.map { it.mediaId }.toSet())
        assertEquals(result.anchorK, result.matches.size)
    }

    @Test
    fun countAnchorSubtractsNegativesAboveThresholdAndAddsPositivesBelow() {
        // Items 15..29 are above the threshold (15). Positive 3 is below it (+1), negative 20 is above it (-1).
        val result = rule.classifyWithFeedback(
            sensitivity = 0.25f,
            library = library,
            referenceIds = emptySet(),
            labels = labels(
                positives = mapOf(3L to 1L, 25L to 1L, 26L to 1L, 27L to 1L, 28L to 1L),
                negatives = mapOf(20L to 1L, 0L to 1L, 1L to 1L, 2L to 1L, 4L to 1L),
            ),
        )

        assertEquals(15 + 1 - 1, result.anchorK)
    }

    @Test
    fun removedMediaInsideZeroShotTopKDoesNotLowerTheCount() {
        // Item 20 is above the threshold but removed, so K is 15 - 1 = 14 and exactly 14 members are picked
        // from the library without it.
        val result = rule.classifyWithFeedback(
            sensitivity = 0.25f,
            library = library,
            referenceIds = emptySet(),
            labels = labels(
                positives = (25L..29L).associateWith { 1L },
                negatives = (0L..4L).associateWith { 1L } + (20L to 1L),
            ),
        )

        assertTrue(result.probe)
        assertEquals(14, result.anchorK)
        assertEquals(14, result.matches.size)
        assertTrue(result.matches.none { it.mediaId == 20L })
    }

    @Test
    fun excludedMediaIsNeverAdmitted() {
        // The removed items 20..24 are high-scoring, so the probe would otherwise admit them.
        val removed = (20L..24L).toSet()
        val result = rule.classifyWithFeedback(
            sensitivity = 0.25f,
            library = library,
            referenceIds = emptySet(),
            labels = labels(
                positives = (25L..29L).associateWith { 1L },
                negatives = removed.associateWith { 1L },
            ),
        )

        assertTrue(result.probe)
        assertTrue(result.matches.none { it.mediaId in removed })
    }

    @Test
    fun fewerThanMinLabelsFallsBackToClassifyMinusExclusions() {
        val removed = 27L
        val result = rule.classifyWithFeedback(
            sensitivity = 0.25f,
            library = library,
            referenceIds = emptySet(),
            labels = labels(
                positives = mapOf(29L to 1L),
                negatives = mapOf(removed to 1L, 2L to 1L),
            ),
        )

        assertFalse(result.probe)
        assertEquals(0, result.anchorK)
        assertEquals(3, result.labelCount)
        val gate1 = rule.classify(0.25f, library, references = emptyList())
            .map { it.mediaId }
            .filterNot { it == removed || it == 2L }
        assertEquals(gate1, result.matches.map { it.mediaId })
    }

    @Test
    fun positiveThatIsAlsoExcludedCountsAsPositive() {
        // Item 0 is a reference photo, so it is a member through the reference rule. It is also listed as
        // a removal, which must not count as a second label or remove it.
        val result = rule.classifyWithFeedback(
            sensitivity = 0.25f,
            library = library,
            referenceIds = setOf(0L),
            labels = labels(
                positives = mapOf(0L to 1L),
                negatives = mapOf(0L to 1L, 1L to 1L, 2L to 1L, 3L to 1L, 4L to 1L),
            ),
        )

        assertEquals(5, result.labelCount)
        assertTrue(result.matches.any { it.mediaId == 0L })
        assertTrue(result.matches.none { it.mediaId in setOf(1L, 2L, 3L, 4L) })
    }

    @Test
    fun labelsOfDedupesPositivesOverExclusions() {
        val labels = CategoryLabels.of(
            referenceIds = listOf(7L),
            referenceTime = 100L,
            manualAdds = mapOf(8L to 200L),
            exclusions = mapOf(7L to 300L, 8L to 400L, 9L to 500L),
        )

        assertEquals(mapOf(7L to 100L, 8L to 200L), labels.positives)
        assertEquals(mapOf(9L to 500L), labels.negatives)
    }
}
