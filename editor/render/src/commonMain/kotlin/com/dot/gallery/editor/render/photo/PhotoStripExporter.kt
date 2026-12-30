package com.dot.gallery.editor.render.photo

import com.dot.gallery.editor.core.graph.EffectParameters
import com.dot.gallery.editor.core.model.PhotoDocument
import com.dot.gallery.editor.core.model.PhotoImageLayer
import com.dot.gallery.editor.core.model.PhotoLayerMapping
import com.dot.gallery.editor.core.model.PhotoMapping
import com.dot.gallery.editor.core.model.PhotoWarpMapping
import com.dot.gallery.editor.core.model.PixelRect
import com.dot.gallery.editor.core.model.PixelSize
import com.dot.gallery.editor.render.BasicColorEffect
import com.dot.gallery.editor.render.FrameEffect
import com.dot.gallery.editor.render.LinearRgbaFrame
import com.dot.gallery.editor.render.SrgbPixels
import com.dot.gallery.editor.render.compositeLayerPixel
import com.dot.gallery.editor.render.photoMaskAlpha
import com.dot.gallery.editor.render.processPhotoFinishing
import com.dot.gallery.editor.render.PhotoRetouchRenderer
import com.dot.gallery.editor.render.processPhotoSpatial
import com.dot.gallery.editor.render.decodeSrgbPixel
import com.dot.gallery.editor.render.decodeSrgbPixels
import com.dot.gallery.editor.render.encodeSrgbPixels
import com.dot.gallery.editor.render.forEachRowChunk
import com.dot.gallery.editor.render.processPhotoFinishingParallel
import com.dot.gallery.editor.render.toLinearFrame
import com.dot.gallery.editor.render.toSrgbPixels
import kotlin.coroutines.coroutineContext
import kotlin.math.floor
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Streaming full-resolution exporter. Output rows are produced in
 * horizontal bands of at most [BAND_PIXEL_BUDGET] pixels (or
 * [MAX_BAND_ROWS] rows); the whole original image is never held in
 * memory. A band that has to read a whole Mosaic cell row anyway keeps
 * those rows instead of leaving them to the next bands.
 *
 * The rigid path decodes the source in windows of many bands' rows
 * ([sourceWindowPixels]), the next windows while the current one
 * renders. Every per-pixel stage splits a band's rows over the default
 * dispatcher, and finished bands go to the sink from their own coroutine
 * while the next band renders, so the sink still receives every row once
 * and in order.
 *
 * Every band starts as a bounded linear RGBA buffer the base recipe
 * fills — a neutral warp keeps the rigid path (rectangular
 * [PhotoMapping.sourceBounds] reads, one nearest source pixel per output
 * pixel), an active warp fills it tile by tile through
 * [PhotoWarpMapping] with the colour stage applied to each raw region.
 * Visible image layers then composite into the same band bottom to top:
 * each output tile is inverse-mapped through [PhotoLayerMapping], only
 * the smallest raw rectangle covering the valid bilinear neighbours is
 * read (recursively split until it fits [SOURCE_TILE_PIXEL_BUDGET]),
 * sampled without the base colour stage, masked, and blended by the
 * shared [compositeLayerPixel] equation. A non-neutral spatial stage
 * (details, lens blur) fills each band expanded by the recipe's halo
 * and crops back to the band rows, so neighbourhood reads stay exact;
 * the finishing stage (white balance, curves, vignette, grain) then
 * runs per band in absolute output coordinates so strip boundaries
 * cannot change a pixel. The band is encoded once.
 *
 * [layerRasters] is keyed by `layer.source.id`; a missing or mismatched
 * raster fails before any output is written, and invisible layers are
 * never read at all. With no visible layers behaviour is identical to
 * the base-only pipeline.
 *
 * The sink is sized for [PhotoMapping.outputSize] by the caller; the
 * caller also owns the raster and sink lifecycles, and deletes any
 * truncated output if this suspends out with cancellation or failure —
 * [ScanlineSink.finish] runs only after every row has been written.
 */
