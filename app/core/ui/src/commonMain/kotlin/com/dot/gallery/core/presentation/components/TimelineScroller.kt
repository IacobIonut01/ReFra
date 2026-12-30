package com.dot.gallery.core.presentation.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.presentation.util.LocalHazeState
import com.dot.gallery.core.presentation.util.hazeEffectScaled
import dev.chrisbanes.haze.blur.materials.HazeMaterials
import kotlin.math.roundToInt
import com.dot.gallery.core.ui.generated.resources.timeline_month_items
import com.dot.gallery.core.ui.generated.resources.timeline_summary_separator
import com.dot.gallery.domain.util.getUri
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.util.fastFilter
import androidx.compose.ui.zIndex
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.model.MediaItem
import com.dot.gallery.domain.model.MosaicDisplayItem
import com.dot.gallery.domain.model.TimelineDateSource
import com.dot.gallery.domain.model.timestampFor
import com.dot.gallery.core.util.rememberFeedbackManager
import com.dot.gallery.core.Constants.Animation.enterAnimation
import com.dot.gallery.core.Constants.Animation.exitAnimation
import com.dot.gallery.scrollbar.InternalLazyVerticalGridScrollbar
import com.dot.gallery.scrollbar.ScrollbarLayoutSide
import com.dot.gallery.domain.date.epochSecToLocalDate
import com.dot.gallery.domain.date.formatEpochSec
import com.dot.gallery.domain.date.todayLocalDate
import org.jetbrains.compose.resources.painterResource
import com.dot.gallery.scrollbar.ScrollbarSelectionActionable
import com.dot.gallery.scrollbar.ScrollbarSelectionMode
import com.dot.gallery.scrollbar.ScrollbarSettings
import com.dot.gallery.core.image.thumbnail.DEFAULT_IDLE_DEBOUNCE_MS
import com.dot.gallery.core.ui.generated.resources.Res
import com.dot.gallery.core.ui.generated.resources.ic_scroll_arrow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest



@Stable
class TimelineScrubState {
    /** True while the user holds the scroller handle. */
    var held by mutableStateOf(false)
        internal set
    /** True while a held handle keeps moving the grid; false once it rests for [DEFAULT_IDLE_DEBOUNCE_MS] or is released. */
    var moving by mutableStateOf(false)
        internal set
}

/**
 * The [TimelineScrubState] of the enclosing [TimelineScroller], or null outside one.
 * The scroller's jumps never keep [LazyGridState.isScrollInProgress] set, so grids read it
 * through [rememberGridInMotion] and cells draw only cached images through [rememberScrubImageGate].
 */
val LocalTimelineScrub = staticCompositionLocalOf<TimelineScrubState?> { null }

/**
 * The grid is moving — a scroll, a fling or a held scroller. Grids use it to skip
 * shared-element registration, item fade-outs and full-size thumbnails while moving.
 */
@Composable
fun rememberGridInMotion(state: LazyGridState): State<Boolean> {
    val scrub = LocalTimelineScrub.current
    return remember(state, scrub) {
        derivedStateOf { state.isScrollInProgress || scrub?.held == true }
    }
}

/**
 * Whether a grid cell should compose its image now. A cell first composed while the scroller is moving
 * draws only an already-cached image ([MediaImageRenderer.RenderCachedImage]) until the handle rests, so
 * cells that live for one scrub frame never start an image request; once shown, an image stays (no
 * flicker when the handle moves again).
 */
@Composable
fun rememberScrubImageGate(): Boolean {
    val scrub = LocalTimelineScrub.current
    val gate = remember(scrub) { ScrubImageGate(Snapshot.withoutReadObservation { scrub?.moving == true }) }
    val show = !gate.deferred || scrub?.moving != true   // only deferred cells read (and subscribe to) moving
    if (show) gate.deferred = false
    return show
}

private class ScrubImageGate(var deferred: Boolean)

/**
 * Builds month segments over an abstract list of grid entries, in the grid's own
 * item-index space. [leadingItemCount] accounts for any non-timeline items rendered
 * before the timeline entries (e.g. the `aboveGrid` "What's New" card), so the snap
 * indices and label lookups line up with [LazyGridState.firstVisibleItemIndex] and
 * [LazyGridState.scrollToItem].
 *
 * @param count number of timeline entries (excluding [leadingItemCount]).
 * @param isHeader whether the entry at the local index is a date/section header.
 * @param timestampSecAt representative timestamp (seconds) of a non-header entry.
 */
