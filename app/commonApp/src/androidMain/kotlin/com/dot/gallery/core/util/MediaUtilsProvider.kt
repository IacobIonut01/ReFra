package com.dot.gallery.core.util

import com.dot.gallery.core.presentation.components.LocalFloatingProgressRegistry
import com.dot.gallery.core.presentation.components.LocalMediaRotationTracker
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import com.dot.gallery.core.Settings
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toDrawable
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.gif.GifDrawable
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.bumptech.glide.signature.ObjectKey
import com.dot.gallery.core.LocalEventHandler
import com.dot.gallery.core.LocalMediaDistributor
import com.dot.gallery.core.LocalMediaHandler
import com.dot.gallery.core.LocalMediaSelector
import com.dot.gallery.core.MediaDistributor
import com.dot.gallery.core.MediaHandler
import com.dot.gallery.core.MediaSelector
import com.dot.gallery.core.image.thumbnail.RefinedThumbnailKey
import com.dot.gallery.core.image.thumbnail.RefinedThumbnailLoadTracker
import com.dot.gallery.core.image.thumbnail.ThumbnailTelemetry
import com.dot.gallery.core.decoder.glide.MediaStoreThumbnailModelLoader
import com.dot.gallery.core.image.thumbnail.MotionThumbnailBridge
import com.dot.gallery.core.image.thumbnail.motionThumbnailBridge
import com.dot.gallery.core.image.thumbnail.refinedThumbnailSignature
import com.dot.gallery.core.image.thumbnail.shouldUseMotionThumbnail
import com.github.panpf.sketch.request.Depth
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import com.github.panpf.sketch.AsyncImage
import com.github.panpf.sketch.request.ComposableImageRequest
import com.github.panpf.sketch.request.ImageRequest
import com.github.panpf.sketch.request.ImageResult
import com.github.panpf.sketch.request.Listener
import com.github.panpf.sketch.request.disallowAnimatedImage
import com.github.panpf.sketch.sketch
import com.github.panpf.sketch.state.IntColorDrawableStateImage
import com.dot.gallery.domain.util.getUri
import com.dot.gallery.core.presentation.components.LocalMediaPrefetcher
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.presentation.components.MediaImageRenderer
import com.dot.gallery.domain.util.EventHandler
import com.dot.gallery.domain.model.Album
import com.dot.gallery.domain.model.Media
import com.dot.gallery.core.image.thumbnail.LocalThumbnailMotion
import com.dot.gallery.domain.util.isGif
import com.dot.gallery.core.presentation.components.MediaPrefetcher
import com.dot.gallery.feature.viewer.LocalViewerRuntime
import com.dot.gallery.feature.viewer.components.media.mediaPreviewOptions
import com.dot.gallery.injection.ComponentOwner




/**
 * Formats that are expensive to decode at full size. Their refined grid request bridges only from
 * an already-cached motion bitmap, so a cell never decodes the file twice just to fill the gap.
 */
private val HEAVY_CODEC_EXTENSIONS = listOf(
    ".heic", ".heif", ".avif", ".avis", ".jxl", ".tiff", ".tif", ".psd", ".jp2", ".j2k"
)

/**
 * Pixel bound for the cheap MOTION tier loaded during a fling. Small enough to
 * decode quickly (and to be served by the platform MediaStore thumbnail fast path) yet crisp
 * enough to avoid obvious blur on dense grids. Reused as the REFINED request's placeholder.
 */
private const val THUMBNAIL_MOTION_PX = 256
private val refinedThumbnailLoadTracker = SynchronizedRefinedThumbnailLoadTracker(capacity = 2_048)

/**
 * Base of every grid thumbnail request. [glideCachedThumbnail] rebuilds it for the cached-only peek,
 * so the cache keys must stay identical to the grid's.
 */
internal fun RequestBuilder<Drawable>.gridBase(): RequestBuilder<Drawable> =
    centerCrop().diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)

/**
 * The cheap MOTION-tier request layered on [gridBase]. The cached-only peek rebuilds it, so the
 * cache keys must stay identical to the grid's.
 */
