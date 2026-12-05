package com.dot.gallery.core.ml

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class ProbeTrainerTest {

    private val fixture: JsonArray by lazy {
        val text = checkNotNull(javaClass.classLoader.getResourceAsStream("probe-fixture-small.json")) {
            "probe-fixture-small.json missing from host test resources"
        }.bufferedReader().use { it.readText() }
        Json.parseToJsonElement(text).jsonArray
    }

    private fun JsonElement.doubles(): DoubleArray = jsonArray.map { it.jsonPrimitive.double }.toDoubleArray()

    @Test
    fun fitMatchesExperimentFixtureWithOffsets() {
        assertEquals(3, fixture.size)
        for ((index, entry) in fixture.withIndex()) {
            val obj = entry.jsonObject
            val x = obj.getValue("x").jsonArray.map { it.doubles() }.toTypedArray()
            val y = obj.getValue("y").doubles()
            val offset = obj.getValue("offset").doubles()
            val w0 = obj.getValue("w0").doubles()
            val b0 = obj.getValue("b0").jsonPrimitive.double
            val lam = obj.getValue("lam").jsonPrimitive.double
            val expectedW = obj.getValue("expected_w").doubles()
            val expectedB = obj.getValue("expected_b").jsonPrimitive.double
            val expectedLoss = obj.getValue("expected_loss").jsonPrimitive.double

            val fit = ProbeTrainer.fit(x, y, offset, w0, b0, lam)

            val lossError = abs(fit.loss - expectedLoss) / abs(expectedLoss)
            assertTrue("case $index loss error $lossError", lossError < 1e-6)
            var diff = 0.0
            var norm = 0.0
            for (j in expectedW.indices) {
                diff += (fit.weights[j] - expectedW[j]) * (fit.weights[j] - expectedW[j])
                norm += expectedW[j] * expectedW[j]
            }
            val relW = sqrt(diff) / sqrt(norm)
            assertTrue("case $index w error $relW", relW < 1e-4)
            assertEquals("case $index bias", expectedB, fit.bias, 1e-3 * (1 + abs(expectedB)))
        }
    }
}