private inline fun buildMonthSegments(
    count: Int,
    leadingItemCount: Int,
    isHeader: (Int) -> Boolean,
    timestampSecAt: (Int) -> Long,
): MonthSegments {
    val starts = ArrayList<Int>()
    val labels = ArrayList<String>()
    val keys = ArrayList<Int>()
    var lastMonthKey = Int.MIN_VALUE
    var lastHeaderIndex = -1
    var prevWasHeader = false
    var lastStartLocal = -1
    for (i in 0 until count) {
        if (isHeader(i)) {
            // Anchor to the first header of a consecutive run, so a big month divider
            // (which precedes the day header) becomes the snap target rather than the day header.
            if (!prevWasHeader) lastHeaderIndex = i
            prevWasHeader = true
            continue
        }
        prevWasHeader = false
        val timestamp = timestampSecAt(i)
        val date = timestamp.epochSecToLocalDate()
        val key = date.year * 100 + date.monthNumber
        if (key != lastMonthKey) {
            lastMonthKey = key
            val label = "${timestamp.formatEpochSec("LLLL")} ${date.year}"
            // Anchor the segment to the header introducing the month when present,
            // so the label flips exactly as the month divider scrolls into view.
            val startLocal = if (lastHeaderIndex > lastStartLocal) lastHeaderIndex else i
            lastStartLocal = startLocal
            starts.add(startLocal + leadingItemCount)
            labels.add(label)
            keys.add(key)
        }
    }
    return MonthSegments(starts.toIntArray(), labels.toTypedArray(), keys.toIntArray())
}

/**
 * Month segments for a plain (1:1) grid whose items map directly to [mappedData].
 */
@Composable
fun <T : Media> rememberMonthSegments(
    mappedData: List<MediaItem<T>>,
    leadingItemCount: Int = 0,
    dateSource: TimelineDateSource = TimelineDateSource.CAPTURE_TIME,
): MonthSegments {
    return remember(mappedData, leadingItemCount, dateSource) {
        buildMonthSegments(
            count = mappedData.size,
            leadingItemCount = leadingItemCount,
            isHeader = { mappedData[it] is MediaItem.Header<*> },
            timestampSecAt = {
                (mappedData[it] as MediaItem.MediaViewItem<T>).media.timestampFor(dateSource)
            },
        )
    }
}

/**
 * Month segments for the mosaic grid, whose [androidx.compose.foundation.lazy.grid.LazyGridState]
 * indexes the *combined* mosaic tiles rather than [mappedData]. The segments must live in that
 * tile-index space, otherwise the indicator label and the visible content diverge (the tiles
 * collapse several media into one grid item, so the two index spaces have different scales).
 */
@Composable
fun <T : Media> rememberMosaicDisplayItems(
    mappedData: List<MediaItem<T>>,
    columns: Int,
    allowHeaders: Boolean,
): List<MosaicDisplayItem<T>> = remember(mappedData, allowHeaders, columns) {
    val items = if (allowHeaders) mappedData
    else mappedData.fastFilter { it is MediaItem.MediaViewItem<*> }
    buildMosaicDisplayItems(items, columns)
}

@Composable
fun <T : Media> rememberMosaicMonthSegments(
    mappedData: List<MediaItem<T>>,
    columns: Int,
    allowHeaders: Boolean,
    leadingItemCount: Int = 0,
    dateSource: TimelineDateSource = TimelineDateSource.CAPTURE_TIME,
): MonthSegments {
    val displayItems = rememberMosaicDisplayItems(mappedData, columns, allowHeaders)
    return remember(displayItems, leadingItemCount, dateSource) {
        buildMonthSegments(
            count = displayItems.size,
            leadingItemCount = leadingItemCount,
            isHeader = { displayItems[it] is MosaicDisplayItem.HeaderItem },
            timestampSecAt = { idx ->
                when (val item = displayItems[idx]) {
                    is MosaicDisplayItem.BigTileItem -> item.mediaItem.media.timestampFor(dateSource)
                    is MosaicDisplayItem.QuadTileItem -> item.mediaItems.first().media.timestampFor(dateSource)
                    is MosaicDisplayItem.PairTileItem -> item.mediaItems.first().media.timestampFor(dateSource)
                    is MosaicDisplayItem.SingleItem -> item.mediaItem.media.timestampFor(dateSource)
                    is MosaicDisplayItem.HeaderItem -> 0L
                }
            },
        )
    }
}