class PhotoStripExporter(
    private val effect: FrameEffect = BasicColorEffect(),
    /**
     * Raw pixels the rigid path decodes at once, so a region decoder that
     * scans its file from the start for every call does so once per window
     * of output rows rather than once per band.
     */
    private val sourceWindowPixels: Int = DEFAULT_SOURCE_WINDOW_PIXELS
) {

    init {
        require(sourceWindowPixels > 0) { "sourceWindowPixels must be positive" }
    }

    suspend fun export(
        raster: PhotoRaster,
        document: PhotoDocument,
        sink: ScanlineSink,
        layerRasters: Map<String, PhotoRaster> = emptyMap(),
        onProgress: (Float) -> Unit
    ) {
        require(raster.info.reference == document.source.reference) {
            "raster '${raster.info.reference}' does not match " +
                "document source '${document.source.reference}'"
        }
        val rawSize = raster.info.rawSize
        require(rawSize.width <= MAX_DIMENSION && rawSize.height <= MAX_DIMENSION &&
            rawSize.pixelCount <= MAX_PIXELS) {
            "source ${rawSize.width}x${rawSize.height} exceeds export limits " +
                "(${MAX_DIMENSION} max dimension, $MAX_PIXELS max pixels)"
        }
        val mapping = PhotoMapping(rawSize, raster.info.orientation, document.geometry)
        val outWidth = mapping.outputSize.width
        val outHeight = mapping.outputSize.height
        require(outWidth <= MAX_DIMENSION && outHeight <= MAX_DIMENSION) {
            "output ${outWidth}x$outHeight exceeds max dimension $MAX_DIMENSION"
        }

        // Fail fast — a missing or mismatched layer source must never
        // produce a partially written output.
        val layerInputs = layerInputs(document, mapping.outputSize, layerRasters)

        val warpMapping = if (document.geometry.warp.isNeutral) {
            null
        } else {
            PhotoWarpMapping(rawSize, raster.info.orientation, document.geometry)
        }
        val bandRows = min(MAX_BAND_ROWS, maxOf(1, BAND_PIXEL_BUDGET / outWidth))
        coroutineScope {
            // The rigid path reads whole windows of output rows; the next
            // windows decode while the current one renders.
            val windows = if (warpMapping == null) {
                SourceWindows(
                    raster, mapping, maxOf(bandRows, sourceWindowPixels / outWidth), this
                )
            } else {
                null
            }
            try {
                val band = BandRenderer(
                    raster, document, mapping.outputSize, warpMapping, windows, layerInputs,
                    PhotoRetouchRenderer(
                        document.retouch, mapping.outputSize, document.geometry.shape
                    )
                )
                // Encoding overlaps rendering: finished bands queue for the
                // sink, which still receives every row once and in order.
                val finished = Channel<IntArray>(BANDS_IN_FLIGHT)
                val writer = async(Dispatchers.Default) {
                    writeBands(finished, sink, outWidth, band.spareRows)
                }
                try {
                    var y = 0
                    while (y < outHeight) {
                        val rows = band.retouch.bandRows(y, min(bandRows, outHeight - y))
                        finished.send(band.render(y, rows))
                        y += rows
                        onProgress(y.toFloat() / outHeight)
                    }
                } finally {
                    finished.close()
                }
                writer.await()
            } finally {
                windows?.close()
            }
        }
        sink.finish()
    }

    /** Writes each finished band's rows to [sink] in order, then offers the buffer back. */
    private suspend fun writeBands(
        finished: ReceiveChannel<IntArray>,
        sink: ScanlineSink,
        width: Int,
        spares: Channel<IntArray>
    ) {
        try {
            for (rows in finished) {
                var offset = 0
                while (offset < rows.size) {
                    coroutineContext.ensureActive()
                    sink.writeRow(rows, offset)
                    offset += width
                }
                spares.trySend(rows)
            }
        } catch (failure: Throwable) {
            // Stop the renderer too: a sink that failed must not get more rows.
            finished.cancel(CancellationException("the export sink failed", failure))
            throw failure
        }
    }

    /**
     * Renders one band of output rows for [export] through every stage and
     * returns its packed sRGB rows. Bands must come in order, because the
     * retouch stage caches Mosaic cells across them.
     */
    private inner class BandRenderer(
        private val raster: PhotoRaster,
        private val document: PhotoDocument,
        private val fullOutput: PixelSize,
        private val warpMapping: PhotoWarpMapping?,
        private val windows: SourceWindows?,
        private val layerInputs: Map<PhotoImageLayer, LayerInput>,
        val retouch: PhotoRetouchRenderer
    ) {
        private val color = EffectParameters.Color(document.adjustments)
        private val colourNeutral = document.adjustments.let {
            it.exposureStops == 0f && it.isToneNeutral() && it.contrast == 1f &&
                it.saturation == 1f
        }

        /**
         * Colour buffers per chunk, reused from band to band: one for a full
         * step of rows and one for a chunk's shorter last step.
         */
        private val colourInputs = arrayOfNulls<FloatArray>(COLOUR_CHUNKS * 2)
        private val colourOutputs = arrayOfNulls<FloatArray>(COLOUR_CHUNKS * 2)

        /** The last band's buffers, for the next band of the same size. */
        private var spareBand: FloatArray? = null
        private var spareFinish: FloatArray? = null

        /** Encoded bands the sink has written, back for reuse. */
        val spareRows = Channel<IntArray>(BANDS_IN_FLIGHT + 2)

        /**
         * Fills [band] with the colour stage over the source rows [rigid] has
         * read, in row chunks on the default dispatcher, a few rows at a time
         * so the buffers stay small. The colour effect is a per-pixel kernel,
         * so any split gives exactly the whole-band result. Each step is
         * checked against the frame invariant as it lands.
         */
        private suspend fun decodeAndColour(rigid: SourceWindows, band: FloatArray, rows: Int) {
            val width = rigid.width
            val stepRows = maxOf(1, COLOUR_STEP_PIXELS / width)
            val chunks = min(rows, COLOUR_CHUNKS)
            coroutineScope {
                for (chunk in 0 until chunks) {
                    launch(Dispatchers.Default) {
                        val last = rows * (chunk + 1) / chunks
                        var row = rows * chunk / chunks
                        while (row < last) {
                            val end = min(last, row + stepRows)
                            val offset = row * width * COMPONENTS_PER_PIXEL
                            val count = (end - row) * width * COMPONENTS_PER_PIXEL
                            if (colourNeutral) {
                                // A neutral color.basic keeps every bit of its input.
                                rigid.decode(row, end, band, offset)
                            } else {
                                val slot = chunk * 2 + if (end - row == stepRows) 0 else 1
                                val input = colourInputs[slot]?.takeIf { it.size == count }
                                    ?: FloatArray(count).also { colourInputs[slot] = it }
                                val output = colourOutputs[slot]?.takeIf { it.size == count }
                                    ?: FloatArray(count).also { colourOutputs[slot] = it }
                                rigid.decode(row, end, input, 0)
                                effect.renderInto(input, output, PixelSize(width, end - row), color)
                                output.copyInto(band, offset)
                            }
                            LinearRgbaFrame.validateComponents(band, offset, offset + count)
                            row = end
                        }
                    }
                }
            }
        }

        // The spatial stage reads a neighbourhood around every output
        // row, so a non-neutral recipe fills and composites each band
        // expanded by the recipe's halo, clipped to the output.
        private val spatialHalo = document.spatial.requiredHalo

        suspend fun render(y: Int, rows: Int): IntArray {
            val outWidth = fullOutput.width
            val outHeight = fullOutput.height
            val retouchHalo = retouch.bandHalo(y, rows)
            val expandedTop = maxOf(0, y - retouchHalo.above - spatialHalo)
            val expandedRows =
                min(outHeight, y + rows + retouchHalo.below + spatialHalo) - expandedTop
            val size = PixelSize(outWidth, expandedRows)
            val rigid = windows
            val components = outWidth * expandedRows * COMPONENTS_PER_PIXEL
            // The rigid fill writes every component, so it can take the last
            // band's buffer; the warped fill leaves unmapped pixels at zero.
            val band = spareBand?.takeIf { rigid != null && it.size == components }
                ?.also { spareBand = null }
                ?: FloatArray(components)
            if (rigid != null) {
                rigid.read(expandedTop, expandedRows)
                decodeAndColour(rigid, band, expandedRows)
            } else {
                fillWarpedBand(
                    raster, checkNotNull(warpMapping), color, raster.info.rawSize,
                    band, outWidth, expandedTop, expandedRows
                )
            }
            for ((layer, input) in layerInputs) {
                coroutineContext.ensureActive()
                fillLayerBand(layer, input, band, outWidth, expandedTop, expandedRows)
            }
            // The rigid fill checked every component as it wrote them; layers
            // composite afterwards, so their band is checked whole.
            var stage = if (rigid != null && layerInputs.isEmpty()) {
                LinearRgbaFrame.fromValidated(size, band)
            } else {
                LinearRgbaFrame.fromOwned(size, band)
            }
            // The spatial stage sees the expanded band in absolute
            // output coordinates — the focus mask stays continuous and
            // neighbourhood reads hit real halo pixels instead of
            // clamping, identical to a full-frame render. Only the
            // band's own rows continue downstream.
            if (!document.spatial.isNeutral) {
                stage = processPhotoSpatial(stage, document.spatial, expandedTop, fullOutput)
            }
            // Retouch reads its own margin around the band, so finishing
            // runs over that margin too; only the band's rows are written.
            val retouchTop = maxOf(0, y - retouchHalo.above)
            val retouchRows = min(outHeight, y + rows + retouchHalo.below) - retouchTop
            stage = cropRows(stage, top = retouchTop - expandedTop, rows = retouchRows)
            // The finishing stage sees the band in absolute output
            // coordinates — vignette and grain stay continuous across
            // band boundaries, identical to a full-frame render.
            var finishTarget: FloatArray? = null
            if (!document.finishing.isNeutral) {
                val target = spareFinish?.takeIf { it.size == stage.componentCount }
                    ?.also { spareFinish = null }
                    ?: FloatArray(stage.componentCount)
                stage = processPhotoFinishingParallel(
                    stage, document.finishing,
                    originY = retouchTop,
                    fullSize = fullOutput,
                    out = target
                )
                finishTarget = target
            }
            val keep = y until y + rows
            val first = y - retouchTop
            val encoded = when {
                retouch.isIdentity -> encodeRows(stage, first, rows, spareRows)
                retouch.hasArgbResult -> sliceRows(
                    retouch.processArgb(stage, originY = retouchTop, keep = keep),
                    outWidth, first, rows
                )
                else -> encodeRows(
                    retouch.process(stage, originY = retouchTop, keep = keep),
                    first, rows, spareRows
                )
            }
            // Nothing holds the band's frames past this point.
            if (rigid != null) spareBand = band
            if (finishTarget != null) spareFinish = finishTarget
            return encoded
        }
    }

    /**
     * Rows `first until first + rows` of [frame] as packed sRGB ARGB, in a
     * buffer from [spares] when one of the right size is waiting there.
     */
    private suspend fun encodeRows(
        frame: LinearRgbaFrame,
        first: Int,
        rows: Int,
        spares: ReceiveChannel<IntArray>
    ): IntArray {
        val width = frame.size.width
        val source = frame.readOnlyStorage
        val out = spares.tryReceive().getOrNull()?.takeIf { it.size == width * rows }
            ?: IntArray(width * rows)
        forEachRowChunk(rows) { from, to ->
            for (row in from until to) {
                coroutineContext.ensureActive()
                encodeSrgbPixels(
                    source, out, (first + row) * width, (first + row + 1) * width, row * width
                )
            }
        }
        return out
    }

    private fun sliceRows(pixels: IntArray, width: Int, first: Int, rows: Int): IntArray =
        if (first == 0 && rows * width == pixels.size) {
            pixels
        } else {
            pixels.copyOfRange(first * width, (first + rows) * width)
        }

    /**
     * Renders an output-space zone through the same stages as export. Bands
     * bound working memory; two-dimensional halos keep tile edges invisible.
     * Sampling selects export pixels on the zone's own sample grid.
     */
    suspend fun renderRegion(
        raster: PhotoRaster,
        document: PhotoDocument,
        region: PixelRect,
        sampleSize: Int = 1,
        layerRasters: Map<String, PhotoRaster> = emptyMap()
    ): SrgbPixels {
        require(sampleSize > 0)
        require(raster.info.reference == document.source.reference)
        val rawSize = raster.info.rawSize
        val mapping = PhotoMapping(rawSize, raster.info.orientation, document.geometry)
        val fullSize = mapping.outputSize
        require(region.isInside(fullSize))
        val layers = layerInputs(document, fullSize, layerRasters)
        val warp = if (document.geometry.warp.isNeutral) null else
            PhotoWarpMapping(rawSize, raster.info.orientation, document.geometry)
        val color = EffectParameters.Color(document.adjustments)
        val width = (region.width - 1) / sampleSize + 1
        val height = (region.height - 1) / sampleSize + 1
        require(width.toLong() * height <= PhotoRegionLimits.MAX_DECODED_PIXELS) {
            "decoded zone ${width}x$height exceeds the output pixel budget"
        }
        val output = IntArray(width * height)
        val retouch = PhotoRetouchRenderer(document.retouch, fullSize, document.geometry.shape)
        val retouchHalo = retouch.halo(region.top, region.height)
        val halo = document.spatial.requiredHalo + retouchHalo
        val left = maxOf(0, region.left - halo)
        val right = min(fullSize.width, region.rightExclusive + halo)
        val bandWidth = right - left
        val bandRows = min(MAX_BAND_ROWS, maxOf(1, BAND_PIXEL_BUDGET / bandWidth))
        var y = region.top
        while (y < region.bottomExclusive) {
            coroutineContext.ensureActive()
            val rows = min(bandRows, region.bottomExclusive - y)
            val top = maxOf(0, y - halo)
            val bottom = min(fullSize.height, y + rows + halo)
            val band = FloatArray(bandWidth * (bottom - top) * COMPONENTS_PER_PIXEL)
            if (warp == null) {
                fillRigidBand(raster, mapping, color, band, bandWidth, top, bottom - top, left)
            } else {
                fillWarpedBand(raster, warp, color, rawSize, band, bandWidth, top, bottom - top, left)
            }
            for ((layer, input) in layers) {
                fillLayerBand(layer, input, band, bandWidth, top, bottom - top, left)
            }
            val spatial = processPhotoSpatial(
                LinearRgbaFrame.fromOwned(PixelSize(bandWidth, bottom - top), band),
                document.spatial, top, fullSize, originX = left
            )
            val retouchTop = maxOf(0, y - retouchHalo)
            val retouchRows = min(fullSize.height, y + rows + retouchHalo) - retouchTop
            val stage = cropRows(spatial, retouchTop - top, retouchRows)
            val finished = cropRows(
                retouch.process(
                    processPhotoFinishing(
                        stage, document.finishing, retouchTop, fullSize, originX = left
                    ),
                    originY = retouchTop, originX = left, keep = y until y + rows
                ),
                y - retouchTop, rows
            ).toSrgbPixels()
            for (row in 0 until rows) {
                val relativeY = y + row - region.top
                if (relativeY % sampleSize != 0) continue
                for (x in 0 until width) {
                    output[relativeY / sampleSize * width + x] =
                        finished.component(row * bandWidth + region.left - left + x * sampleSize)
                }
            }
            y += rows
        }
        return SrgbPixels.fromOwned(PixelSize(width, height), output)
    }

    /**
     * Extracts [rows] rows starting at [top] from [frame] into a new
     * frame — the band's own slice out of its halo-expanded spatial
     * result.
     */
    private fun cropRows(
        frame: LinearRgbaFrame,
        top: Int,
        rows: Int
    ): LinearRgbaFrame {
        val width = frame.size.width
        require(top >= 0 && top + rows <= frame.size.height) {
            "crop $top + $rows exceeds frame height ${frame.size.height}"
        }
        if (top == 0 && rows == frame.size.height) return frame
        val out = FloatArray(width * rows * COMPONENTS_PER_PIXEL)
        val rowBytes = width * COMPONENTS_PER_PIXEL
        frame.readOnlyStorage.copyInto(
            out, destinationOffset = 0,
            startIndex = top * rowBytes,
            endIndex = (top + rows) * rowBytes
        )
        return LinearRgbaFrame.fromOwned(PixelSize(width, rows), out)
    }

    /** One visible layer's raster plus its placement mapping on the canvas. */
    private class LayerInput(
        val raster: PhotoRaster,
        val mapping: PhotoLayerMapping
    )

    private fun layerInputs(
        document: PhotoDocument,
        outputSize: PixelSize,
        rasters: Map<String, PhotoRaster>
    ): Map<PhotoImageLayer, LayerInput> = document.layers.filter { it.visible }.associateWith { layer ->
        val raster = rasters[layer.source.id] ?: throw IllegalStateException(
            "no raster for layer source '${layer.source.id}'"
        )
        require(raster.info.reference == layer.source.reference)
        require(raster.info.uprightSize == layer.source.size)
        LayerInput(
            raster,
            PhotoLayerMapping(raster.info.rawSize, raster.info.orientation, outputSize, layer.transform)
        )
    }

    /**
     * The rigid base path: rectangular reads, nearest sampling and the
     * colour stage over the band — byte-exact with the pre-layer pipeline.
     */
    private suspend fun fillRigidBand(
        raster: PhotoRaster,
        mapping: PhotoMapping,
        color: EffectParameters.Color,
        band: FloatArray,
        bandWidth: Int,
        bandTop: Int,
        rows: Int,
        bandLeft: Int = 0
    ) {
        val bounds = mapping.sourceBounds(PixelRect(bandLeft, bandTop, bandWidth, rows))
        val region = raster.readRegion(bounds)
        require(
            region.size.width == bounds.width && region.size.height == bounds.height
        ) {
            "raster returned ${region.size.width}x${region.size.height} " +
                "for requested ${bounds.width}x${bounds.height}"
        }
        val argb = IntArray(bandWidth * rows)
        for (by in 0 until rows) {
            coroutineContext.ensureActive()
            for (x in 0 until bandWidth) {
                val packed = mapping.sourcePointPacked(bandLeft + x, bandTop + by)
                val sx = (packed shr 32).toInt() - bounds.left
                val sy = packed.toInt() - bounds.top
                argb[by * bandWidth + x] = region.component(sy * bounds.width + sx)
            }
        }
        val rendered = effect.render(
            listOf(
                SrgbPixels.fromOwned(PixelSize(bandWidth, rows), argb).toLinearFrame()
            ),
            color
        )
        rendered.readOnlyStorage.copyInto(band)
    }

    /**
     * The warped base path: bounded source regions, colour-adjusted then
     * bilinear-sampled into the band through the continuous mapping.
     */
    private suspend fun fillWarpedBand(
        raster: PhotoRaster,
        mapping: PhotoWarpMapping,
        color: EffectParameters.Color,
        rawSize: PixelSize,
        band: FloatArray,
        bandWidth: Int,
        bandTop: Int,
        rows: Int,
        bandLeft: Int = 0
    ) {
        var tileY = 0
        while (tileY < rows) {
            val tileH = min(MAX_TILE_ROWS, rows - tileY)
            var tileX = 0
            while (tileX < bandWidth) {
                val tileW = min(MAX_TILE_COLS, bandWidth - tileX)
                fillTile(
                    raster, mapping, color, rawSize,
                    band, bandWidth, bandTop,
                    tileLeft = bandLeft + tileX, tileTop = bandTop + tileY,
                    tileW = tileW, tileH = tileH, bandLeft = bandLeft
                )
                tileX += tileW
            }
            tileY += tileH
        }
    }

    /**
     * Maps one output tile through [mapping], reads the smallest raw
     * rectangle covering every valid bilinear neighbour, colour-adjusts it
     * and fills the tile's slice of [band]. When the required rectangle
     * exceeds [SOURCE_TILE_PIXEL_BUDGET] the tile halves along its longer
     * output dimension and recurses — a 1x1 tile needs at most four
     * neighbours, so splitting always terminates inside the budget.
     */
    private suspend fun fillTile(
        raster: PhotoRaster,
        mapping: PhotoWarpMapping,
        color: EffectParameters.Color,
        rawSize: PixelSize,
        band: FloatArray,
        bandWidth: Int,
        bandTop: Int,
        tileLeft: Int,
        tileTop: Int,
        tileW: Int,
        tileH: Int,
        bandLeft: Int = 0
    ) {
        val count = tileW * tileH
        val sourceX = DoubleArray(count)
        val sourceY = DoubleArray(count)
        var anyValid = false
        var minX = rawSize.width
        var minY = rawSize.height
        var maxX = -1
        var maxY = -1
        for (dy in 0 until tileH) {
            coroutineContext.ensureActive()
            for (dx in 0 until tileW) {
                val index = dy * tileW + dx
                val point = mapping.sourcePoint(
                    (tileLeft + dx).toDouble(), (tileTop + dy).toDouble()
                )
                if (point == null) {
                    sourceX[index] = Double.NaN
                } else {
                    sourceX[index] = point.x
                    sourceY[index] = point.y
                    val fx = floor(point.x).toInt()
                    val fy = floor(point.y).toInt()
                    // Both bilinear neighbours bound the read; neighbours
                    // outside the source are transparent and need no pixels.
                    minX = min(minX, fx.coerceAtLeast(0))
                    maxX = maxOf(maxX, (fx + 1).coerceAtMost(rawSize.width - 1))
                    minY = min(minY, fy.coerceAtLeast(0))
                    maxY = maxOf(maxY, (fy + 1).coerceAtMost(rawSize.height - 1))
                    anyValid = true
                }
            }
        }
        if (!anyValid) return
        val bounds = PixelRect(minX, minY, maxX - minX + 1, maxY - minY + 1)
        if (bounds.width.toLong() * bounds.height > SOURCE_TILE_PIXEL_BUDGET) {
            check(tileW > 1 || tileH > 1) {
                "indivisible tile exceeded the source budget: $bounds"
            }
            if (tileW >= tileH) {
                val half = tileW / 2
                fillTile(raster, mapping, color, rawSize, band, bandWidth,
                    bandTop, tileLeft, tileTop, half, tileH, bandLeft)
                fillTile(raster, mapping, color, rawSize, band, bandWidth,
                    bandTop, tileLeft + half, tileTop, tileW - half, tileH, bandLeft)
            } else {
                val half = tileH / 2
                fillTile(raster, mapping, color, rawSize, band, bandWidth,
                    bandTop, tileLeft, tileTop, tileW, half, bandLeft)
                fillTile(raster, mapping, color, rawSize, band, bandWidth,
                    bandTop, tileLeft, tileTop + half, tileW, tileH - half, bandLeft)
            }
            return
        }
        val region = raster.readRegion(bounds)
        require(
            region.size.width == bounds.width && region.size.height == bounds.height
        ) {
            "raster returned ${region.size.width}x${region.size.height} " +
                "for requested ${bounds.width}x${bounds.height}"
        }
        val linear = effect.render(
            listOf(region.toLinearFrame()), color
        )
        for (dy in 0 until tileH) {
            coroutineContext.ensureActive()
            for (dx in 0 until tileW) {
                val index = dy * tileW + dx
                val px = sourceX[index]
                if (px.isNaN()) continue
                val py = sourceY[index]
                val x0 = floor(px).toInt()
                val y0 = floor(py).toInt()
                val tx = (px - x0).toFloat()
                val ty = (py - y0).toFloat()
                val dst =
                    ((tileTop + dy - bandTop) * bandWidth + tileLeft - bandLeft + dx) *
                        COMPONENTS_PER_PIXEL
                for (c in 0 until COMPONENTS_PER_PIXEL) {
                    val topLeft = sample(linear, bounds, rawSize, x0, y0, c)
                    val topRight = sample(linear, bounds, rawSize, x0 + 1, y0, c)
                    val bottomLeft = sample(linear, bounds, rawSize, x0, y0 + 1, c)
                    val bottomRight = sample(linear, bounds, rawSize, x0 + 1, y0 + 1, c)
                    val top = topLeft + (topRight - topLeft) * tx
                    val bottom = bottomLeft + (bottomRight - bottomLeft) * tx
                    band[dst + c] = top + (bottom - top) * ty
                }
            }
        }
    }

    /**
     * Composites one layer into the band, tile by tile: placement mapping
     * into raw layer coordinates, bounded region reads converted to
     * linear (no base colour stage), bilinear sampling, the layer mask
     * multiplying sampled alpha, then [compositeLayerPixel].
     */
    private suspend fun fillLayerBand(
        layer: PhotoImageLayer,
        input: LayerInput,
        band: FloatArray,
        bandWidth: Int,
        bandTop: Int,
        rows: Int,
        bandLeft: Int = 0
    ) {
        var tileY = 0
        while (tileY < rows) {
            val tileH = min(MAX_TILE_ROWS, rows - tileY)
            var tileX = 0
            while (tileX < bandWidth) {
                val tileW = min(MAX_TILE_COLS, bandWidth - tileX)
                fillLayerTile(
                    layer, input,
                    band, bandWidth, bandTop,
                    tileLeft = bandLeft + tileX, tileTop = bandTop + tileY,
                    tileW = tileW, tileH = tileH, bandLeft = bandLeft
                )
                tileX += tileW
            }
            tileY += tileH
        }
    }

    /**
     * Fills one layer tile: maps output points through the layer's
     * placement, reads only the raw rectangle covering every valid
     * bilinear neighbour (halving the longer output dimension while it
     * exceeds [SOURCE_TILE_PIXEL_BUDGET]) and blends each mapped sample
     * into the band. Rejected points and out-of-source neighbours stay
     * transparent.
     */
    private suspend fun fillLayerTile(
        layer: PhotoImageLayer,
        input: LayerInput,
        band: FloatArray,
        bandWidth: Int,
        bandTop: Int,
        tileLeft: Int,
        tileTop: Int,
        tileW: Int,
        tileH: Int,
        bandLeft: Int = 0
    ) {
        val rawSize = input.raster.info.rawSize
        val count = tileW * tileH
        val sourceX = DoubleArray(count)
        val sourceY = DoubleArray(count)
        val normX = DoubleArray(count)
        val normY = DoubleArray(count)
        var anyValid = false
        var minX = rawSize.width
        var minY = rawSize.height
        var maxX = -1
        var maxY = -1
        for (dy in 0 until tileH) {
            coroutineContext.ensureActive()
            for (dx in 0 until tileW) {
                val index = dy * tileW + dx
                val point = input.mapping.sourcePoint(
                    (tileLeft + dx).toDouble(), (tileTop + dy).toDouble()
                )
                if (point == null) {
                    sourceX[index] = Double.NaN
                } else {
                    sourceX[index] = point.raw.x
                    sourceY[index] = point.raw.y
                    normX[index] = point.normalizedX
                    normY[index] = point.normalizedY
                    val fx = floor(point.raw.x).toInt()
                    val fy = floor(point.raw.y).toInt()
                    minX = min(minX, fx.coerceAtLeast(0))
                    maxX = maxOf(maxX, (fx + 1).coerceAtMost(rawSize.width - 1))
                    minY = min(minY, fy.coerceAtLeast(0))
                    maxY = maxOf(maxY, (fy + 1).coerceAtMost(rawSize.height - 1))
                    anyValid = true
                }
            }
        }
        if (!anyValid) return
        val bounds = PixelRect(minX, minY, maxX - minX + 1, maxY - minY + 1)
        if (bounds.width.toLong() * bounds.height > SOURCE_TILE_PIXEL_BUDGET) {
            check(tileW > 1 || tileH > 1) {
                "indivisible layer tile exceeded the source budget: $bounds"
            }
            if (tileW >= tileH) {
                val half = tileW / 2
                fillLayerTile(layer, input, band, bandWidth, bandTop,
                    tileLeft, tileTop, half, tileH, bandLeft)
                fillLayerTile(layer, input, band, bandWidth, bandTop,
                    tileLeft + half, tileTop, tileW - half, tileH, bandLeft)
            } else {
                val half = tileH / 2
                fillLayerTile(layer, input, band, bandWidth, bandTop,
                    tileLeft, tileTop, tileW, half, bandLeft)
                fillLayerTile(layer, input, band, bandWidth, bandTop,
                    tileLeft, tileTop + half, tileW, tileH - half, bandLeft)
            }
            return
        }
        val region = input.raster.readRegion(bounds)
        require(
            region.size.width == bounds.width && region.size.height == bounds.height
        ) {
            "layer raster returned ${region.size.width}x${region.size.height} " +
                "for requested ${bounds.width}x${bounds.height}"
        }
        val linear = region.toLinearFrame()
        val upright = input.mapping.uprightSize
        for (dy in 0 until tileH) {
            coroutineContext.ensureActive()
            for (dx in 0 until tileW) {
                val index = dy * tileW + dx
                val px = sourceX[index]
                if (px.isNaN()) continue
                val py = sourceY[index]
                val x0 = floor(px).toInt()
                val y0 = floor(py).toInt()
                val tx = (px - x0).toFloat()
                val ty = (py - y0).toFloat()
                val dst =
                    ((tileTop + dy - bandTop) * bandWidth + tileLeft - bandLeft + dx) *
                        COMPONENTS_PER_PIXEL
                val alpha = bilinear(linear, bounds, rawSize, x0, y0, tx, ty, ALPHA_OFFSET)
                val maskAlpha = photoMaskAlpha(
                    layer.mask, normX[index], normY[index], upright
                )
                compositeLayerPixel(
                    band, dst,
                    bilinear(linear, bounds, rawSize, x0, y0, tx, ty, 0),
                    bilinear(linear, bounds, rawSize, x0, y0, tx, ty, 1),
                    bilinear(linear, bounds, rawSize, x0, y0, tx, ty, 2),
                    alpha * maskAlpha,
                    layer.blendMode, layer.opacity, layer.clipToBelow
                )
            }
        }
    }

    /** Bilinear blend of one component at raw coordinate `(x0 + tx, y0 + ty)`. */
    private fun bilinear(
        linear: LinearRgbaFrame,
        bounds: PixelRect,
        rawSize: PixelSize,
        x0: Int,
        y0: Int,
        tx: Float,
        ty: Float,
        c: Int
    ): Float {
        val topLeft = sample(linear, bounds, rawSize, x0, y0, c)
        val topRight = sample(linear, bounds, rawSize, x0 + 1, y0, c)
        val bottomLeft = sample(linear, bounds, rawSize, x0, y0 + 1, c)
        val bottomRight = sample(linear, bounds, rawSize, x0 + 1, y0 + 1, c)
        val top = topLeft + (topRight - topLeft) * tx
        val bottom = bottomLeft + (bottomRight - bottomLeft) * tx
        return top + (bottom - top) * ty
    }

    /** One component of the colour-adjusted region at raw coordinate (x, y). */
    private fun sample(
        linear: LinearRgbaFrame,
        bounds: PixelRect,
        rawSize: PixelSize,
        x: Int,
        y: Int,
        c: Int
    ): Float =
        if (x in 0 until rawSize.width && y in 0 until rawSize.height) {
            linear.component(
                ((y - bounds.top) * bounds.width + (x - bounds.left)) *
                    COMPONENTS_PER_PIXEL + c
            )
        } else {
            0f
        }

    private companion object {
        /** 16 MiB of decoded ARGB, a few hundred full-width rows of a camera photo. */
        const val DEFAULT_SOURCE_WINDOW_PIXELS = 4 * 1024 * 1024

        /** Finished bands waiting for the sink while the next one renders. */
        const val BANDS_IN_FLIGHT = 2

        /**
         * Row chunks the colour stage splits a band into: more than the cores
         * of a phone, so its fast cores pick up the slow ones' share.
         */
        const val COLOUR_CHUNKS = 16

        /** About half a megabyte of floats per colour buffer. */
        const val COLOUR_STEP_PIXELS = 32_768
        const val MAX_DIMENSION = 65_535
        const val MAX_PIXELS = 200_000_000L
        const val BAND_PIXEL_BUDGET = 262_144
        const val MAX_BAND_ROWS = 128
        const val SOURCE_TILE_PIXEL_BUDGET = 262_144L
        const val MAX_TILE_COLS = 256
        const val MAX_TILE_ROWS = 32
        const val COMPONENTS_PER_PIXEL = 4
        const val ALPHA_OFFSET = 3
    }
}

