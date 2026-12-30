package com.dot.gallery.feature.timeline

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.LocalMediaSelector
import com.dot.gallery.core.LocalScrollToTop
import com.dot.gallery.core.presentation.components.EmptyMedia
import com.dot.gallery.core.presentation.components.LocalGalleryHeaderReveal
import com.dot.gallery.core.presentation.components.LocalGalleryPaneChrome
import com.dot.gallery.core.presentation.components.TimelineMonth
import com.dot.gallery.core.presentation.components.TimelinePlace
import com.dot.gallery.core.presentation.components.rememberGalleryHeaderRevealState
import com.dot.gallery.core.presentation.components.selectionAwareBottomPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.dot.gallery.core.presentation.util.selectedMedia
import com.dot.gallery.core.ui.settings.rememberPreference
import com.dot.gallery.core.ui.util.rememberAppBottomSheetState
import com.dot.gallery.core.ui.util.rememberedDerivedState
import com.dot.gallery.data.model.MediaMetadataState
import com.dot.gallery.domain.model.Album
import com.dot.gallery.domain.model.MediaState
import com.dot.gallery.domain.model.TimelineFilter
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.settings.SettingsKeys
import com.dot.gallery.domain.util.MediaGroupType
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import com.dot.gallery.feature.timeline.generated.resources.Res
import com.dot.gallery.feature.timeline.generated.resources.sort_and_filter