fun timelineScrollbarSettings(enabled: Boolean): ScrollbarSettings =
    ScrollbarSettings.Default.copy(
        enabled = enabled,
        side = ScrollbarLayoutSide.End,
        selectionMode = ScrollbarSelectionMode.Thumb,
        selectionActionable = ScrollbarSelectionActionable.WhenVisible,
        scrollbarPadding = 0.dp,
        // The handle is the thumb: it travels the whole track and the whole handle (at least
        // 48 dp each way) is the grab target.
        indicatorOffset = 48.dp,
        thumbThickness = 48.dp,
        thumbLength = ScrollerHandleHeight,
        thumbUnselectedColor = Color.Transparent,
        thumbSelectedColor = Color.Transparent,
        hideDelayMillis = 3_000,
        hideDisplacement = 48.dp
    )

/** The scroller handle's resting height, which is also the scrollbar thumb's length. */
private val ScrollerHandleHeight = 56.dp

@Composable
fun <T : Media> rememberScrollbarSettings(
    headers: List<MediaItem.Header<T>>,
): ScrollbarSettings {
    val enabled by remember(headers) { derivedStateOf { headers.size > 3 } }
    return remember(headers, enabled) { timelineScrollbarSettings(enabled) }
}

/** A [TimelineScrubState] owned by a page, shared by its scroller and the floating date label. */
@Composable
fun rememberTimelineScrubState(): TimelineScrubState = remember { TimelineScrubState() }

