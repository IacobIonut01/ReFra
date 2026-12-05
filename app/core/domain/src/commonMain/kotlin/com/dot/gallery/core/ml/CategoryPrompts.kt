/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

/** Prompt construction for category text vectors; the templates and bank are the experiment's fixed values. */
object CategoryPrompts {
    val TEMPLATES: List<String> = listOf(
        "a photo of {}.",
        "a picture of {}.",
        "an image of {}.",
        "a close-up photo of {}.",
        "a photo showing {}.",
        "a phone photo of {}.",
    )

    /** The 15 original default categories (name to searchTerms). Fixed, whatever categories the user keeps. */
    val BANK_TERMS: Map<String, String> = linkedMapOf(
        "Nature" to "nature, landscape, forest, trees, plants, flowers, garden, outdoor scenery",
        "Animals" to "animals, pets, dogs, cats, wildlife, birds, fish, zoo",
        "People" to "people, portrait, selfie, group photo, family, friends, faces",
        "Food" to "food, meal, dish, cooking, restaurant, cuisine, eating, dinner, lunch",
        "Travel" to "travel, vacation, trip, tourism, landmark, monument, sightseeing, adventure",
        "Architecture" to "architecture, building, house, city, urban, skyline, structure, interior design",
        "Art" to "art, painting, drawing, sculpture, museum, gallery, creative, artistic",
        "Sports" to "sports, fitness, exercise, gym, athletics, game, match, competition",
        "Events" to "event, party, celebration, wedding, birthday, concert, festival, gathering",
        "Documents" to "document, text, paper, screenshot, receipt, letter, form, certificate",
        "Vehicles" to "car, vehicle, motorcycle, bike, transport, automobile, truck, boat",
        "Night" to "night, dark, stars, moon, nighttime, evening, lights, city at night",
        "Beach" to "beach, ocean, sea, coast, sand, waves, tropical, seaside, summer",
        "Mountains" to "mountain, hiking, peak, summit, alpine, hills, climbing, trail",
        "Sunset" to "sunset, sunrise, golden hour, sky, dusk, dawn, colorful sky",
    )

    /** Comma-separated terms, trimmed; empty entries dropped. */
    fun terms(searchTerms: String): List<String> =
        searchTerms.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Every term inside every template: the strings whose embeddings are pooled into one category vector. */
    fun ensembleTexts(searchTerms: String): List<String> =
        terms(searchTerms).flatMap { term -> TEMPLATES.map { it.replace("{}", term) } }
}