/**
 * Timeline scaffold: search-bar slot, pull-to-refresh, pinch-zoom media content,
 * selection sheet, and the filter bottom sheet. Filtering, year extraction, and
 * filter/sort state are owned here — the platform wrapper supplies the already
 * collected [mediaState], top bar chrome, and navigation callbacks.
 */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TimelineContent(
    paddingValues: PaddingValues,
    isScrolling: MutableState<Boolean>,
    mediaState: State<MediaState<UriMedia>>,
    metadataState: State<MediaMetadataState>,
    albums: List<Album>,
    /** False while [albums] is still the empty placeholder, so remembered albums are kept. */
    albumsLoaded: Boolean,
    dateFormats: Triple<String, String, String>,
    groupByMonth: Boolean,
    groupByYear: Boolean,
    groupSimilarMedia: Boolean,
    enabledGroupTypes: Set<MediaGroupType>,
    isRefreshing: Boolean,
    onRefresh: suspend () -> Unit,
    aboveGridContent: (@Composable () -> Unit)?,
    bottomBarInset: Dp,
    lastCellIndex: MutableState<Int>,
    lastMosaicCellIndex: MutableState<Int>,
    indexProgress: Int?,
    scrollToTopRoute: String,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
    onMediaClick: (UriMedia, State<MediaState<UriMedia>>) -> Unit,
    emptyContent: @Composable () -> Unit = { EmptyMedia() },
    selectionOverlay: @Composable BoxScope.(
        allMedia: MediaState<UriMedia>,
        selectedMediaList: androidx.compose.runtime.snapshots.SnapshotStateList<UriMedia>,
    ) -> Unit,
    topBar: @Composable (searchBarTrailingIcon: (@Composable () -> Unit)?) -> Unit,
    /** Opens every photo taken in a place named by a timeline header. */
    onOpenPlace: ((TimelinePlace) -> Unit)? = null,
    /** Starts a slideshow from a month highlight card. */
    onOpenMonth: ((TimelineMonth) -> Unit)? = null,
) {
    val scrollToTop = LocalScrollToTop.current
    val refreshScope = rememberCoroutineScope()
    val paneChrome = LocalGalleryPaneChrome.current
    val headerReveal = rememberGalleryHeaderRevealState()

    // Filters last until the timeline is left, unless "Remember filters" keeps them in a pref.
    var rememberFilters by rememberPreference(SettingsKeys.rememberTimelineFilters)
    var savedFilter by rememberPreference(SettingsKeys.savedTimelineFilter)
    var sessionFilter by remember { mutableStateOf(TimelineFilter()) }
    val timelineFilter = if (rememberFilters) savedFilter else sessionFilter
    val onTimelineFilterChange: (TimelineFilter) -> Unit = { filter ->
        if (rememberFilters) savedFilter = filter else sessionFilter = filter
    }
    var timelineSort by rememberPreference(SettingsKeys.timelineSort)
    val filterSheetState = rememberAppBottomSheetState()

    val availableAlbums by rememberedDerivedState(albums) {
        albums.filterableOnTimeline().sortedBy { it.label }
    }

    KeepFilterAlbumsAvailable(
        albums = availableAlbums,
        filter = timelineFilter,
        albumsLoaded = albumsLoaded,
        onFilterChange = onTimelineFilterChange,
    )

    val availableYears = rememberAvailableTimelineYears(mediaState)

    val albumSourceIdsById = remember(availableAlbums) {
        availableAlbums.associate { album -> album.id to album.sourceAlbumIds.toSet() }
    }
    val filteredMediaState = rememberFilteredTimelineState(
        mediaState = mediaState,
        timelineFilter = timelineFilter,
        albumSourceIdsById = albumSourceIdsById,
        dateFormats = dateFormats,
        groupByMonth = groupByMonth,
        groupByYear = groupByYear,
        groupSimilarMedia = groupSimilarMedia,
        enabledGroupTypes = enabledGroupTypes,
    )

    val selector = LocalMediaSelector.current
    val selectedMedia = selector.selectedMedia.collectAsState()

    Box(
        modifier = Modifier
            .padding(
                start = paddingValues.calculateStartPadding(LocalLayoutDirection.current),
                end = paddingValues.calculateEndPadding(LocalLayoutDirection.current)
            )
    ) {
        CompositionLocalProvider(LocalGalleryHeaderReveal provides headerReveal) {
            Scaffold(
                containerColor = if (paneChrome) MaterialTheme.colorScheme.surfaceContainerLow
                    else MaterialTheme.colorScheme.background,
                topBar = {
                    val showFilterButton by rememberPreference(SettingsKeys.showFilterButton)
                    topBar(
                        if (showFilterButton) {
                            {
                                Box {
                                    IconButton(
                                        onClick = {
                                            refreshScope.launch { filterSheetState.show() }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.FilterList,
                                            contentDescription = stringResource(Res.string.sort_and_filter),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (timelineControlsActive(timelineFilter, timelineSort)) {
                                        Badge(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp),
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                            }
                        } else null,
                    )
                }
            ) { scaffoldPadding ->
                val ptrState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = { refreshScope.launch { onRefresh() } },
                    state = ptrState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = ptrState,
                            isRefreshing = isRefreshing,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = scaffoldPadding.calculateTopPadding())
                        )
                    },
                ) {
                    // Inside pull-to-refresh, so a pull at the top opens backup progress first.
                    Box(Modifier.nestedScroll(headerReveal.nestedScrollConnection)) {
                        TimelineMediaContent(
                            mediaState = filteredMediaState,
                            metadataState = metadataState,
                            scaffoldPadding = scaffoldPadding,
                            bottomPadding = selectionAwareBottomPadding(bottomBarInset + 128.dp),
                            screenTopPadding = if (paneChrome) 0.dp else paddingValues.calculateTopPadding(),
                            showSearchBar = true,
                            aboveGridContent = aboveGridContent,
                            isScrolling = isScrolling,
                            lastCellIndex = lastCellIndex,
                            lastMosaicCellIndex = lastMosaicCellIndex,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedContentScope = animatedContentScope,
                            onMediaClick = { media -> onMediaClick(media, filteredMediaState) },
                            emptyContent = emptyContent,
                            onRetry = { refreshScope.launch { onRefresh() } },
                            scrollToTopRoute = scrollToTopRoute,
                            decorate = true,
                            onOpenPlace = onOpenPlace,
                            onOpenMonth = onOpenMonth,
                        )
                    }
                }
            }
        }
        val selectedMediaList by selectedMedia(
            media = filteredMediaState.value.media,
            selectedSet = selectedMedia
        )
        selectionOverlay(filteredMediaState.value, selectedMediaList)
    }

    TimelineFilterSheet(
        sheetState = filterSheetState,
        filter = timelineFilter,
        sort = timelineSort,
        availableYears = availableYears,
        availableAlbums = availableAlbums,
        indexProgress = indexProgress,
        onFilterChange = onTimelineFilterChange,
        onSortCommit = { newSort ->
            timelineSort = newSort
            scrollToTop.requestScrollToTop(scrollToTopRoute)
        },
        rememberFilters = rememberFilters,
        onRememberFiltersChange = { keep ->
            // Carry the filters across, so flipping the switch never changes what is shown.
            if (keep) {
                savedFilter = sessionFilter
            } else {
                sessionFilter = savedFilter
                savedFilter = TimelineFilter()
            }
            rememberFilters = keep
        },
    )
}
