package com.dot.gallery.core.decoder.glide

/**
 * Single camera-RAW MIME rule shared by [com.dot.gallery.domain.util.isRaw], Glide and Sketch:
 * `image/x-*` / `image/vnd.*` minus the MIMEs another decoder owns or that Android decodes natively
 * (PSD, BMP variants, WBMP, ICO, JPEG XR, JXL, TIFF). Add a non-RAW type to [NOT_RAW] rather than
 * special-casing it at a call site.
 */
object RawMime {
    private val NOT_RAW = setOf(
        "image/vnd.adobe.photoshop",
        "image/x-photoshop",
        "image/x-ms-bmp",
        "image/x-bmp",
        "image/x-windows-bmp",
        "image/vnd.wap.wbmp",
        "image/x-icon",
        "image/vnd.microsoft.icon",
        "image/vnd.ms-photo",
        "image/x-jxl",
        "image/x-tiff",
    )

    fun isCameraRaw(mime: String?): Boolean {
        if (mime.isNullOrEmpty()) return false
        val m = mime.lowercase().substringBefore(';').trim()
        if (m in NOT_RAW) return false
        return m.startsWith("image/x-") || m.startsWith("image/vnd.")
    }
}
