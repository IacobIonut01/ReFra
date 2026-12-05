package com.dot.gallery.domain.util

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

private val REFERENCE_BURST_PATTERNS = listOf(
    Regex("^IMG_(?<key>\\d{8}_\\d{6,9})_BURST\\d+(_COVER)?$"),
    Regex("^(?<key>\\d{8}_\\d{6})_(\\d+)$"),
    Regex("^DSC(PDC)?_\\d+_BURST(?<key>\\d{17})(_COVER)?$"),
)

private val REFERENCE_PIXEL_SUFFIX = Regex(
    "\\.(ORIGINAL|RAW-\\d+|NIGHT|PORTRAIT|LONG_EXPOSURE|MP|MOTION-\\d+|PANO|TOP|BOTTOM|COVER|BURST\\d*)",
    RegexOption.IGNORE_CASE
)
private val REFERENCE_COPY_PARENS = Regex("\\(\\d+\\)$")
private val REFERENCE_COPY_TILDE = Regex("~\\d+$")
private val REFERENCE_EDITED_UNDERSCORE = Regex("_edited$", RegexOption.IGNORE_CASE)
private val REFERENCE_EDITED_DASH = Regex("-edited$", RegexOption.IGNORE_CASE)
private val REFERENCE_COVER = Regex("_COVER$", RegexOption.IGNORE_CASE)
private val REFERENCE_BURST_SUFFIX = Regex("_BURST\\d*$", RegexOption.IGNORE_CASE)
private val REFERENCE_HDR = Regex("_HDR$", RegexOption.IGNORE_CASE)

/**
 * Verbatim copy of the original [Media.groupBaseName] implementation, kept
 * as the oracle for the fast-path [groupBaseNameOf].
 */
private fun referenceGroupBaseName(label: String): String {
    val nameWithoutExt = label.substringBeforeLast(".")
    for (pattern in REFERENCE_BURST_PATTERNS) {
        val match = pattern.matchEntire(nameWithoutExt)
        if (match != null) {
            return match.groups["key"]?.value ?: nameWithoutExt
        }
    }
    return nameWithoutExt
        .replace(REFERENCE_PIXEL_SUFFIX, "")
        .replace(REFERENCE_COPY_PARENS, "")
        .replace(REFERENCE_COPY_TILDE, "")
        .replace(REFERENCE_EDITED_UNDERSCORE, "")
        .replace(REFERENCE_EDITED_DASH, "")
        .replace(REFERENCE_COVER, "")
        .replace(REFERENCE_BURST_SUFFIX, "")
        .replace(REFERENCE_HDR, "")
        .trim()
}

class GroupBaseNameTest {

    @Test
    fun fastPathMatchesReferenceOnHandCorpus() {
        val corpus = listOf(
            "IMG_20151021_072800_BURST007.jpg",
            "IMG_20151021_072800123_BURST007_COVER.jpg",
            "IMG_20151021_072800_BURST007_COVER.dng",
            "20151021_072800_007.jpg",
            "20151021_072800_1234.heic",
            "DSC_0007_BURST20151021072800123.jpg",
            "DSCPDC_0007_BURST20151021072800123_COVER.jpg",
            "DSC_0007_BURST20151021072800123_COVER.arw",
            "PXL_20230101_120000000.RAW-01.MP.COVER.jpg",
            "PXL_20230101_120000000.RAW-01.COVER.dng",
            "PXL_20230101_120000000.NIGHT.jpg",
            "PXL_20230101_120000000.ORIGINAL.jpg",
            "PXL_20230101_120000000.PORTRAIT.jpg",
            "PXL_20230101_120000000.LONG_EXPOSURE.jpg",
            "PXL_20230101_120000000.MOTION-01.jpg",
            "PXL_20230101_120000000.PANO.jpg",
            "PXL_20230101_120000000.TOP.jpg",
            "PXL_20230101_120000000.BOTTOM.jpg",
            "PXL_20230101_120000000.BURST12.jpg",
            "photo(1).jpg",
            "photo (2).jpg",
            "photo~2.jpg",
            "photo_edited.jpg",
            "photo-EDITED.jpg",
            "photo_edited_edited.jpg",
            "IMG_1234_burst12.jpg",
            "IMG_1234_BURST.jpg",
            "IMG_1234_HDR.jpg",
            "IMG_1234_hdr_edited.jpg",
            "noextension",
            "noextension_edited",
            ".hidden",
            ".hidden.edited.jpg",
            "many.dots.in.name.jpg",
            "many.dots.NIGHT.name.jpg",
            "",
            "   ",
            " .jpg",
            "edited.jpg",
            "_edited.jpg",
            "-edited.jpg",
            "_cover.jpg",
            "_hdr.jpg",
            "_burst.jpg",
            "~.jpg",
            "~9.jpg",
            "(1).jpg",
            "IMG_.jpg",
            "IMG__BURST.jpg",
            "IMG_x_BURST.jpg",
            "DSC.jpg",
            "DSC_.jpg",
            "DSCPDC_x_BURST.jpg",
            "9lives.jpg",
            "9_edited.jpg",
            "IMG_20151021_072800_burst007.jpg",
            "ıoto_edited.jpg",
            "ſhoto-HDR.jpg",
            "IMG_20151021_072800_BURST007_COVER_COVER.jpg",
            "a.burst12",
            "a_BURST",
            "ends with space .jpg",
            "tilde~in~middle~3.jpg",
        )
        for (label in corpus) {
            assertEquals(
                "label=<$label>",
                referenceGroupBaseName(label),
                groupBaseNameOf(label)
            )
        }
    }

    @Test
    fun fastPathMatchesReferenceOnRandomNames() {
        val tokens = listOf(
            "IMG_", "DSC", "DSCPDC_", "PXL_", "20151021_072800", "_BURST",
            "_BURST007", "_BURST12", "_COVER", "_cover", "_HDR", "_hdr",
            "_edited", "-EDITED", "-edited", ".NIGHT", ".ORIGINAL",
            ".RAW-01", ".MP.COVER", ".PORTRAIT", ".PANO", ".MOTION-2",
            ".BURST4", ".TOP", "(1)", "(12)", "~2", "~13", " ", ".", "x",
            "photo", "007", "123456", "_", "-", "ı", "ſ", "()", "~",
        )
        val extensions = listOf("jpg", "dng", "heic", "mp4", "arw", "JPG")
        val random = Random(1519)
        repeat(25_000) {
            val name = buildString {
                repeat(random.nextInt(0, 6)) { append(tokens.random(random)) }
            }
            val label = if (random.nextBoolean() && name.isNotEmpty()) {
                "$name.${extensions.random(random)}"
            } else name
            assertEquals(
                "label=<$label>",
                referenceGroupBaseName(label),
                groupBaseNameOf(label)
            )
        }
    }
}
