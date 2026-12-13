/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.monthhighlights

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import com.dot.gallery.core.presentation.components.OverPhotoRecapChrome
import com.dot.gallery.core.presentation.components.RecapChromeTop
import com.dot.gallery.core.presentation.util.monthHeroSharedElement
import com.dot.gallery.app.presentation.util.rememberWindowInsetsController
import com.dot.gallery.ui.theme.GalleryChrome
import com.dot.gallery.ui.theme.isDarkTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dot.gallery.core.LocalMediaSelector
import com.dot.gallery.core.Settings
import com.dot.gallery.core.Settings.Misc.rememberGridSize
import com.dot.gallery.core.Settings.Misc.rememberMosaicGridSize
import com.dot.gallery.core.presentation.components.GalleryDetailTopBar
import com.dot.gallery.core.presentation.components.GalleryPageTopBarAction
import com.dot.gallery.core.presentation.components.GallerySegmentedActionGroup
import com.dot.gallery.core.presentation.components.RecapPauseReason
import com.dot.gallery.core.presentation.components.RecapPlayback
import com.dot.gallery.core.presentation.components.TimelinePlace
import com.dot.gallery.core.presentation.util.LocalHazeState
import com.dot.gallery.core.ui.settings.rememberPreference
import com.dot.gallery.data.model.MediaMetadataState
import com.dot.gallery.domain.model.MediaState
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.settings.SettingsKeys
import com.dot.gallery.feature.timeline.TimelineMediaContent
import com.dot.gallery.feature.timeline.monthhighlights.MonthHighlightsModel
import com.dot.gallery.feature.timeline.monthhighlights.MonthHighlightsSheetContent
import com.dot.gallery.feature.timeline.monthhighlights.MonthRecapPlayer
import com.dot.gallery.feature.timeline.monthhighlights.monthHighlightsModel
import com.dot.gallery.feature.timeline.rememberTimelineGridState
import com.dot.gallery.generated.resources.Res
import com.dot.gallery.generated.resources.month_nothing_left
import com.dot.gallery.generated.resources.month_recap_back
import com.dot.gallery.generated.resources.month_recap_pause
import com.dot.gallery.generated.resources.month_recap_play
import com.dot.gallery.generated.resources.month_recap_replay
import com.dot.gallery.generated.resources.month_recap_slideshow
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.util.Calendar
import kotlin.math.roundToInt

/** The recap fills most of the first screen; the sheet overlaps it by this much. */
private const val RECAP_HEIGHT_FRACTION = 0.69f
private val SheetOverlap = 24.dp

/** Pulling the page down this far closes the screen. */
private val PullToCloseDistance = 120.dp

/** A pull starts only from the top, on a drag the grid hasn't scrolled during this gesture. */
internal fun shouldStartPull(atTop: Boolean, gridScrolledThisGesture: Boolean, deltaY: Float): Boolean =
    atTop && !gridScrolledThisGesture && deltaY > 0f

/** The sheet's top overlaps the element above it: it draws there but takes only its own height less the overlap. */
private fun Modifier.overlapPrevious(overlap: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val overlapPx = overlap.roundToPx()
    layout(placeable.width, (placeable.height - overlapPx).coerceAtLeast(0)) {
        placeable.place(0, -overlapPx)
    }
}

