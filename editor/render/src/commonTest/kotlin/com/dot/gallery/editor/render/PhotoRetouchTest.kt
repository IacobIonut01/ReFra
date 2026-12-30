package com.dot.gallery.editor.render

import com.dot.gallery.editor.core.model.NormalizedPoint
import com.dot.gallery.editor.core.model.PhotoColourTone
import com.dot.gallery.editor.core.model.PhotoCropShape
import com.dot.gallery.editor.core.model.PhotoCutoutMatte
import com.dot.gallery.editor.core.model.PhotoEffects
import com.dot.gallery.editor.core.model.PhotoMarkup
import com.dot.gallery.editor.core.model.PhotoMarkupMetrics
import com.dot.gallery.editor.core.model.PhotoMarkupStroke
import com.dot.gallery.editor.core.model.PhotoMarkupText
import com.dot.gallery.editor.core.model.PhotoMarkupType
import com.dot.gallery.editor.core.model.PhotoRetouch
import com.dot.gallery.editor.core.model.PixelSize
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.test.runTest

class PhotoRetouchTest {

    private val size = PixelSize(64, 48)

    /** A gradient so blur, mosaic and edges all have something to change. */
    private suspend fun gradient(): LinearRgbaFrame {
        val pixels = IntArray(size.width * size.height) { index ->
            val x = index % size.width
            val y = index / size.width
            (0xFF shl 24) or ((x * 4) shl 16) or ((y * 5) shl 8) or ((x + y) * 2)
        }
        return SrgbPixels(size, pixels).toLinearFrame()
    }

    private suspend fun render(retouch: PhotoRetouch, frame: LinearRgbaFrame): IntArray =
        PhotoRetouchRenderer(retouch, size).process(frame).toSrgbPixels().copyPixels()

    private fun stroke(type: PhotoMarkupType, color: Int = -0x10000) = PhotoMarkupStroke(
        type = type,
        points = persistentListOf(NormalizedPoint(0.2f, 0.5f), NormalizedPoint(0.8f, 0.5f)),
        size = 60f,
        strength = 80f,
        color = color
    )

    @Test
    fun neutralRecipeReturnsTheSameFrame() = runTest {
        val frame = gradient()
        assertSame(frame, PhotoRetouchRenderer(PhotoRetouch(), size).process(frame))
    }

    @Test
    fun penPaintsItsColourAlongTheStroke() = runTest {
        val out = render(
            PhotoRetouch(markup = PhotoMarkup(persistentListOf(stroke(PhotoMarkupType.Pen)))),
            gradient()
        )
        assertEquals(0xFFFF0000.toInt(), out[size.height / 2 * size.width + size.width / 2])
    }

    @Test
    fun blurOverPenHidesTheInkBeneathIt() = runTest {
        val frame = gradient()
        val blurOnly = render(
            PhotoRetouch(markup = PhotoMarkup(persistentListOf(stroke(PhotoMarkupType.Blur)))),
            frame
        )
        val penThenBlur = render(
            PhotoRetouch(
                markup = PhotoMarkup(
                    persistentListOf(stroke(PhotoMarkupType.Pen), stroke(PhotoMarkupType.Blur))
                )
            ),
            frame
        )
        val centre = size.height / 2 * size.width + size.width / 2
        // Both read the frame from before markup, so red never leaks through.
        assertEquals(blurOnly[centre], penThenBlur[centre])
    }

    @Test
    fun mosaicFlattensABlockToOneColour() = runTest {
        val out = render(
            PhotoRetouch(markup = PhotoMarkup(persistentListOf(stroke(PhotoMarkupType.Mosaic)))),
            gradient()
        )
        val row = size.height / 2 * size.width
        assertEquals(out[row + 30], out[row + 31])
    }

    @Test
    fun colourToneChangesPixelsAndBlackWhiteRemovesChroma() = runTest {
        val frame = gradient()
        val out = render(
            PhotoRetouch(tone = PhotoColourTone(blackWhite = 1f)),
            frame
        )
        val pixel = out[size.width * 10 + 20]
        assertEquals((pixel shr 16) and 0xFF, (pixel shr 8) and 0xFF)
        assertEquals((pixel shr 8) and 0xFF, pixel and 0xFF)
    }

