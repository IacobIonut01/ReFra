package com.dot.gallery.editor.render.photo

import com.dot.gallery.editor.core.model.PixelRect
import com.dot.gallery.editor.render.SrgbPixels

/**
 * A decoded photo source. Implementations hold whatever platform handle they
 * need (region decoder, image reader) until [close].
 *
 * [readRegion] returns the **raw** stored pixels — un-oriented, full
 * resolution — so callers apply orientation themselves through
 * [com.dot.gallery.editor.core.model.PhotoMapping]. [readPreview] returns a
 * cheap, already-upright image no larger than `maxEdge` on each axis with
 * aspect ratio preserved.
 */
interface PhotoRaster : AutoCloseable {

    val info: PhotoInfo

    suspend fun readRegion(rect: PixelRect): SrgbPixels

    suspend fun readPreview(maxEdge: Int): SrgbPixels

    /**
     * Decodes the raw [rect] once and keeps it for repeated reads of smaller
     * rectangles inside it, until the window is closed. A region decoder that
     * has to scan the file from its start for every call then pays that scan
     * once per window instead of once per read. The default keeps the
     * [readRegion] pixels on the heap.
     */
    suspend fun decodeWindow(rect: PixelRect): PhotoRasterWindow =
        HeapRasterWindow(rect, readRegion(rect))

    override fun close()
}

/**
 * Raw pixels decoded once by [PhotoRaster.decodeWindow]. Reads may run
 * concurrently from several threads; [close] runs after the last read.
 */
interface PhotoRasterWindow : AutoCloseable {

    /** The raw rectangle the window holds. */
    val rect: PixelRect

    /**
     * Copies the raw [region], which must lie inside [rect], into [target]
     * starting at [offset], [stride] pixels per row.
     */
    fun read(region: PixelRect, target: IntArray, offset: Int, stride: Int)

    override fun close()
}

/** A window over pixels already held on the heap. */
private class HeapRasterWindow(
    override val rect: PixelRect,
    private val pixels: SrgbPixels
) : PhotoRasterWindow {

    init {
        require(pixels.size.width == rect.width && pixels.size.height == rect.height) {
            "raster returned ${pixels.size.width}x${pixels.size.height} " +
                "for requested ${rect.width}x${rect.height}"
        }
    }

    override fun read(region: PixelRect, target: IntArray, offset: Int, stride: Int) {
        require(
            region.left >= rect.left && region.top >= rect.top &&
                region.rightExclusive <= rect.rightExclusive &&
                region.bottomExclusive <= rect.bottomExclusive
        ) { "region $region outside window $rect" }
        for (row in 0 until region.height) {
            pixels.copyRowInto(
                (region.top - rect.top + row) * rect.width + region.left - rect.left,
                region.width, target, offset + row * stride
            )
        }
    }

    override fun close() = Unit
}