/**
 * The monthly highlights page for [monthKey]: the recap over the top, the sheet with the collage,
 * places and "All photos", then the month's grid (day headers, selection and the floating date come
 * with [TimelineMediaContent]). Phones stack the recap over the page; at 840 dp or in landscape the
 * recap sits in a pane on the left and keeps playing while the page scrolls on the right.
 * [mediaState] is the month's media (see `monthMediaFlow`).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MonthHighlightsScreen(
    monthKey: Int,
    mediaState: State<MediaState<UriMedia>>,
    metadataState: State<MediaMetadataState>,
    paddingValues: PaddingValues,
    isScrolling: MutableState<Boolean>,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
    onBack: () -> Unit,
    onOpenMedia: (UriMedia) -> Unit,
    onOpenPlace: (TimelinePlace) -> Unit,
    onSlideshow: (Long) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val twoPane = configuration.screenWidthDp >= 840 ||
        (configuration.screenWidthDp > configuration.screenHeightDp && configuration.screenWidthDp >= 600)
    // The same setting the viewer builds its animations policy from ("Animate media items").
    val animationsEnabled = Settings.Misc.rememberSharedElements().value
    val hazeState = LocalHazeState.current
    val context = LocalContext.current
    val recapHeight = (configuration.screenHeightDp * RECAP_HEIGHT_FRACTION).dp
    val recapPx = with(density) { recapHeight.toPx() }
    val showPlaces by rememberPreference(SettingsKeys.timelineHeaderPlaces)
    val durationSeconds by rememberPreference(SettingsKeys.storyViewerDurationSeconds)
    val slideMillis = (durationSeconds.toLongOrNull() ?: 5L).coerceAtLeast(1L) * 1000L
    val todayYear = remember { Calendar.getInstance().get(Calendar.YEAR) }

    val media = mediaState.value
    // Null until the model is computed, so "nothing left" waits for the answer rather than the first frame.
    val computed by produceState<MonthComputed?>(null, media, metadataState.value) {
        value = MonthComputed(
            source = media,
            model = withContext(Dispatchers.Default) {
                monthHighlightsModel(
                    media = media.media,
                    mapped = media.mappedMedia,
                    metadata = metadataState.value.metadataMap,
                    dateSource = media.dateSource,
                )
            }
        )
    }
    val current = computed?.model
    val slideIds = current?.slides?.map { it.id }.orEmpty()

    // Where the recap was survives recreation (rotation into or out of two panes).
    var savedSlide by rememberSaveable(monthKey) { mutableIntStateOf(0) }
    var savedProgress by rememberSaveable(monthKey) { mutableLongStateOf(0L) }
    val playback = remember(slideIds, slideMillis) {
        RecapPlayback(count = slideIds.size, slideMillis = slideMillis).also {
            it.restore(savedSlide, savedProgress)
        }
    }
    LaunchedEffect(playback) {
        snapshotFlow { playback.index to playback.progressMillis }.collect { (slide, progress) ->
            savedSlide = slide
            savedProgress = progress
        }
    }

    // The recap plays on the frame clock.
    LaunchedEffect(playback) {
        var last = -1L
        while (true) {
            withFrameNanos { now ->
                if (last >= 0L) playback.advance((now - last) / 1_000_000L)
                last = now
            }
        }
    }
    LaunchedEffect(playback) {
        val accessibility = context.getSystemService(AccessibilityManager::class.java)
        if (accessibility?.isTouchExplorationEnabled == true && !playback.isPaused) playback.togglePause()
    }

    val gridState = rememberTimelineGridState()
    // The collapsed top bar's height; the floating date sits just under it.
    val floatingDateTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
        GalleryChrome.ToolbarVerticalPadding * 2 + GalleryChrome.ToolbarButtonSize
    val recapOut by remember(recapPx) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > recapPx / 2
        }
    }
    // Only the phone layout scrolls the recap away; in two panes the recap keeps its own pane.
    LaunchedEffect(playback, twoPane) {
        snapshotFlow { !twoPane && recapOut }.collect { out ->
            if (out) playback.pause(RecapPauseReason.OFFSCREEN) else playback.resume(RecapPauseReason.OFFSCREEN)
        }
    }

    val selector = LocalMediaSelector.current
    val isSelectionActive by selector.isSelectionActive.collectAsStateWithLifecycle()
    LaunchedEffect(playback, isSelectionActive) {
        if (isSelectionActive) playback.pause(RecapPauseReason.SHEET) else playback.resume(RecapPauseReason.SHEET)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(playback, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> playback.pause(RecapPauseReason.BACKGROUND)
                Lifecycle.Event.ON_START -> playback.resume(RecapPauseReason.BACKGROUND)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(onBack = onBack)

    val currentOnBack by rememberUpdatedState(onBack)
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    val closeDistancePx = with(density) { PullToCloseDistance.toPx() }
    val pullToClose = remember(gridState, closeDistancePx) {
        object : NestedScrollConnection {
            var gridScrolledThisGesture = false

            // Pre-scroll: the grid's overscroll would otherwise use the drag before this sees it.
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val pulled = pull.value
                val delta = when {
                    pulled > 0f && available.y < 0f -> maxOf(available.y, -pulled)
                    shouldStartPull(!gridState.canScrollBackward, gridScrolledThisGesture, available.y) -> available.y
                    else -> return Offset.Zero
                }
                scope.launch { pull.snapTo(pull.value + delta) }
                return Offset(0f, delta)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) gridScrolledThisGesture = true
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                gridScrolledThisGesture = false
                if (pull.value <= 0f) return Velocity.Zero
                settlePull(pull, closeDistancePx) { currentOnBack() }
                return available
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                gridScrolledThisGesture = false
                return Velocity.Zero
            }
        }
    }

    val title = current?.month?.title(todayYear).orEmpty()
    val playLabel = stringResource(Res.string.month_recap_play)
    val pauseLabel = stringResource(Res.string.month_recap_pause)
    val replayLabel = stringResource(Res.string.month_recap_replay)
    val slideshowLabel = stringResource(Res.string.month_recap_slideshow)
    val backLabel = stringResource(Res.string.month_recap_back)
    val layoutDirection = LocalLayoutDirection.current
    var holding by remember { mutableStateOf(false) }
    val chromeAlpha by animateFloatAsState(if (holding) 0f else 1f, label = "monthRecapChrome")
    val firstSlideHero = with(sharedTransitionScope) {
        Modifier.monthHeroSharedElement(monthKey, animatedContentScope)
    }
    // Light status bar icons only while the recap is under them; the theme's own look otherwise.
    val statusBarController = rememberWindowInsetsController()
    val darkTheme = isDarkTheme()
    val recapUnderStatusBar = !twoPane && !recapOut
    LaunchedEffect(recapUnderStatusBar, darkTheme) {
        statusBarController.isAppearanceLightStatusBars = if (recapUnderStatusBar) false else !darkTheme
    }
    DisposableEffect(darkTheme) {
        onDispose { statusBarController.isAppearanceLightStatusBars = !darkTheme }
    }

    if (current == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .hazeSource(hazeState),
            contentAlignment = Alignment.Center,
        ) {
            // "Nothing left" only once the answer is for this media: a stale result from earlier media doesn't count.
            if (media.isLoading || computed?.source !== media) {
                CircularProgressIndicator()
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(Res.string.month_nothing_left),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        return
    }

    val monthModel = current
    val playPauseIcon = when {
        playback.isEnded -> Icons.Outlined.Replay
        playback.isUserPaused -> Icons.Outlined.PlayArrow
        else -> Icons.Outlined.Pause
    }
    val playPauseLabel = when {
        playback.isEnded -> replayLabel
        playback.isUserPaused -> playLabel
        else -> pauseLabel
    }
    val onPlaceAction = onOpenPlace
    // Where the Places section sits inside the grid's leading item, measured from the item's top.
    var gridRootTopPx by remember { mutableFloatStateOf(0f) }
    var placesTopPx by remember { mutableFloatStateOf(0f) }
    val onShowPlaces: () -> Unit = {
        scope.launch { gridState.animateScrollToItem(0, (placesTopPx - gridRootTopPx).roundToInt().coerceAtLeast(0)) }
    }
    val onOpenCurrent: () -> Unit = {
        monthModel.slides.getOrNull(playback.index)?.let { onOpenMedia(it as UriMedia) }
    }
    val onTogglePlay = playback::togglePause
    val onSlideshowAction: () -> Unit = { onSlideshow(monthModel.month.firstMediaId) }

    val recapPlayer: @Composable (Modifier, WindowInsets) -> Unit = { modifier, topInsets ->
        MonthRecapPlayer(
            model = monthModel,
            playback = playback,
            animationsEnabled = animationsEnabled,
            showPlaces = showPlaces,
            onPrevious = playback::previous,
            onNext = playback::next,
            onHoldChange = { held ->
                holding = held
                if (held) playback.pause(RecapPauseReason.HOLD) else playback.resume(RecapPauseReason.HOLD)
            },
            title = title,
            onOpenPlace = onPlaceAction,
            onShowPlaces = onShowPlaces,
            onOpenPhoto = onOpenCurrent,
            topInsets = topInsets,
            firstSlideModifier = firstSlideHero,
            controlsAlpha = chromeAlpha,
            modifier = modifier,
        )
    }

    if (twoPane) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = paddingValues.calculateStartPadding(layoutDirection),
                    end = paddingValues.calculateEndPadding(layoutDirection),
                    top = paddingValues.calculateTopPadding(),
                    bottom = paddingValues.calculateBottomPadding(),
                ),
        ) {
            Box(
                modifier = Modifier
                    .weight(0.45f)
                    .fillMaxHeight()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.Black),
            ) {
                recapPlayer(Modifier.fillMaxSize(), WindowInsets(0, 0, 0, 0))
                OverPhotoRecapChrome(
                    backLabel = backLabel,
                    onBack = onBack,
                    playPauseIcon = playPauseIcon,
                    playPauseLabel = playPauseLabel,
                    onTogglePlay = onTogglePlay,
                    slideshowLabel = slideshowLabel,
                    onSlideshow = onSlideshowAction,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = RecapChromeTop)
                        .graphicsLayer { alpha = chromeAlpha },
                )
            }
            Box(modifier = Modifier.weight(0.55f).fillMaxHeight()) {
                TimelineMediaContent(
                    mediaState = mediaState,
                    metadataState = metadataState,
                    scaffoldPadding = PaddingValues(0.dp),
                    bottomPadding = paddingValues.calculateBottomPadding() + 128.dp,
                    screenTopPadding = paddingValues.calculateTopPadding(),
                    showSearchBar = false,
                    stickyHeaders = true,
                    gridState = gridState,
                    mosaicGridState = gridState,
                    floatingDateTopPadding = floatingDateTop,
                    aboveGridContent = {
                        Column(Modifier.fillMaxWidth().onGloballyPositioned { gridRootTopPx = it.positionInRoot().y }) {
                            MonthHighlightsSheetContent(
                                model = monthModel,
                                showPlaces = showPlaces,
                                onOpenMedia = { onOpenMedia(it as UriMedia) },
                                onOpenPlace = onPlaceAction,
                                placesModifier = Modifier.onGloballyPositioned { placesTopPx = it.positionInRoot().y },
                            )
                        }
                    },
                    isScrolling = isScrolling,
                    lastCellIndex = rememberGridSize(),
                    lastMosaicCellIndex = rememberMosaicGridSize(),
                    emptyContent = {},
                    sharedTransitionScope = sharedTransitionScope,
                    animatedContentScope = animatedContentScope,
                    onMediaClick = onOpenMedia,
                    decorate = false,
                )
                GalleryDetailTopBar(
                    title = title,
                    count = monthModel.month.itemCount.toString(),
                    collapsed = true,
                    hazeState = hazeState,
                    onBack = onBack,
                )
            }
        }
        return
    }

    val actions: @Composable () -> Unit = {
        GallerySegmentedActionGroup {
            GalleryPageTopBarAction(
                icon = playPauseIcon,
                contentDescription = playPauseLabel,
                onClick = onTogglePlay,
            )
            GalleryPageTopBarAction(
                icon = Icons.Outlined.Slideshow,
                contentDescription = slideshowLabel,
                onClick = onSlideshowAction,
            )
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = paddingValues.calculateStartPadding(layoutDirection),
                end = paddingValues.calculateEndPadding(layoutDirection),
            )
            .nestedScroll(pullToClose)
            .offset { IntOffset(0, pull.value.roundToInt()) },
    ) {
        TimelineMediaContent(
            mediaState = mediaState,
            metadataState = metadataState,
            scaffoldPadding = PaddingValues(0.dp),
            bottomPadding = paddingValues.calculateBottomPadding() + 128.dp,
            screenTopPadding = paddingValues.calculateTopPadding(),
            showSearchBar = false,
            stickyHeaders = true,
            gridState = gridState,
            mosaicGridState = gridState,
            floatingDateTopPadding = floatingDateTop,
            aboveGridContent = {
                Column(Modifier.fillMaxWidth().onGloballyPositioned { gridRootTopPx = it.positionInRoot().y }) {
                    Box(Modifier.fillMaxWidth().height(recapHeight)) {
                        recapPlayer(Modifier.fillMaxSize(), WindowInsets.statusBars)
                    }
                    MonthHighlightsSheetContent(
                        model = monthModel,
                        showPlaces = showPlaces,
                        onOpenMedia = { onOpenMedia(it as UriMedia) },
                        onOpenPlace = onPlaceAction,
                        modifier = Modifier.overlapPrevious(SheetOverlap),
                        placesModifier = Modifier.onGloballyPositioned { placesTopPx = it.positionInRoot().y },
                    )
                }
            },
            isScrolling = isScrolling,
            lastCellIndex = rememberGridSize(),
            lastMosaicCellIndex = rememberMosaicGridSize(),
            emptyContent = {},
            sharedTransitionScope = sharedTransitionScope,
            animatedContentScope = animatedContentScope,
            onMediaClick = onOpenMedia,
            decorate = false,
        )
        AnimatedVisibility(
            visible = !recapOut,
            modifier = Modifier.align(Alignment.TopStart),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            OverPhotoRecapChrome(
                backLabel = backLabel,
                onBack = onBack,
                playPauseIcon = playPauseIcon,
                playPauseLabel = playPauseLabel,
                onTogglePlay = onTogglePlay,
                slideshowLabel = slideshowLabel,
                onSlideshow = onSlideshowAction,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(top = RecapChromeTop)
                    .graphicsLayer { alpha = chromeAlpha },
            )
        }
        AnimatedVisibility(
            visible = recapOut,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            GalleryDetailTopBar(
                title = title,
                count = monthModel.month.itemCount.toString(),
                collapsed = true,
                hazeState = hazeState,
                onBack = onBack,
                actions = actions,
            )
        }
    }
}

/** The month's model computed from [source]; [model] is null when that media has no month left. */
private class MonthComputed(val source: MediaState<UriMedia>, val model: MonthHighlightsModel?)

/** Animates the pull back to rest, or closes the screen once it passes [closeDistancePx]. */
private suspend fun settlePull(pull: Animatable<Float, *>, closeDistancePx: Float, onClose: () -> Unit) {
    if (pull.value >= closeDistancePx) {
        onClose()
    } else {
        pull.animateTo(0f, spring(dampingRatio = 0.7f))
    }
}