internal fun RequestBuilder<Drawable>.motionTier(signature: String?): RequestBuilder<Drawable> {
    val motion = override(THUMBNAIL_MOTION_PX)
        .set(MediaStoreThumbnailModelLoader.ThumbnailOptions.ALLOW_UPSCALE, true)
    return if (signature != null) motion.signature(ObjectKey(signature)) else motion
}

/**
 * Glide Compose delivers [RequestListener] callbacks on its decode threads while composition
 * reads on the main thread, and [RefinedThumbnailLoadTracker]'s LRU map is not thread-safe, so
 * every access is serialised here.
 */
internal class SynchronizedRefinedThumbnailLoadTracker(capacity: Int) {
    private val tracker = RefinedThumbnailLoadTracker(capacity)

    @Synchronized
    fun hasLoaded(key: RefinedThumbnailKey): Boolean = tracker.hasLoaded(key)

    @Synchronized
    fun markLoaded(key: RefinedThumbnailKey) = tracker.markLoaded(key)
}

private fun refinedThumbnailListener(onLoaded: () -> Unit) = object : RequestListener<Drawable> {
    override fun onLoadFailed(
        e: GlideException?,
        model: Any?,
        target: Target<Drawable>,
        isFirstResource: Boolean
    ): Boolean = false

    override fun onResourceReady(
        resource: Drawable,
        model: Any?,
        target: Target<Drawable>?,
        dataSource: DataSource,
        isFirstResource: Boolean
    ): Boolean {
        onLoaded()
        return false
    }
}

private fun refinedThumbnailSketchListener(onLoaded: () -> Unit) = object : Listener {
    override fun onSuccess(request: ImageRequest, result: ImageResult.Success) {
        onLoaded()
    }
}

/**
 * Default [MediaImageRenderer] that uses GlideImage with full caching,
 * thumbnail generation, GIF animation, and cache-invalidation signatures.
 *
 * The timeline keeps Glide: its thumbnail pipeline (MediaStore fast path, persistent
 * heavy-format store, encrypted/vault decoders) is the fastest cold-scroll path.
 *
 * GIF thumbnail animation is controlled by the [Settings.Misc.rememberAllowGifAnimation]
 * preference. The [signature] parameter (typically the Media or Album object) is used both
 * for Glide cache invalidation and for GIF filename detection via `toString()`.
 */