    @Test
    fun posterizeLeavesFewLevels() = runTest {
        val out = render(PhotoRetouch(effects = PhotoEffects(posterize = 1f)), gradient())
        assertTrue(out.map { (it shr 16) and 0xFF }.toSet().size <= 2)
        assertEquals(2, posterizeLevels(1f))
        assertEquals(24, posterizeLevels(0f))
    }

    @Test
    fun edgesReadTrueImageBordersAsNoEdge() = runTest {
        val out = render(PhotoRetouch(effects = PhotoEffects(edges = 1f)), gradient())
        assertEquals(0xFF000000.toInt(), out[0])
        assertNotEquals(0xFF000000.toInt(), out[size.width * 10 + 10])
    }

    @Test
    fun borderPaintsAnInsetRingWithoutGrowingTheFrame() = runTest {
        val frame = gradient()
        val colour = 0xFF2962FF.toInt()
        val result = PhotoRetouchRenderer(
            PhotoRetouch(effects = PhotoEffects(borderWidth = 1f, borderColor = colour)),
            size
        ).process(frame).toSrgbPixels()
        assertEquals(size, result.size)
        assertEquals(colour, result.argbAt(0, 0))
        assertEquals(colour, result.argbAt(size.width - 1, size.height - 1))
        assertNotEquals(colour, result.argbAt(size.width / 2, size.height / 2))
    }

    @Test
    fun matteMakesTheBackgroundTransparentAndKeepsTheSubject() = runTest {
        val alpha = ByteArray(4)
        alpha[1] = 0xFF.toByte()
        val out = render(
            PhotoRetouch(matte = PhotoCutoutMatte(2, 2, alpha)),
            gradient()
        )
        assertEquals(0, out[0] ushr 24)
        assertTrue((out[size.width - 1] ushr 24) > 200)
    }