@Composable
fun <T : Media> TimelineScroller(
    state: LazyGridState,
    segments: MonthSegments,
    modifier: Modifier = Modifier,
    headers: List<MediaItem.Header<T>>,
    settings: ScrollbarSettings = rememberScrollbarSettings(headers),
    snapScrollOffset: Int = 0,
    scrubState: TimelineScrubState? = null,
    content: @Composable () -> Unit
) {
    val decorations = LocalTimelineDecorations.current
    val signals = decorations?.signals
    val pendingJump = signals?.pendingMonthJump
    LaunchedEffect(pendingJump, segments) {
        val key = pendingJump ?: return@LaunchedEffect
        if (segments.snapIndices.isEmpty()) return@LaunchedEffect
        segments.startOf(key)?.let { state.scrollToItem(it) }
        signals.pendingMonthJump = null
    }
    val scrub = scrubState ?: remember { TimelineScrubState() }
    if (!settings.enabled) content()
    else Box {
        CompositionLocalProvider(LocalTimelineScrub provides scrub) { content() }
        val feedbackManager = rememberFeedbackManager()
        DisposableEffect(scrub) {
            onDispose {
                scrub.held = false
                scrub.moving = false
            }
        }
        LaunchedEffect(state, scrub) {
            var lastIndex = -1
            snapshotFlow { if (scrub.held) state.firstVisibleItemIndex else -1 }.collectLatest { index ->
                when {
                    index < 0 -> { lastIndex = -1; scrub.moving = false }
                    lastIndex < 0 -> lastIndex = index          // the grab itself is not movement
                    index != lastIndex -> {
                        lastIndex = index
                        scrub.moving = true
                        delay(DEFAULT_IDLE_DEBOUNCE_MS)
                        scrub.moving = false
                    }
                }
            }
        }
        val yearStarts = remember(segments) { segments.yearStarts() }
        val yearStartIndices = remember(yearStarts) { yearStarts.mapTo(HashSet()) { it.second } }
        val yearFlags = remember(segments, yearStartIndices) {
            BooleanArray(segments.snapIndices.size) { segments.snapIndices[it] in yearStartIndices }
        }
        AnimatedVisibility(
            visible = scrub.held && segments.snapIndices.size > 1,
            modifier = Modifier.matchParentSize().then(modifier),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ScrollerYearRail(
                starts = segments.snapIndices,
                yearFlags = yearFlags,
                yearChips = if (yearStarts.size > 1) yearStarts else emptyList(),
                totalItems = { state.layoutInfo.totalItemsCount },
                currentSegment = { snapSegmentAtOrBelow(segments.snapIndices, state.firstVisibleItemIndex) },
            )
        }
        InternalLazyVerticalGridScrollbar(
            state = state,
            settings = settings,
            modifier = modifier,
            snapIndices = segments.snapIndices,
            snapScrollOffset = snapScrollOffset,
            onSnap = { index ->
                if (index in yearStartIndices) feedbackManager.tickStrong() else feedbackManager.tick()
            },
            indicatorContent = { index, isSelected ->
                LaunchedEffect(isSelected) {
                    scrub.held = isSelected
                }
                // Resolved via a precomputed binary-searchable segment table, so there is no
                // per-frame list walk or date formatting during fast scroll.
                val currentLabel = remember(index, segments) { segments.labelAt(index) }
                val month = remember(index, segments, decorations?.index) {
                    segments.keyAt(index)?.let { decorations?.index?.month(it) }
                }
                Row(
                    modifier = Modifier.zIndex(5f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AnimatedVisibility(
                        visible = !currentLabel.isNullOrEmpty() && isSelected,
                        enter = enterAnimation(250),
                        exit = exitAnimation(1000)
                    ) {
                        ScrubLabel(label = currentLabel.orEmpty(), month = month)
                    }
                    ScrollerHandle(held = isSelected)
                }
            }
        )
    }
}

/** The scroller's grip: a tonal half pill at rest, primary and larger while held. */
@Composable
private fun ScrollerHandle(held: Boolean) {
    val width by animateDpAsState(if (held) 48.dp else 40.dp, label = "scrollerHandleWidth")
    val height by animateDpAsState(if (held) 64.dp else ScrollerHandleHeight, label = "scrollerHandleHeight")
    val container by animateColorAsState(
        if (held) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        label = "scrollerHandleContainer",
    )
    val tint by animateColorAsState(
        if (held) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        label = "scrollerHandleTint",
    )
    Box(
        modifier = Modifier
            .size(width, height)
            .frostedScrollerChrome(
                shape = RoundedCornerShape(topStartPercent = 50, bottomStartPercent = 50),
                container = container,
                alpha = if (held) 0.95f else 0.8f,
            )
            .padding(start = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_scroll_arrow),
            contentDescription = null,
            tint = tint
        )
    }
}

