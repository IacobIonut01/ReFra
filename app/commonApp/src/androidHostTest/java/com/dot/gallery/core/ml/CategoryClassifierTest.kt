package com.dot.gallery.core.ml

import com.dot.gallery.domain.model.Category
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt
import kotlin.random.Random

class CategoryClassifierTest {

    private val fixture: JsonArray by lazy {
        val text = checkNotNull(javaClass.classLoader.getResourceAsStream("categories-scoring-fixture.json")) {
            "categories-scoring-fixture.json missing from host test resources"
        }.bufferedReader().use { it.readText() }
        Json.parseToJsonElement(text).jsonArray
    }

    private fun JsonElement.floats(): FloatArray = jsonArray.map { it.jsonPrimitive.float }.toFloatArray()

    private fun JsonObject.vectors(key: String): Map<String, FloatArray> =
        getValue(key).jsonObject.mapValues { it.value.floats() }

    private val throwingEmbed: (String) -> FloatArray = { error("no text embedding expected, got '$it'") }

    private fun fakeEmbed(dimension: Int): (String) -> FloatArray = { text ->
        val random = Random(text.hashCode())
        val vector = FloatArray(dimension) { random.nextFloat() - 0.5f }
        val norm = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
        FloatArray(dimension) { vector[it] / norm }
    }

    @Test
    fun scoresAndMembershipsMatchExperimentFixture() {
        for (entry in fixture) {
            val obj = entry.jsonObject
            val engine = when (val name = obj.getValue("engine").jsonPrimitive.content) {
                "clip" -> SearchModel.CLIP
                "eg2" -> SearchModel.EMBEDDING_GEMMA_2
                else -> error("unexpected engine $name")
            }
            val calibration = engine.categoryCalibration
            val userCategory = obj.getValue("user_category").jsonObject
            val construction = userCategory.getValue("construction").jsonPrimitive.content
            assertEquals(
                engine.name,
                when (calibration.userConstruction) {
                    UserConstruction.ENSEMBLE -> "mean_ens+c"
                    UserConstruction.JOINED -> "joined+c"
                },
                construction,
            )

            val pooled = obj.vectors("pooled_mean_ens")
            val joined = obj.vectors("joined")
            val bankNames = CategoryPrompts.BANK_TERMS.keys
            val joinedBank = if (calibration.userConstruction == UserConstruction.JOINED) {
                CategoryMath.mean(bankNames.map { joined.getValue(it) })
            } else {
                null
            }
            val anchors = CategoryAnchors(
                pooled = pooled.filterKeys { it != "User:boats" },
                joinedBank = joinedBank,
            )

            val images = obj.getValue("images").jsonArray.map { it.floats() }
            val imageIds = images.indices.map { it.toLong() }.zip(images)
            val expected = obj.getValue("expected").jsonObject

            for ((name, expectation) in expected) {
                val rule = if (name == "User:boats") {
                    val userTerms = userCategory.getValue("terms").jsonPrimitive.content
                    val userVector = when (calibration.userConstruction) {
                        UserConstruction.ENSEMBLE -> CategoryMath.subtract(pooled.getValue(name), anchors.ensembleBank)
                        UserConstruction.JOINED -> CategoryMath.subtract(joined.getValue(name), joinedBank!!)
                    }
                    calibration.ruleFor(userTerms, { anchors }, throwingEmbed, cachedUserVector = userVector)
                } else {
                    val terms = calibration.defaults.keys.single { calibration.defaults.getValue(it).name == name }
                    calibration.ruleFor(terms, { anchors }, throwingEmbed)
                }
                assertTrue("$engine $name has a text rule", rule.path != null)

                val scores = expectation.jsonObject.getValue("score").jsonArray.map { it.jsonPrimitive.float }
                images.forEachIndexed { index, image ->
                    assertEquals("$engine $name score[$index]", scores[index], rule.textScore(image)!!, 1e-4f)
                }
                for (sensitivity in listOf(0.25f, 0.5f)) {
                    val expectedMembers = expectation.jsonObject
                        .getValue("member_at_$sensitivity").jsonArray
                        .map { it.jsonPrimitive.boolean }
                    val actualMembers = rule.classify(sensitivity, imageIds, references = emptyList())
                        .map { it.mediaId }
                        .toSet()
                    expectedMembers.forEachIndexed { index, member ->
                        assertEquals("$engine $name member[$index] at $sensitivity", member, index.toLong() in actualMembers)
                    }
                }
            }
        }
    }

    @Test
    fun promptsSplitTermsAndExpandTemplates() {
        assertEquals(listOf("nature", "landscape", "outdoor scenery"), CategoryPrompts.terms(" nature, ,landscape,outdoor scenery, "))
        assertEquals(
            listOf(
                "a photo of cat.",
                "a picture of cat.",
                "an image of cat.",
                "a close-up photo of cat.",
                "a photo showing cat.",
                "a phone photo of cat.",
                "a photo of dog.",
                "a picture of dog.",
                "an image of dog.",
                "a close-up photo of dog.",
                "a photo showing dog.",
                "a phone photo of dog.",
            ),
            CategoryPrompts.ensembleTexts("cat, dog"),
        )
        assertEquals(emptyList<String>(), CategoryPrompts.ensembleTexts(" , "))
    }