/**
 * Raw source pixels for the rigid export path, decoded once per window of
 * [windowRows] full-width output rows. A region decoder that has to scan its
 * file from the start for every call (JPEG entropy data, PNG's deflate
 * stream) then does so once per window rather than once per band, and the
 * windows after the one in use decode on [scope] while bands render. A
 * window is closed once bands have moved below it.
 */
private class SourceWindows(
    private val raster: PhotoRaster,
    private val mapping: PhotoMapping,
    private val windowRows: Int,
    private val scope: CoroutineScope
) : AutoCloseable {

    val width = mapping.outputSize.width
    private val height = mapping.outputSize.height
    private val windowCount = (height + windowRows - 1) / windowRows
    private val windows = HashMap<Int, Deferred<PhotoRasterWindow>>()

    /**
     * Whether output rows are raw rows in the same order and direction: no
     * EXIF turn or mirror, quarter turn or flip. The mapping is affine, so
     * two steps decide it for the whole frame.
     */
    private val uprightRows: Boolean = run {
        val origin = mapping.sourcePointPacked(0, 0)
        val acrossOk = width == 1 || mapping.sourcePointPacked(1, 0) == origin + (1L shl 32)
        val downOk = height == 1 || mapping.sourcePointPacked(0, 1) == origin + 1L
        acrossOk && downOk
    }

    /** Raw x and y step per output pixel along a row. */
    private val stepX: Int
    private val stepY: Int

    init {
        if (width > 1) {
            val a = mapping.sourcePointPacked(0, 0)
            val b = mapping.sourcePointPacked(1, 0)
            stepX = (b shr 32).toInt() - (a shr 32).toInt()
            stepY = b.toInt() - a.toInt()
        } else {
            stepX = 0
            stepY = 0
        }
    }

    /** The band [read] last fetched: its first output row and its source pixels. */
    private var top = 0
    private var argb = IntArray(0)
    private val pieces = ArrayList<Piece>()

    /**
     * When output rows run down raw columns (a turned photo), windows cut the
     * raw frame into column strips. A JPEG region decode upsamples the chroma
     * of its first and last columns without their neighbours, so each such
     * window reaches [ACROSS_MARGIN] raw columns past its strip on both sides
     * and only its inside is read: every pixel then decodes as it does in the
     * whole image, whatever the window size.
     */
    private val acrossMargin = if (width > 1 && stepX == 0) ACROSS_MARGIN else 0

    private fun window(index: Int): Deferred<PhotoRasterWindow> = windows.getOrPut(index) {
        val top = index * windowRows
        val strip = mapping.sourceBounds(
            PixelRect(0, top, width, min(windowRows, height - top))
        )
        val left = maxOf(0, strip.left - acrossMargin)
        val right = min(mapping.rawSize.width, strip.rightExclusive + acrossMargin)
        val rect = PixelRect(left, strip.top, right - left, strip.height)
        scope.async { raster.decodeWindow(rect) }
    }

    /**
     * Fetches the raw pixels of output rows `top until top + rows` from their
     * windows for [decode], closes the windows above them and starts decoding
     * the next ones.
     */
    suspend fun read(top: Int, rows: Int) {
        val first = top / windowRows
        val last = (top + rows - 1) / windowRows
        val finished = windows.keys.filter { it < first }
        for (index in finished) windows.remove(index)?.let(::release)
        this.top = top
        pieces.clear()
        if (uprightRows && argb.size != rows * width) argb = IntArray(rows * width)
        // Start this band's windows and the next ones before waiting on any.
        for (index in first..min(last + WINDOWS_AHEAD, windowCount - 1)) window(index)
        for (index in first..last) {
            val source = window(index).await()
            val from = maxOf(top, index * windowRows)
            val to = min(top + rows, (index + 1) * windowRows)
            val bounds = mapping.sourceBounds(PixelRect(0, from, width, to - from))
            if (uprightRows) {
                source.read(bounds, argb, (from - top) * width, width)
            } else {
                val region = IntArray(bounds.width * bounds.height)
                source.read(bounds, region, 0, bounds.width)
                pieces += Piece(from, to, bounds, region)
            }
        }
    }

    /**
     * Decodes rows `from until to` of the band [read] fetched, counted from
     * its first row, into linear RGBA at [target] component [offset]: every
     * output pixel takes its one raw pixel, decoded from sRGB exactly as
     * [toLinearFrame] does. Safe to call for disjoint rows at once.
     */
    suspend fun decode(from: Int, to: Int, target: FloatArray, offset: Int) {
        if (uprightRows) {
            coroutineContext.ensureActive()
            decodeSrgbPixels(argb, target, from * width, to * width, offset)
            return
        }
        for (row in from until to) {
            coroutineContext.ensureActive()
            val y = top + row
            val piece = pieces.first { y >= it.from && y < it.to }
            gatherRow(piece, y, target, offset + (row - from) * width * COMPONENTS)
        }
    }

    /** One output row of a turned or mirrored mapping, raw pixel by raw pixel. */
    private fun gatherRow(piece: Piece, y: Int, target: FloatArray, offset: Int) {
        val bounds = piece.bounds
        val start = mapping.sourcePointPacked(0, y)
        var index = (start.toInt() - bounds.top) * bounds.width +
            (start shr 32).toInt() - bounds.left
        val step = stepY * bounds.width + stepX
        var out = offset
        for (x in 0 until width) {
            decodeSrgbPixel(piece.region[index], target, out)
            index += step
            out += COMPONENTS
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun release(window: Deferred<PhotoRasterWindow>) {
        if (!window.isCompleted) {
            window.cancel()
        } else if (window.getCompletionExceptionOrNull() == null) {
            window.getCompleted().close()
        }
    }

    override fun close() {
        for (window in windows.values) release(window)
        windows.clear()
    }

    /** Output rows `from until to` and the raw [region] they read. */
    private class Piece(val from: Int, val to: Int, val bounds: PixelRect, val region: IntArray)

    private companion object {
        const val COMPONENTS = 4

        /** Windows decoding ahead of the bands, in parallel if the raster can. */
        const val WINDOWS_AHEAD = 2

        /** Two 16-pixel JPEG blocks: further than any chroma upsampling reaches. */
        const val ACROSS_MARGIN = 32
    }
}
