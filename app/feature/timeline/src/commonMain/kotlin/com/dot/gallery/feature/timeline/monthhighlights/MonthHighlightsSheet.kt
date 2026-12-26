/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.timeline.monthhighlights

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.presentation.components.TimelinePlace
import com.dot.gallery.core.presentation.components.collageCells
import com.dot.gallery.core.presentation.components.thumbnailSignature
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.util.getUri
import com.dot.gallery.feature.timeline.generated.resources.Res
import com.dot.gallery.feature.timeline.generated.resources.month_all_photos
import com.dot.gallery.feature.timeline.generated.resources.month_best_of
import com.dot.gallery.feature.timeline.generated.resources.month_places_title
import org.jetbrains.compose.resources.stringResource

/** Gap between collage tiles and between the sheet's own rows. */
private val CollageGap = 2.dp
private val TileCorner = 20.dp

/**
 * The page sheet below the recap: the handle, "Best of {month}" with the recap's count, the
 * collage, the places row (hidden with none), and the "All photos" heading the grid follows.
 */
@Composable
fun MonthHighlightsSheetContent(
    model: MonthHighlightsModel,
    showPlaces: Boolean,
    onOpenMedia: (Media) -> Unit,
    onOpenPlace: (TimelinePlace) -> Unit,
    modifier: Modifier = Modifier,
    /** Applied to the Places section, so the page can scroll to it. */
    placesModifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .size(width = 32.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
        )
        SectionTitle(
            title = stringResource(Res.string.month_best_of, model.month.name),
            count = model.slides.size,
            modifier = Modifier.padding(top = 16.dp, bottom = 12.dp),
        )
        MonthCollage(collage = model.collage, onOpenMedia = onOpenMedia)
        val places = if (showPlaces) model.month.places else emptyList()
        if (places.isNotEmpty()) {
            Column(modifier = placesModifier) {
                SectionTitle(
                    title = stringResource(Res.string.month_places_title),
                    count = places.size,
                    modifier = Modifier.padding(top = 24.dp, bottom = 12.dp),
                )
                MonthPlacesRow(places = places, onOpenPlace = onOpenPlace)
            }
        }
        SectionTitle(
            title = stringResource(Res.string.month_all_photos),
            count = model.month.itemCount,
            modifier = Modifier.padding(top = 24.dp, bottom = 12.dp),
        )
    }
}

@Composable
private fun SectionTitle(title: String, count: Int, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The month's best photos on a three-column grid (see [collageCells]). */
@Composable
private fun MonthCollage(collage: List<Media>, onOpenMedia: (Media) -> Unit) {
    val cells = collageCells(collage.size)
    if (cells.isEmpty()) return
    val renderer = LocalMediaImageRenderer.current
    val rows = cells.maxOf { it.row + it.rowSpan }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val unit: Dp = (maxWidth - CollageGap * 2) / 3
        val pitch = unit + CollageGap
        Box(Modifier.height(unit * rows + CollageGap * (rows - 1))) {
            cells.forEach { cell ->
                val media = collage[cell.index]
                val width = unit * cell.columnSpan + CollageGap * (cell.columnSpan - 1)
                val height = unit * cell.rowSpan + CollageGap * (cell.rowSpan - 1)
                Box(
                    Modifier
                        .offset(x = pitch * cell.column, y = pitch * cell.row)
                        .size(width = width, height = height)
                        .clip(RoundedCornerShape(TileCorner))
                        .clickable(onClickLabel = media.label) { onOpenMedia(media) },
                ) {
                    renderer.RenderImage(
                        modifier = Modifier.fillMaxWidth().height(height),
                        model = media.getUri(),
                        contentScale = ContentScale.Crop,
                        contentDescription = media.label,
                        signature = media.thumbnailSignature(),
                    )
                }
            }
        }
    }
}

@Composable
private fun MonthPlacesRow(places: List<TimelinePlace>, onOpenPlace: (TimelinePlace) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(places, key = { it.city }) { place ->
            Column(
                modifier = Modifier
                    .size(width = 152.dp, height = 96.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(onClickLabel = place.city) { onOpenPlace(place) }
                    .padding(16.dp)
                    .semantics { contentDescription = place.city },
                verticalArrangement = Arrangement.Bottom,
            ) {
                Text(
                    text = place.city,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (place.country.isNotBlank()) {
                    Text(
                        text = place.country,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