    @Test
    fun defaultCategoriesUseCalibratedPathWithPets() {
        val names = Category.DEFAULT_CATEGORIES.map { it.name }
        assertEquals(names.indexOf("Animals") + 1, names.indexOf("Pets"))
        assertEquals("pets, dog, cat, puppy, kitten", Category.DEFAULT_CATEGORIES[names.indexOf("Pets")].searchTerms)

        for (engine in SearchModel.entries) {
            val calibration = engine.categoryCalibration
            assertEquals(16, calibration.defaults.size)
            for (category in Category.DEFAULT_CATEGORIES) {
                assertTrue("${engine.name} ${category.name}", calibration.defaults.containsKey(category.searchTerms))
            }
            val anchors = buildCategoryAnchors(calibration, fakeEmbed(8))
            val rule = calibration.ruleFor("pets, dog, cat, puppy, kitten", { anchors }, throwingEmbed)
            assertEquals(CategoryPath.CALIBRATED, rule.path)
            assertTrue(rule.confuserVectors.isEmpty())

            val animals = calibration.ruleFor(
                "animals, pets, dogs, cats, wildlife, birds, fish, zoo", { anchors }, throwingEmbed
            )
            assertEquals(CategoryPath.CALIBRATED, animals.path)
            assertEquals(2, animals.confuserVectors.size)
        }
    }

    @Test
    fun editedOrUnknownTermsUseEngineUserConstruction() {
        val calls = mutableListOf<String>()
        val recording: (String) -> FloatArray = { text ->
            calls += text
            fakeEmbed(8)(text)
        }
        val clip = SearchModel.CLIP.categoryCalibration
        val clipAnchors = buildCategoryAnchors(clip, fakeEmbed(8))
        val edited = clip.ruleFor("pets, dog, cat", { clipAnchors }, recording)
        assertEquals(CategoryPath.USER, edited.path)
        assertEquals(clip.userBaseThreshold, edited.threshold(CategoryCalibration.BASE_SENSITIVITY), 0f)
        assertEquals(CategoryPrompts.ensembleTexts("pets, dog, cat").toSet(), calls.toSet())

        calls.clear()
        val eg2 = SearchModel.EMBEDDING_GEMMA_2.categoryCalibration
        val eg2Anchors = buildCategoryAnchors(eg2, fakeEmbed(8))
        val joinedRule = eg2.ruleFor("boat, ship, sailboat", { eg2Anchors }, recording)
        assertEquals(CategoryPath.USER, joinedRule.path)
        assertEquals(listOf("boat, ship, sailboat"), calls)
    }

    @Test
    fun thresholdIsBaseAtAnchorSensitivityAndSlopeAboveIt() {
        val rule = CategoryRule(
            path = CategoryPath.USER,
            vector = floatArrayOf(1f, 0f),
            confuserVectors = emptyList(),
            confuserLambda = 0.25f,
            baseThreshold = 0.1f,
            slope = 0.2f,
            referenceThreshold = 0.8f,
        )
        assertEquals(0.1f, rule.threshold(0.25f), 1e-6f)
        assertEquals(0.15f, rule.threshold(0.5f), 1e-6f)
        assertEquals(0.05f, rule.threshold(0f), 1e-6f)
    }

    @Test
    fun referenceRuleUsesReferenceThresholdNotTextThreshold() {
        val rule = CategoryRule(
            path = CategoryPath.USER,
            vector = floatArrayOf(1f, 0f, 0f, 0f),
            confuserVectors = emptyList(),
            confuserLambda = 0.25f,
            baseThreshold = 0.05f,
            slope = 0f,
            referenceThreshold = 0.8f,
        )
        val reference = floatArrayOf(0f, 1f, 0f, 0f)
        // Text score 0.0 and reference cosine 0.6 (above the 0.05 text threshold, below 0.8): not a member.
        val belowReference = normalize(floatArrayOf(0f, 0.6f, 0.8f, 0f))
        // Text score 0.0 and reference cosine 0.9: member through the reference rule alone.
        val nearReference = normalize(floatArrayOf(0f, 0.9f, 0.4359f, 0f))
        val matches = rule.classify(
            sensitivity = 0.25f,
            images = listOf(1L to belowReference, 2L to nearReference),
            references = listOf(reference),
        )
        assertEquals(listOf(2L), matches.map { it.mediaId })
        assertEquals(rule.textScore(nearReference)!!, matches.single().similarityScore, 1e-6f)
    }

    @Test
    fun referencesOnlyCategoryMatchesByReferenceCosine() {
        val calibration = SearchModel.CLIP.categoryCalibration
        val rule = calibration.ruleFor("", { error("no anchors needed") }, throwingEmbed)
        assertNull(rule.path)
        assertNull(rule.vector)
        val reference = floatArrayOf(1f, 0f)
        val matches = rule.classify(
            sensitivity = 0.25f,
            images = listOf(10L to floatArrayOf(1f, 0f), 11L to normalize(floatArrayOf(0.5f, 0.866f))),
            references = listOf(reference),
        )
        assertEquals(listOf(10L), matches.map { it.mediaId })
        assertEquals(1f, matches.single().similarityScore, 1e-6f)
        assertFalse(matches.any { it.mediaId == 11L })
    }

    private fun normalize(v: FloatArray): FloatArray {
        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(v.size) { v[it] / norm }
    }
}