@OptIn(ExperimentalGlideComposeApi::class)
val GlideMediaImageRenderer = object : MediaImageRenderer {
    @Composable
    override fun RenderImage(
        modifier: Modifier,
        model: Any?,
        contentScale: ContentScale,
        contentDescription: String?,
        signature: Any?
    ) {
        val allowGifAnimation by Settings.Misc.rememberAllowGifAnimation()
        // scroll-aware tier. Completed refined loads never downgrade during motion.
        val isMoving = LocalThumbnailMotion.current?.value == true
        val signatureStr = signature?.toString() ?: ""
        val thumbnailKey = remember(model, signatureStr) {
            RefinedThumbnailKey(model = model, signature = signatureStr)
        }
        val hasLoadedRefined = remember(thumbnailKey) {
            mutableStateOf(refinedThumbnailLoadTracker.hasLoaded(thumbnailKey))
        }
        val refinedLoadListener = remember(thumbnailKey) {
            refinedThumbnailListener {
                refinedThumbnailLoadTracker.markLoaded(thumbnailKey)
                hasLoadedRefined.value = true
            }
        }
        val useMotionThumbnail = shouldUseMotionThumbnail(isMoving, hasLoadedRefined.value)
        // Animated formats stay static during motion; they may animate only once the list is idle.
        val isGif = allowGifAnimation && !isMoving && signatureStr.contains(".gif", ignoreCase = true)
        val isAnimatable = allowGifAnimation && !isMoving && (
            signatureStr.contains(".avif", ignoreCase = true) ||
            signatureStr.contains(".apng", ignoreCase = true)
        )
        // Expensive codecs bridge the idle refined pass only from a cached motion bitmap.
        val isHeavyCodec = HEAVY_CODEC_EXTENSIONS.any { signatureStr.contains(it, ignoreCase = true) }
        val tier = if (useMotionThumbnail) "MOTION" else "REFINED"
        GlideImage(
            modifier = modifier,
            model = model,
            contentDescription = contentDescription,
            contentScale = contentScale,
            loading = placeholder(0x4D444444.toDrawable()),
            failure = placeholder(0x33444444.toDrawable()),
            requestBuilderTransform = {
                // AUTOMATIC, not ALL — ALL also source-caches the fetched InputStream for
                // LOCAL fetchers, copying each multi-MB original into the bounded disk cache and
                // evicting the decoded thumbnails it just wrote. Remote models still cache source.
                val base = it.gridBase()
                // Cheap MOTION-tier sub-request: small, static, stable key. It is used both as the
                // standalone request during a fling and as the idle refined request's thumbnail
                // placeholder, so the same bitmap is decoded once and reused (no flicker/re-decode).
                // The platform thumbnail may be stretched here: speed matters more than sharpness
                // mid-fling, and the refined request replaces it once the grid settles.
                val motion = base.clone().motionTier(signature?.toString())

                var request = if (useMotionThumbnail) {
                    // Moving and not yet refined: load only the cheap tier.
                    motion
                } else {
                    var refined = base
                    if (signature != null) {
                        refined = refined.signature(ObjectKey(refinedThumbnailSignature(signatureStr)))
                    }
                    refined = refined.addListener(refinedLoadListener)
                    // Keep the motion bitmap on screen while the refined image loads; without a
                    // thumbnail Glide clears the cell to its placeholder and it flashes (#1385).
                    // Heavy codecs only reuse a cached motion bitmap, never decode one to bridge.
                    val bridge = when (motionThumbnailBridge(isHeavyCodec)) {
                        MotionThumbnailBridge.DECODE -> motion
                        MotionThumbnailBridge.CACHED_ONLY -> motion.clone().onlyRetrieveFromCache(true)
                    }
                    refined.thumbnail(bridge)
                }
                // attach the bounded telemetry listener (staging/debug only;
                // null in release so this is a no-op there).
                ThumbnailTelemetry.listener(surface = "grid", tier = tier)?.let {
                    request = request.addListener(it)
                }
                if (isGif) {
                    request = request.decode(GifDrawable::class.java)
                } else if (isAnimatable) {
                    request = request.decode(Drawable::class.java)
                }
                request
            }
        )
    }

    @Composable
    override fun RenderCachedImage(modifier: Modifier, model: Any?, signature: Any?) {
        val context = LocalContext.current
        val requestManager = remember(context) { Glide.with(context) }
        Box(modifier.glideCachedThumbnail(requestManager, model, signature?.toString()))
    }
}

/**
 * Sketch 4 port of the grid renderer — same MOTION/REFINED tiers, telemetry and
 * signature-keyed invalidation as [GlideMediaImageRenderer]. Available as an alternative
 * for experiments; the timeline defaults to Glide for its faster thumbnail pipeline.
 *
 * GIF thumbnail animation is controlled by the [Settings.Misc.rememberAllowGifAnimation]
 * preference. The [signature] parameter (typically the Media or Album object) rides as a
 * request extra so it joins the cache key the way Glide's `ObjectKey` signature did —
 * change the signature, get a fresh decode — and feeds GIF filename detection via `toString()`.
 */
