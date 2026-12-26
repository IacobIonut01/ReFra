package com.dot.gallery.core.presentation.components

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.dot.gallery.core.ui.util.rememberedDerivedState
import com.dot.gallery.core.ui.generated.resources.Res
import com.dot.gallery.core.ui.generated.resources.header_today
import com.dot.gallery.core.ui.generated.resources.header_yesterday
import org.jetbrains.compose.resources.stringResource

/**
 * Label lookup for the rendered items of one grid: [indexByKey] maps an item key to its position,
 * [labels] holds the nearest header text at or before each position (null before the first header).
 */
class StickyHeaderLabels internal constructor(
    private val indexByKey: Map<Any, Int>,
    private val labels: List<String?>,
) {
    /** Label for the item with [key]; keys that are not rendered items (leading content) keep [previous]. */
    fun labelFor(key: Any?, previous: String?): String? {
        val index = key?.let { indexByKey[it] } ?: return previous
        return labels[index] ?: previous
    }
}

/**
 * Builds the label lookup from the items a grid renders, in render order. [headerTexts] holds the
 * header text for a header item and null for content, so a month header is followed by its day
 * headers and each media resolves to the nearest header before it, whichever grouping is shown.
 */
fun stickyHeaderLabels(keys: List<Any>, headerTexts: List<String?>): StickyHeaderLabels {
    val indexByKey = HashMap<Any, Int>(keys.size)
    keys.forEachIndexed { index, key -> indexByKey[key] = index }
    val labels = ArrayList<String?>(headerTexts.size)
    var current: String? = null
    headerTexts.forEach { text ->
        if (text != null) current = text
        labels += current
    }
    return StickyHeaderLabels(indexByKey, labels)
}

/**
 * The sticky date for the first visible item of a grid rendering [items]. Its lookup is built once
 * per change of [items]; the label keeps its last value while the first visible item is not one of
 * [items] (leading content such as an above-grid row).
 */
@Composable
fun <T> rememberStickyHeaderLabel(
    gridState: LazyGridState,
    items: List<T>,
    keyOf: (T) -> Any,
    headerTextOf: (T) -> String?,
): State<String?> {
    val stringToday = stringResource(Res.string.header_today)
    val stringYesterday = stringResource(Res.string.header_yesterday)
    val labels = remember(items, stringToday, stringYesterday) {
        stickyHeaderLabels(
            keys = items.map(keyOf),
            headerTexts = items.map { item ->
                headerTextOf(item)
                    ?.replace("Today", stringToday)
                    ?.replace("Yesterday", stringYesterday)
            },
        )
    }
    var lastLabel by rememberSaveable { mutableStateOf<String?>(null) }
    return rememberedDerivedState(gridState, labels) {
        val firstKey = gridState.layoutInfo.visibleItemsInfo.firstOrNull()?.key
        val label = labels.labelFor(firstKey, lastLabel)
        lastLabel = label
        label
    }
}