    @Test
    fun rotatedTextPaintsAlongItsRotation() = runTest {
        val frame = gradient()
        val ink = 0xFFFF0000.toInt()
        val base = frame.toSrgbPixels().copyPixels()
        fun redExtent(pixels: IntArray): Pair<Int, Int> {
            var minX = Int.MAX_VALUE; var maxX = -1; var minY = Int.MAX_VALUE; var maxY = -1
            for (y in 0 until size.height) for (x in 0 until size.width) {
                // Only what the label changed counts, not the gradient's own reds.
                if (pixels[y * size.width + x] != base[y * size.width + x]) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
            return (maxX - minX) to (maxY - minY)
        }
        fun label(rotation: Float) = PhotoRetouch(
            markup = PhotoMarkup(
                texts = persistentListOf(
                    PhotoMarkupText(1L, "IIIIIIII", 0.5f, 0.5f, ink, 0.2f, rotation)
                )
            )
        )
        val (flatW, flatH) = redExtent(render(label(0f), frame))
        val (uprightW, uprightH) = redExtent(render(label(90f), frame))
        assertTrue(flatW > flatH, "flat text runs across: $flatW x $flatH")
        assertTrue(uprightH > uprightW, "rotated text runs down: $uprightW x $uprightH")
    }

    @Test
    fun rotatedAndMultilineTextMatchAcrossBands() = runTest {
        val frame = gradient()
        val retouch = PhotoRetouch(
            markup = PhotoMarkup(
                texts = persistentListOf(
                    PhotoMarkupText(1L, "Top\nBottom", 0.5f, 0.5f, -1, 0.2f, 33f)
                )
            )
        )
        val renderer = PhotoRetouchRenderer(retouch, size)
        val full = renderer.process(frame).toSrgbPixels().copyPixels()
        val source = frame.copyPixels()
        val banded = IntArray(full.size)
        var y = 0
        while (y < size.height) {
            val rows = minOf(5, size.height - y)
            val slice = source.copyOfRange(y * size.width * 4, (y + rows) * size.width * 4)
            val band = LinearRgbaFrame(PixelSize(size.width, rows), slice)
            renderer.process(band, originY = y).toSrgbPixels().copyPixels()
                .copyInto(banded, y * size.width)
            y += rows
        }
        assertContentEquals(full, banded)
    }

    @Test
    fun bandedRenderMatchesTheFullFrame() = runTest {
        val frame = gradient()
        val retouch = PhotoRetouch(
            tone = PhotoColourTone(skin = 0.3f),
            effects = PhotoEffects(edges = 0.4f, borderWidth = 0.2f),
            markup = PhotoMarkup(
                persistentListOf(stroke(PhotoMarkupType.Blur), stroke(PhotoMarkupType.Mosaic))
            )
        )
        val renderer = PhotoRetouchRenderer(retouch, size)
        val full = renderer.process(frame).toSrgbPixels().copyPixels()
        val source = frame.copyPixels()
        val banded = IntArray(full.size)
        val rows = 7
        var y = 0
        while (y < size.height) {
            val bandRows = minOf(rows, size.height - y)
            val halo = renderer.halo(y, bandRows)
            val top = maxOf(0, y - halo)
            val bottom = minOf(size.height, y + bandRows + halo)
            val slice = source.copyOfRange(
                top * size.width * 4, bottom * size.width * 4
            )
            val band = LinearRgbaFrame(PixelSize(size.width, bottom - top), slice)
            val out = renderer.process(band, originY = top).toSrgbPixels().copyPixels()
            out.copyInto(
                banded, y * size.width,
                (y - top) * size.width, (y - top + bandRows) * size.width
            )
            y += bandRows
        }
        assertContentEquals(full, banded)
    }

    @Test
    fun aCircleCropClearsTheCornersAndKeepsTheCentre() = runTest {
        val square = PixelSize(48, 48)
        val pixels = IntArray(square.width * square.height) { 0xFF336699.toInt() }
        val frame = SrgbPixels(square, pixels).toLinearFrame()
        val out = PhotoRetouchRenderer(PhotoRetouch(), square, PhotoCropShape.Circle)
            .process(frame).toSrgbPixels().copyPixels()
        assertEquals(0, out[0] ushr 24, "corner is transparent")
        assertEquals(0, out[out.size - 1] ushr 24, "far corner is transparent")
        val centre = out[24 * square.width + 24]
        assertEquals(0xFF336699.toInt(), centre, "centre is untouched")
    }

    @Test
    fun aBandKeepsTheShapeInAbsoluteCoordinates() = runTest {
        // A banded export renders rows 24..47 of a 48x48 circle: its last row
        // is the frame's bottom edge, whose corners must clear too.
        val full = PixelSize(48, 48)
        val band = PixelSize(48, 24)
        val frame = SrgbPixels(band, IntArray(band.width * band.height) { -1 }).toLinearFrame()
        val out = PhotoRetouchRenderer(PhotoRetouch(), full, PhotoCropShape.Circle)
            .process(frame, originY = 24).toSrgbPixels().copyPixels()
        assertEquals(0, out[out.size - 1] ushr 24)
        assertEquals(0xFF, out[0 * band.width + 24] ushr 24, "the band's top centre is inside")
    }

    @Test
    fun rowSpanStrokeCoverageMatchesMeasuringEveryBoxPixel() {
        val full = PixelSize(320, 240)
        val renderer = PhotoRetouchRenderer(PhotoRetouch(), full)
        fun line(vararg xy: Float) =
            xy.toList().chunked(2) { NormalizedPoint(it[0], it[1]) }.toPersistentList()
        val strokes = listOf(
            scribble(1, PhotoMarkupType.Mosaic, 100f),
            scribble(2, PhotoMarkupType.Pen, 37f),
            scribble(3, PhotoMarkupType.Blur, 3f),
            scribble(4, PhotoMarkupType.Pen, 1f),
            PhotoMarkupStroke(PhotoMarkupType.Mosaic, line(0.4f, 0.6f), 100f),
            // A repeated point leaves a zero-length segment mid-stroke.
            PhotoMarkupStroke(PhotoMarkupType.Pen, line(0f, 0.5f, 1f, 0.5f, 1f, 0.5f, 1f, 0f), 60f),
            PhotoMarkupStroke(PhotoMarkupType.Pen, line(0.1f, 0f, 0.1f, 1f, 0.9f, 0.13f), 80f)
        )
        data class Zone(val x: Int, val y: Int, val width: Int, val height: Int, val rows: IntRange)
        val zones = listOf(
            Zone(0, 0, 320, 240, 0..239),
            Zone(0, 50, 320, 100, 20..47),
            Zone(40, 30, 200, 120, 0..119)
        )
        for (stroke in strokes) {
            for (zone in zones) {
                val expected = boxCoverage(stroke, full, zone.width, zone.height, zone.x, zone.y, zone.rows)
                val coverage = FloatArray(zone.width * zone.height)
                renderer.rasterizeStroke(stroke, coverage, zone.width, zone.x, zone.y, zone.rows)
                assertContentEquals(expected, coverage, "${stroke.type} size ${stroke.size} in $zone")
            }
        }
    }

    @Test
    fun keptRowBandsWithCachedMosaicCellsMatchTheFullFrame() = runTest {
        val size = PixelSize(400, 300)
        val frame = texture(size)
        val retouch = PhotoRetouch(
            tone = PhotoColourTone(skin = 0.3f),
            effects = PhotoEffects(edges = 0.4f),
            markup = PhotoMarkup(
                persistentListOf(
                    scribble(5, PhotoMarkupType.Mosaic, 100f, strength = 100f),
                    scribble(6, PhotoMarkupType.Pen, 40f),
                    scribble(7, PhotoMarkupType.Mosaic, 60f, strength = 40f),
                    scribble(8, PhotoMarkupType.Blur, 50f, strength = 30f),
                    scribble(9, PhotoMarkupType.Highlighter, 70f)
                ),
                persistentListOf(PhotoMarkupText(1L, "Band", 0.5f, 0.45f, -1, 0.2f, 20f))
            )
        )
        val full = PhotoRetouchRenderer(retouch, size).process(frame).toSrgbPixels().copyPixels()
        assertContentEquals(full, renderInBands(retouch, size, frame, rows = 4).pixels)
    }

    @Test
    fun aMosaicWidensOneBandPerCellRow() = runTest {
        val size = PixelSize(400, 300)
        val frame = texture(size)
        val stroke = PhotoMarkupStroke(
            PhotoMarkupType.Mosaic,
            persistentListOf(NormalizedPoint(0.5f, 0f), NormalizedPoint(0.5f, 1f)),
            size = 100f,
            strength = 100f
        )
        val retouch = PhotoRetouch(markup = PhotoMarkup(persistentListOf(stroke)))
        val block = PhotoMarkupMetrics.mosaicBlock(stroke.strength, size)
        val banded = renderInBands(retouch, size, frame, rows = 4)
        val full = PhotoRetouchRenderer(retouch, size).process(frame).toSrgbPixels().copyPixels()
        assertContentEquals(full, banded.pixels)
        // Each cell row widens the one band that first reaches it; the rest read only their rows.
        val cellRows = (size.height + block - 1) / block
        assertTrue(banded.widenedBands <= cellRows, "${banded.widenedBands} bands widened")
        val renderer = PhotoRetouchRenderer(retouch, size)
        val symmetricRows = (0 until size.height step 4).sumOf { y ->
            val halo = renderer.halo(y, 4)
            minOf(size.height, y + 4 + halo) - maxOf(0, y - halo)
        }
        assertTrue(
            banded.readRows * 3 < symmetricRows,
            "read ${banded.readRows} rows, a symmetric halo reads $symmetricRows"
        )
    }

    @Test
    fun bandsThatKeepTheirMosaicCellRowsMatchTheFullFrame() = runTest {
        val size = PixelSize(400, 300)
        val frame = texture(size)
        val retouch = PhotoRetouch(
            tone = PhotoColourTone(skin = 0.3f),
            effects = PhotoEffects(edges = 0.4f),
            markup = PhotoMarkup(
                persistentListOf(
                    scribble(5, PhotoMarkupType.Mosaic, 100f, strength = 100f),
                    scribble(6, PhotoMarkupType.Pen, 40f),
                    scribble(7, PhotoMarkupType.Mosaic, 60f, strength = 40f),
                    scribble(8, PhotoMarkupType.Blur, 50f, strength = 30f),
                    scribble(9, PhotoMarkupType.Highlighter, 70f)
                ),
                persistentListOf(PhotoMarkupText(1L, "Band", 0.5f, 0.45f, -1, 0.2f, 20f))
            )
        )
        val full = PhotoRetouchRenderer(retouch, size).process(frame).toSrgbPixels().copyPixels()
        for (rows in intArrayOf(1, 4, 7, 64)) {
            val banded = renderInBands(retouch, size, frame, rows, keepMosaicRows = true)
            assertContentEquals(full, banded.pixels, "bands of $rows rows")
        }
    }

    @Test
    fun aBandKeepsTheMosaicCellRowItReadsInsteadOfReadingItAgain() = runTest {
        val size = PixelSize(400, 300)
        val frame = texture(size)
        val stroke = PhotoMarkupStroke(
            PhotoMarkupType.Mosaic,
            persistentListOf(NormalizedPoint(0.5f, 0f), NormalizedPoint(0.5f, 1f)),
            size = 100f,
            strength = 100f
        )
        val retouch = PhotoRetouch(markup = PhotoMarkup(persistentListOf(stroke)))
        val block = PhotoMarkupMetrics.mosaicBlock(stroke.strength, size)
        val renderer = PhotoRetouchRenderer(retouch, size)
        // The first band runs to the end of the first cell row, never past the block.
        assertEquals(block, renderer.bandRows(0, 4))
        assertEquals(RetouchHalo(0, 0), renderer.bandHalo(0, block))
        val banded = renderInBands(retouch, size, frame, rows = 4, keepMosaicRows = true)
        val full = PhotoRetouchRenderer(retouch, size).process(frame).toSrgbPixels().copyPixels()
        assertContentEquals(full, banded.pixels)
        // Every source row is read once: no band reads a margin a later band renders again.
        assertEquals(size.height, banded.readRows)
    }

    @Test
    fun theArgbResultIsTheRetouchedFrameEncoded() = runTest {
        val size = PixelSize(400, 300)
        val frame = texture(size)
        val retouch = PhotoRetouch(
            tone = PhotoColourTone(skin = 0.3f, hue = 0.2f),
            effects = PhotoEffects(edges = 0.4f, posterize = 0.3f),
            markup = PhotoMarkup(
                persistentListOf(
                    scribble(5, PhotoMarkupType.Mosaic, 100f, strength = 100f),
                    scribble(8, PhotoMarkupType.Blur, 50f, strength = 30f),
                    scribble(9, PhotoMarkupType.Highlighter, 70f)
                )
            )
        )
        val expected = PhotoRetouchRenderer(retouch, size).process(frame).toSrgbPixels().copyPixels()
        val renderer = PhotoRetouchRenderer(retouch, size)
        assertTrue(renderer.hasArgbResult)
        assertContentEquals(expected, renderer.processArgb(frame))
        assertTrue(!PhotoRetouchRenderer(retouch, size, PhotoCropShape.Circle).hasArgbResult)
        assertTrue(PhotoRetouchRenderer(PhotoRetouch(), size).isIdentity)
    }

    /** A busy pattern, so neighbouring Mosaic cells average to different colours. */
    private suspend fun texture(of: PixelSize): LinearRgbaFrame {
        val pixels = IntArray(of.width * of.height) { index ->
            val x = index % of.width
            val y = index / of.width
            (0xFF shl 24) or (((x * 7 + y * 3) % 256) shl 16) or
                (((x * y) % 256) shl 8) or ((x + y * 5) % 256)
        }
        return SrgbPixels(of, pixels).toLinearFrame()
    }

    /** A finger-drawn scribble: hundreds of short steps, as the editor records them. */
    private fun scribble(
        seed: Int,
        type: PhotoMarkupType,
        size: Float,
        strength: Float = 70f
    ): PhotoMarkupStroke {
        val random = Random(seed)
        var x = random.nextFloat()
        var y = random.nextFloat()
        val points = List(300) {
            x = (x + (random.nextFloat() - .5f) * .03f).coerceIn(0f, 1f)
            y = (y + (random.nextFloat() - .5f) * .03f).coerceIn(0f, 1f)
            NormalizedPoint(x, y)
        }
        return PhotoMarkupStroke(type, points.toPersistentList(), size, strength)
    }

    /** The raster the row spans replaced: every pixel of every segment's box measured. */
    private fun boxCoverage(
        stroke: PhotoMarkupStroke,
        full: PixelSize,
        width: Int,
        height: Int,
        originX: Int,
        originY: Int,
        rows: IntRange
    ): FloatArray {
        val coverage = FloatArray(width * height)
        val radius = PhotoMarkupMetrics.strokeWidth(stroke.size, full) / 2.0
        var previous = stroke.points[0]
        for (point in stroke.points) {
            val ax = previous.x.toDouble() * full.width - originX
            val ay = previous.y.toDouble() * full.height - originY
            val bx = point.x.toDouble() * full.width - originX
            val by = point.y.toDouble() * full.height - originY
            previous = point
            val reach = radius + 1.0
            val left = floor(min(ax, bx) - reach).toInt().coerceAtLeast(0)
            val right = ceil(max(ax, bx) + reach).toInt().coerceAtMost(width - 1)
            val top = floor(min(ay, by) - reach).toInt().coerceAtLeast(rows.first)
            val bottom = ceil(max(ay, by) + reach).toInt().coerceAtMost(rows.last)
            val abx = bx - ax
            val aby = by - ay
            val lengthSquared = abx * abx + aby * aby
            for (py in top..bottom) {
                for (px in left..right) {
                    val t = if (lengthSquared == 0.0) {
                        0.0
                    } else {
                        (((px + .5 - ax) * abx + (py + .5 - ay) * aby) / lengthSquared)
                            .coerceIn(0.0, 1.0)
                    }
                    val distance = hypot(px + .5 - (ax + t * abx), py + .5 - (ay + t * aby))
                    val value = (radius - distance + .5).coerceIn(0.0, 1.0).toFloat()
                    if (value > coverage[py * width + px]) coverage[py * width + px] = value
                }
            }
        }
        return coverage
    }

    private class BandedRender(val pixels: IntArray, val widenedBands: Int, val readRows: Int)

    /**
     * Renders [frame] in bands the way the exporter does: band halos and kept
     * rows, and with [keepMosaicRows] the exporter's own band lengths.
     */
    private suspend fun renderInBands(
        retouch: PhotoRetouch,
        size: PixelSize,
        frame: LinearRgbaFrame,
        rows: Int,
        keepMosaicRows: Boolean = false
    ): BandedRender {
        val renderer = PhotoRetouchRenderer(retouch, size)
        val source = frame.copyPixels()
        val out = IntArray(size.width * size.height)
        var widened = 0
        var read = 0
        var y = 0
        while (y < size.height) {
            val bandRows = minOf(rows, size.height - y).let {
                if (keepMosaicRows) renderer.bandRows(y, it) else it
            }
            val halo = renderer.bandHalo(y, bandRows)
            if (halo != RetouchHalo(0, 0)) widened++
            val top = maxOf(0, y - halo.above)
            val bottom = minOf(size.height, y + bandRows + halo.below)
            read += bottom - top
            val band = LinearRgbaFrame(
                PixelSize(size.width, bottom - top),
                source.copyOfRange(top * size.width * 4, bottom * size.width * 4)
            )
            renderer.process(band, originY = top, keep = y until y + bandRows)
                .toSrgbPixels().copyPixels()
                .copyInto(out, y * size.width, (y - top) * size.width, (y - top + bandRows) * size.width)
            y += bandRows
        }
        return BandedRender(out, widened, read)
    }
}