/** "October 2026", with the month's highlight and item count when the timeline knows them. */
@Composable
private fun ScrubLabel(label: String, month: TimelineMonth?) {
    val hero = month?.highlights?.firstOrNull()
    Row(
        modifier = Modifier
            .frostedScrollerChrome(RoundedCornerShape(24.dp), MaterialTheme.colorScheme.primaryContainer)
            .padding(start = if (hero != null) 6.dp else 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp)
            .heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (hero != null) {
            LocalMediaImageRenderer.current.RenderImage(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                model = hero.getUri(),
                contentScale = ContentScale.Crop,
                contentDescription = null,
                signature = hero.thumbnailSignature(),
            )
        }
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
            )
            if (month != null) {
                val items = pluralStringResource(Res.plurals.timeline_month_items, month.itemCount, month.itemCount)
                val place = month.places.firstOrNull()?.city
                Text(
                    text = if (place != null) stringResource(Res.string.timeline_summary_separator, items, place) else items,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The track, month ticks and year chips shown while the handle is held. Every month start is a tick
 * (year starts longer, the month the handle points at in primary), and each year chip sits where its
 * first month starts. Positions are a share of the grid's items, which is how the handle maps a drag
 * to the grid.
 */
@Composable
private fun ScrollerYearRail(
    starts: IntArray,
    yearFlags: BooleanArray,
    yearChips: List<Pair<Int, Int>>,
    totalItems: () -> Int,
    currentSegment: () -> Int,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val chipHeight = 24.dp
        val available = maxHeight - chipHeight
        val density = LocalDensity.current
        val heightPx = with(density) { available.toPx() }
        val minGapPx = with(density) { 3.dp.toPx() }
        val chipHalfPx = with(density) { (chipHeight / 2).toPx() }
        val total = totalItems().coerceAtLeast(1)
        val ticks = remember(starts, yearFlags, total, heightPx, minGapPx) {
            scrollerTickOffsets(starts, yearFlags, total, heightPx, minGapPx)
        }
        val trackColor = MaterialTheme.colorScheme.outlineVariant
        val primaryColor = MaterialTheme.colorScheme.primary
        val yearColor = MaterialTheme.colorScheme.onSurface
        val monthColor = MaterialTheme.colorScheme.onSurfaceVariant
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 4.dp)
                .width(14.dp)
                .fillMaxHeight()
                .frostedScrollerChrome(RoundedCornerShape(7.dp), MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                // Read in the draw phase, so moving the handle only redraws the rail.
                val current = currentSegment()
                val trackWidth = 2.dp.toPx()
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset((size.width - trackWidth) / 2f, 0f),
                    size = Size(trackWidth, size.height),
                    cornerRadius = CornerRadius(trackWidth / 2f),
                )
                ticks.forEach { tick ->
                    val highlighted = tick.segment == current
                    val tickWidth = (if (highlighted || tick.isYear) 10.dp else 6.dp).toPx()
                    val tickHeight = (if (highlighted) 4.dp else if (tick.isYear) 3.dp else 2.dp).toPx()
                    drawRoundRect(
                        color = when {
                            highlighted -> primaryColor
                            tick.isYear -> yearColor
                            else -> monthColor
                        },
                        topLeft = Offset(
                            (size.width - tickWidth) / 2f,
                            tick.offsetPx + chipHalfPx - tickHeight / 2f,
                        ),
                        size = Size(tickWidth, tickHeight),
                        cornerRadius = CornerRadius(1.dp.toPx()),
                    )
                }
            }
        }
        // Years whose starts sit closer than a chip's height would overlap; the newer one stays.
        var lastOffset = -chipHeight
        yearChips.forEach { (year, start) ->
            val offset = available * (start.toFloat() / total).coerceIn(0f, 1f)
            if (offset < lastOffset + chipHeight + 4.dp) return@forEach
            lastOffset = offset
            Text(
                text = year.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(y = offset)
                    .padding(end = 14.dp)
                    .height(chipHeight)
                    .frostedScrollerChrome(RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}


/**
 * Where each month tick lands on a rail [heightPx] tall, given the grid's [totalItems]. A tick closer
 * than [minGapPx] to the previous kept one is thinned out, so a big library never turns the rail into
 * a solid bar. A year start replaces the month tick it lands on.
 */
fun scrollerTickOffsets(
    starts: IntArray,
    yearFlags: BooleanArray,
    totalItems: Int,
    heightPx: Float,
    minGapPx: Float,
): List<ScrollerTick> {
    val total = totalItems.coerceAtLeast(1)
    val kept = ArrayList<ScrollerTick>()
    for (segment in starts.indices) {
        val offset = heightPx * (starts[segment].toFloat() / total).coerceIn(0f, 1f)
        val tick = ScrollerTick(segment, offset, yearFlags.getOrElse(segment) { false })
        val last = kept.lastOrNull()
        when {
            last == null || offset - last.offsetPx >= minGapPx -> kept.add(tick)
            tick.isYear && !last.isYear -> kept[kept.lastIndex] = tick
        }
    }
    return kept
}

/** The month segment (an index into [starts]) that holds the grid item [index]. */
fun snapSegmentAtOrBelow(starts: IntArray, index: Int): Int {
    var lo = 0
    var hi = starts.size - 1
    var result = 0
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (starts[mid] <= index) {
            result = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return result
}

/**
 * The frosted surface of the scroller chrome and the floating date: [container] at [alpha] over the
 * grid, blurred through the shared haze state. Clipped first so the blur stays inside [shape]; with
 * blur off it still paints the tinted background.
 */
@Composable
fun Modifier.frostedScrollerChrome(shape: Shape, container: Color, alpha: Float = 0.8f): Modifier =
    this
        .clip(shape)
        .background(container.copy(alpha = alpha))
        .hazeEffectScaled(
            state = LocalHazeState.current,
            style = HazeMaterials.thin(containerColor = container),
            glassContainerColor = container,
        )
