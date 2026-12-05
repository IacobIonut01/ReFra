/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

/**
 * Per-engine calibration for category scoring, fit by the Categories experiment.
 *
 * [defaults] is keyed by the exact default searchTerms string; a category whose searchTerms match a key
 * is scored on the calibrated path, anything else on the user path with [userConstruction].
 */
class CategoryCalibration(
    val defaults: Map<String, DefaultCategoryCalibration>,
    val defaultSensitivitySlope: Float,
    val userConstruction: UserConstruction,
    val userBaseThreshold: Float,
    val userSensitivitySlope: Float,
    val referenceThreshold: Float,
    val confuserLambda: Float = 0.25f,
) {
    companion object {
        /** Sensitivity at which the base thresholds were fit; threshold(s) = base + (s - this) * slope. */
        const val BASE_SENSITIVITY = 0.25f

        val CLIP = CategoryCalibration(
            defaults = mapOf(
                "nature, landscape, forest, trees, plants, flowers, garden, outdoor scenery" to DefaultCategoryCalibration("Nature", 0.010687382891774178f, listOf("Food", "Art")),
                "animals, pets, dogs, cats, wildlife, birds, fish, zoo" to DefaultCategoryCalibration("Animals", 0.005364747252315283f, listOf("Food", "Nature")),
                "people, portrait, selfie, group photo, family, friends, faces" to DefaultCategoryCalibration("People", 0.011733340099453926f, listOf("Animals", "Nature")),
                "food, meal, dish, cooking, restaurant, cuisine, eating, dinner, lunch" to DefaultCategoryCalibration("Food", 0.03460447117686272f, listOf("Animals", "Architecture")),
                "travel, vacation, trip, tourism, landmark, monument, sightseeing, adventure" to DefaultCategoryCalibration("Travel", 0.026449918746948242f, listOf("Vehicles", "Sports")),
                "architecture, building, house, city, urban, skyline, structure, interior design" to DefaultCategoryCalibration("Architecture", 0.016397805884480476f, listOf("Vehicles", "Art")),
                "art, painting, drawing, sculpture, museum, gallery, creative, artistic" to DefaultCategoryCalibration("Art", 0.0216202512383461f, listOf("Architecture", "People")),
                "sports, fitness, exercise, gym, athletics, game, match, competition" to DefaultCategoryCalibration("Sports", 0.0244454313069582f, listOf("People", "Vehicles")),
                "event, party, celebration, wedding, birthday, concert, festival, gathering" to DefaultCategoryCalibration("Events", 0.03002617508172989f, listOf("People", "Food")),
                "document, text, paper, screenshot, receipt, letter, form, certificate" to DefaultCategoryCalibration("Documents", 0.04082956910133362f, listOf("Art", "People")),
                "car, vehicle, motorcycle, bike, transport, automobile, truck, boat" to DefaultCategoryCalibration("Vehicles", 0.017466269433498383f, listOf("Animals", "Architecture")),
                "night, dark, stars, moon, nighttime, evening, lights, city at night" to DefaultCategoryCalibration("Night", 0.04707945138216019f, listOf("Animals", "Vehicles")),
                "beach, ocean, sea, coast, sand, waves, tropical, seaside, summer" to DefaultCategoryCalibration("Beach", 0.030515171587467194f, listOf("Animals", "Food")),
                "mountain, hiking, peak, summit, alpine, hills, climbing, trail" to DefaultCategoryCalibration("Mountains", 0.039559151977300644f, listOf("Nature", "Sports")),
                "sunset, sunrise, golden hour, sky, dusk, dawn, colorful sky" to DefaultCategoryCalibration("Sunset", 0.04537159949541092f, listOf("Nature", "Animals")),
                "pets, dog, cat, puppy, kitten" to DefaultCategoryCalibration("Pets", 0.022399337962269783f, emptyList()),
            ),
            defaultSensitivitySlope = 0.027178816497325897f,
            userConstruction = UserConstruction.ENSEMBLE,
            userBaseThreshold = 0.040541467070579526f,
            userSensitivitySlope = 0.027178816497325897f,
            referenceThreshold = 0.8f,
        )

        val EMBEDDING_GEMMA_2 = CategoryCalibration(
            defaults = mapOf(
                "nature, landscape, forest, trees, plants, flowers, garden, outdoor scenery" to DefaultCategoryCalibration("Nature", 0.018439656123518944f, listOf("Animals", "Food")),
                "animals, pets, dogs, cats, wildlife, birds, fish, zoo" to DefaultCategoryCalibration("Animals", 0.01855124905705452f, listOf("Food", "Nature")),
                "people, portrait, selfie, group photo, family, friends, faces" to DefaultCategoryCalibration("People", 0.007960758171975613f, listOf("Animals", "Food")),
                "food, meal, dish, cooking, restaurant, cuisine, eating, dinner, lunch" to DefaultCategoryCalibration("Food", 0.0207048449665308f, listOf("Documents", "Architecture")),
                "travel, vacation, trip, tourism, landmark, monument, sightseeing, adventure" to DefaultCategoryCalibration("Travel", 0.03081304021179676f, listOf("Vehicles", "Sports")),
                "architecture, building, house, city, urban, skyline, structure, interior design" to DefaultCategoryCalibration("Architecture", 0.01643129624426365f, listOf("Vehicles", "Art")),
                "art, painting, drawing, sculpture, museum, gallery, creative, artistic" to DefaultCategoryCalibration("Art", 0.03770866617560387f, listOf("Vehicles", "People")),
                "sports, fitness, exercise, gym, athletics, game, match, competition" to DefaultCategoryCalibration("Sports", 0.03837103024125099f, listOf("People", "Architecture")),
                "event, party, celebration, wedding, birthday, concert, festival, gathering" to DefaultCategoryCalibration("Events", 0.030482295900583267f, listOf("Vehicles", "People")),
                "document, text, paper, screenshot, receipt, letter, form, certificate" to DefaultCategoryCalibration("Documents", 0.042351946234703064f, listOf("Art", "People")),
                "car, vehicle, motorcycle, bike, transport, automobile, truck, boat" to DefaultCategoryCalibration("Vehicles", 0.010219818912446499f, listOf("Architecture", "Art")),
                "night, dark, stars, moon, nighttime, evening, lights, city at night" to DefaultCategoryCalibration("Night", 0.04268418624997139f, listOf("Vehicles", "Animals")),
                "beach, ocean, sea, coast, sand, waves, tropical, seaside, summer" to DefaultCategoryCalibration("Beach", 0.03228725492954254f, listOf("Animals", "Nature")),
                "mountain, hiking, peak, summit, alpine, hills, climbing, trail" to DefaultCategoryCalibration("Mountains", 0.04526418447494507f, listOf("Animals", "Nature")),
                "sunset, sunrise, golden hour, sky, dusk, dawn, colorful sky" to DefaultCategoryCalibration("Sunset", 0.045241910964250565f, listOf("Night", "Nature")),
                "pets, dog, cat, puppy, kitten" to DefaultCategoryCalibration("Pets", 0.01890435814857483f, emptyList()),
            ),
            defaultSensitivitySlope = 0.03473104536533356f,
            userConstruction = UserConstruction.JOINED,
            userBaseThreshold = 0.048195645213127136f,
            userSensitivitySlope = 0.057794228196144104f,
            referenceThreshold = 0.85f,
        )
    }
}
