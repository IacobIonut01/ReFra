/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

/**
 * The detector + embedder pair behind on-device face grouping, offered as quality tiers.
 *
 * Only tiers whose model groups are published can be selected ([isAvailable]). A tier owns its
 * embedding space, so switching tiers changes [revisionTag] and every face row written by another
 * tier becomes stale: the next PERSONS scan detects, embeds and clusters the library again.
 */
enum class FaceModel(
    /** Model groups this tier needs: the detector ([detectorGroup]) first, then the embedder. */
    val groups: List<ModelGroup>,
    /** Embedding vector length the clusterer expects from this tier's embedder. */
    val embeddingDimension: Int,
    /** Appended to the face index and cluster revisions. */
    val revisionTag: String,
    /** Longest side, in pixels, of the thumbnail and the square detector input. */
    val detectionSize: Int,
    /** Approximate download size of all [groups], surfaced before the user downloads them. */
    val approxSizeBytes: Long,
) {
    /** YuNet int8 detector at 640 px + SFace int8 embedder (128-d): the default, bundled in WithML. */
    BALANCED(
        groups = listOf(ModelGroup.FACE_DETECT, ModelGroup.FACE_RECOGNITION),
        embeddingDimension = 128,
        revisionTag = "balanced-v1",
        detectionSize = 640,
        approxSizeBytes = 9_994_417L,
    ),

    /** YuNet int8 detector at 960 px + full-precision SFace embedder (128-d): finds smaller faces. */
    ACCURATE(
        groups = listOf(ModelGroup.FACE_DETECT, ModelGroup.FACE_RECOGNITION_ACCURATE),
        embeddingDimension = 128,
        revisionTag = "accurate-v1",
        detectionSize = 960,
        approxSizeBytes = 38_793_837L,
    );

    /** Whether this tier's models are published, so it can be downloaded and selected. */
    val isAvailable: Boolean get() = groups.isNotEmpty()

    val detectorGroup: ModelGroup get() = groups[0]

    val embedderGroup: ModelGroup get() = groups[1]

    /** Suffix for the face index and cluster phase revisions. */
    val revisionSuffix: String get() = if (revisionTag.isEmpty()) "" else ":$revisionTag"

    companion object {
        val DEFAULT = BALANCED

        /** A persisted tier name, falling back to [DEFAULT] for unknown or retired tiers. */
        fun resolve(name: String?): FaceModel =
            entries.firstOrNull { it.name == name }?.takeIf { it.isAvailable } ?: DEFAULT
    }
}