val SketchMediaImageRenderer = object : MediaImageRenderer {
    @Composable
    override fun RenderImage(
        modifier: Modifier,
        model: Any?,
        contentScale: ContentScale,
        contentDescription: String?,
        signature: Any?
    ) {
        val context = LocalContext.current
        val allowGifAnimation by Settings.Misc.rememberAllowGifAnimation()
        // scroll-aware tier. Completed refined loads never downgrade during motion.
        val isMoving = LocalThumbnailMotion.current?.value == true
        val signatureStr = signature?.toString() ?: ""
        val thumbnailKey = remember(model, signatureStr) {
            RefinedThumbnailKey(model = model, signature = signatureStr)
        }
        val hasLoadedRefined = remember(thumbnailKey) {
            mutableStateOf(refinedThumbnailLoadTracker.hasLoaded(thumbnailKey))
        }
        val refinedLoadListener = remember(thumbnailKey) {
            refinedThumbnailSketchListener {
                refinedThumbnailLoadTracker.markLoaded(thumbnailKey)
                hasLoadedRefined.value = true
            }
        }
        val useMotionThumbnail = shouldUseMotionThumbnail(isMoving, hasLoadedRefined.value)
        // Animated formats stay static during motion; they may animate only once the list is idle.
        val animate = allowGifAnimation && !isMoving && (
            signatureStr.contains(".gif", ignoreCase = true) ||
            signatureStr.contains(".avif", ignoreCase = true) ||
            signatureStr.contains(".apng", ignoreCase = true)
        )
        // Expensive codecs bridge the idle refined pass only from a cached motion bitmap.
        val isHeavyCodec = HEAVY_CODEC_EXTENSIONS.any { signatureStr.contains(it, ignoreCase = true) }
        val tier = if (useMotionThumbnail) "MOTION" else "REFINED"
        AsyncImage(
            modifier = modifier,
            contentDescription = contentDescription,
            contentScale = contentScale,
            request = ComposableImageRequest(model?.toString()) {
                placeholder(IntColorDrawableStateImage(0x4D444444))
                error(IntColorDrawableStateImage(0x33444444))
                if (signature != null) {
                    setExtra(key = "thumbnailSignature", value = signatureStr)
                }
                if (!animate) disallowAnimatedImage(true)
                if (useMotionThumbnail) {
                    // Moving and not yet refined: load only the cheap tier (small, static,
                    // stable key — the same bitmap doubles as the refined request's thumbnail).
                    size(THUMBNAIL_MOTION_PX, THUMBNAIL_MOTION_PX)
                } else {
                    addListener(refinedLoadListener)
                    // Keep the motion bitmap on screen while the refined image loads (#1385).
                    // Heavy codecs only reuse a cached motion bitmap, never decode one to bridge.
                    val bridge = motionThumbnailBridge(isHeavyCodec)
                    thumbnail(
                        ImageRequest(context, model?.toString()) {
                            size(THUMBNAIL_MOTION_PX, THUMBNAIL_MOTION_PX)
                            if (signature != null) {
                                setExtra(key = "thumbnailSignature", value = signatureStr)
                            }
                            disallowAnimatedImage(true)
                            if (bridge == MotionThumbnailBridge.CACHED_ONLY) depth(Depth.MEMORY)
                        }
                    )
                }
                // attach the bounded telemetry listener (staging/debug only;
                // null in release so this is a no-op there).
                ThumbnailTelemetry.sketchListener(surface = "grid", tier = tier)?.let {
                    addListener(it)
                }
            }
        )
    }
}


/**
 * Sketch-backed [MediaPrefetcher]: warms the viewer's low-res preview cache before the viewer
 * opens. The request comes from the same builder the viewer uses ([mediaPreviewOptions]), so the
 * prefetched entry is a cache hit for the shared-element thumbnail *and* the blurred backdrop
 * that the viewer derives from it.
 */
private fun sketchMediaPrefetcher(context: Context) = MediaPrefetcher { media ->
    context.sketch.enqueue(
        ImageRequest(context, media.getUri().toString()) {
            mediaPreviewOptions(media)
        }
    )
}

@Composable
fun SetupMediaProviders(
    eventHandler: EventHandler,
    mediaDistributor: MediaDistributor,
    mediaHandler: MediaHandler,
    mediaSelector: MediaSelector,
    mediaImageRenderer: MediaImageRenderer = GlideMediaImageRenderer,
    content: @Composable () -> Unit
): Unit {
    val context = LocalContext.current
    val component = (context.applicationContext as ComponentOwner).component
    CompositionLocalProvider(
    LocalEventHandler provides eventHandler,
    LocalMediaDistributor provides mediaDistributor,
    LocalMediaHandler provides mediaHandler,
    LocalMediaSelector provides mediaSelector,
    LocalMediaImageRenderer provides mediaImageRenderer,
        LocalMediaPrefetcher provides sketchMediaPrefetcher(context),
        LocalViewerRuntime provides component,
        LocalFloatingProgressRegistry provides component.floatingProgressRegistry,
        LocalMediaRotationTracker provides component.mediaRotationTracker,
        content = content
    )
}
