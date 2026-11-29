package com.dot.gallery.editor.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dot.gallery.editor.core.model.PhotoEdits
import com.dot.gallery.editor.core.model.toEdits
import com.dot.gallery.editor.render.photo.PhotoEditorState
import com.dot.gallery.editor.ui.generated.resources.Res
import com.dot.gallery.editor.ui.generated.resources.editor_dock_auto
import com.dot.gallery.editor.ui.generated.resources.editor_dock_more
import com.dot.gallery.editor.ui.generated.resources.editor_layers
import com.dot.gallery.editor.ui.generated.resources.editor_show_all_tools
import com.dot.gallery.editor.ui.generated.resources.editor_tool_crop_short
import com.dot.gallery.editor.ui.icons.AutoAwesome
import com.dot.gallery.editor.ui.icons.EditorSymbols
import com.dot.gallery.editor.ui.icons.Layers
import com.dot.gallery.editor.ui.icons.MoreVert
import org.jetbrains.compose.resources.stringResource

internal const val TAG_CATALOGUE = "editor.catalogue"
internal const val TAG_LAYERS = "editor.layers"
internal const val TAG_FOCUS = "editor.focus"
internal const val TAG_DOCK_AUTO = "editor.dock.auto"

/** Ids the shared Simple dock items carry for its non-tool slots. */
internal const val DOCK_ID_AUTO = "dock.auto"
internal const val DOCK_ID_MORE = "dock.more"

private val RAW_DOCK = listOf(
    EditorToolIds.PhotoCrop.value,
    EditorToolIds.PhotoDevelop.value,
    EditorToolIds.PhotoLooks.value
)

/**
 * The Simple dock — [EditorDock] items of Auto, the pinned
 * destinations (or the RAW set Crop/Develop/Looks) and More. On narrow
 * windows the item width drops to 60 dp and pins that would not fit
 * stay reachable through the catalogue instead of clipping the pill.
 * The pill keeps the approved swipe-up and "Show all tools" custom
 * action.
 */
@Composable
internal fun EditorFloatingToolbar(
    workspace: EditorWorkspaceState,
    state: PhotoEditorState,
    entries: List<EditorToolEntry<PhotoEditorState, PhotoEditorActions>>,
    enabled: Boolean,
    onSelectTool: (EditorToolId) -> Unit,
    onShowTools: () -> Unit,
    auto: PhotoAutoDock,
    modifier: Modifier = Modifier
) {
    val showAllLabel = stringResource(Res.string.editor_show_all_tools)
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val itemWidth = if (maxWidth < 600.dp) 60.dp else 72.dp
        // Auto and More always show; the pins between them take what
        // the remaining width affords (16 dp of side insets included).
        val fitCount = (
            (maxWidth - 16.dp) / itemWidth
            ).toInt() - 2
        val slots = fitCount.coerceAtLeast(0)
        // All tools marks what the dock shows, so it needs the same count.
        SideEffect { workspace.dockSlots = slots }
        val items = photoDockItems(
            workspace = workspace,
            state = state,
            entries = entries,
            auto = auto,
            enabled = enabled,
            maxPins = slots
        )
        EditorDock(
            items = items,
            orientation = Orientation.Horizontal,
            onSelect = { id ->
                photoDockSelect(
                    id = id,
                    workspace = workspace,
                    onSelectTool = onSelectTool,
                    onShowTools = onShowTools,
                    auto = auto
                )
            },
            itemWidth = itemWidth,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(TAG_EDITOR_PINS)
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(label = showAllLabel) {
                            if (!enabled) {
                                false
                            } else {
                                onShowTools()
                                true
                            }
                        }
                    )
                }
                .pointerInput(enabled) {
                    var drag = 0f
                    val threshold = 24.dp.toPx()
                    detectVerticalDragGestures(
                        onVerticalDrag = { change, amount ->
                            if (enabled) {
                                drag += amount
                                change.consume()
                            }
                        },
                        onDragEnd = {
                            if (enabled && drag <= -threshold) onShowTools()
                            drag = 0f
                        },
                        onDragCancel = { drag = 0f }
                    )
                }
        )
    }
}

/**
 * The Simple dock's item list: Auto first, then the pinned
 * destinations with Colour fixed at index two — capped at [maxPins]
 * so narrow windows shed the tail into More — then the catalogue's
 * More slot. A RAW source swaps the pins for its own
 * Crop/Develop/Looks set and leaves Colour out.
 */
@Composable
internal fun photoDockItems(
    workspace: EditorWorkspaceState,
    state: PhotoEditorState,
    entries: List<EditorToolEntry<PhotoEditorState, PhotoEditorActions>>,
    auto: PhotoAutoDock,
    enabled: Boolean,
    maxPins: Int = Int.MAX_VALUE
): List<EditorDockItem> {
    val autoLabel = stringResource(Res.string.editor_dock_auto)
    val moreLabel = stringResource(Res.string.editor_dock_more)
    val layersLabel = stringResource(Res.string.editor_layers)
    val rawSource = state.info?.isRaw == true
    val destinations = photoDockDestinations(
        pins = workspace.pinnedPhotoDestinations,
        rawSource = rawSource,
        slots = maxPins
    )
    val items = mutableListOf<EditorDockItem>()
    items += EditorDockItem(
        id = DOCK_ID_AUTO,
        label = autoLabel,
        icon = EditorSymbols.AutoAwesome,
        selected = auto.selected,
        enabled = auto.enabled && enabled,
        tag = TAG_DOCK_AUTO
    )
    destinations.forEach { destination ->
        if (destination == PHOTO_PIN_LAYERS) {
            items += EditorDockItem(
                id = destination,
                label = layersLabel,
                icon = EditorSymbols.Layers,
                // While All tools is open only More is marked.
                selected = workspace.panel ==
                    EditorWorkspacePanel.Layers &&
                    workspace.toolPanelExpanded &&
                    !workspace.catalogueOpen,
                enabled = enabled,
                tag = photoPinTag(destination)
            )
        } else {
            entries.firstOrNull {
                it.descriptor.id.value == destination
            }?.let { entry ->
                items += EditorDockItem(
                    id = destination,
                    label = entry.pillLabel(),
                    icon = entry.descriptor.icon,
                    selected = workspace.panel ==
                        EditorWorkspacePanel.Edit &&
                        workspace.activeTool ==
                        entry.descriptor.id &&
                        workspace.toolPanelExpanded &&
                        !workspace.catalogueOpen,
                    // The slot mirrors the catalogue gate — an
                    // unavailable contextual tool shows but refuses
                    // the tap.
                    enabled = enabled && entry.available(state),
                    tag = photoPinTag(destination),
                    edited = photoToolEditCount(
                        entry.descriptor.id,
                        state.document?.toEdits() ?: PhotoEdits()
                    ) > 0 || (entry.descriptor.id == EditorToolIds.PhotoLight &&
                        photoToolEditCount(
                            EditorToolIds.PhotoCurves,
                            state.document?.toEdits() ?: PhotoEdits()
                        ) > 0)
                )
            }
        }
    }
    items += EditorDockItem(
        id = DOCK_ID_MORE,
        label = moreLabel,
        icon = EditorSymbols.MoreVert,
        selected = workspace.catalogueOpen,
        enabled = enabled,
        tag = TAG_CATALOGUE
    )
    return items
}

/**
 * The destinations the Simple dock shows between Auto and More, in order:
 * the pins with Colour, a fixed member, following the second pin (tagged
 * like any other destination; a RAW source shows its own Crop/Develop/Looks
 * set instead), cut to [slots] so narrow windows shed the tail into More.
 */
internal fun photoDockDestinations(
    pins: List<String>,
    rawSource: Boolean,
    slots: Int = Int.MAX_VALUE
): List<String> = (
    if (rawSource) RAW_DOCK
    else pins.take(2) + EditorToolIds.PhotoColour.value + pins.drop(2)
    ).take(slots.coerceAtLeast(0))

/**
 * All tools' pin marks and long press, matched to what the dock shows in
 * its [slots]: a mark means "in the dock". The dock's fixed slots (Colour,
 * or a RAW source's own set) are marked but take no pin gesture, and a pin
 * the dock has no room for is not marked. A long press unpins a marked pin,
 * pins an unmarked tool while the dock has room, and otherwise opens the
 * pin manager, so a new pin always lands where it can be seen.
 */
internal class PhotoCataloguePins(
    private val workspace: EditorWorkspaceState,
    rawSource: Boolean,
    slots: Int
) {
    private val shown =
        photoDockDestinations(workspace.pinnedPhotoDestinations, rawSource, slots)
    private val fixed: Set<String> = shown.toSet() -
        (if (rawSource) emptySet() else workspace.pinnedPhotoDestinations.toSet())
    private val room = !rawSource && shown.size < slots

    /** The tools the dock shows (its Layers slot is not a catalogue tool). */
    val docked: Set<EditorToolId> =
        shown.filter { it != PHOTO_PIN_LAYERS }.map { EditorToolId(it) }.toSet()

    fun isPinnable(id: EditorToolId): Boolean =
        id.value in PHOTO_PINNABLE_DESTINATIONS && id.value !in fixed

    fun longPress(id: EditorToolId) {
        when {
            id in docked -> workspace.togglePhotoPin(id.value)
            room -> workspace.pinFromCatalogue(id.value)
            else -> workspace.pinEditorOpen = true
        }
    }
}

/** Routes a Simple dock selection: Auto applies/undoes, More opens the
 * catalogue, the Layers pin toggles its pane, tools select normally. */
internal fun photoDockSelect(
    id: String,
    workspace: EditorWorkspaceState,
    onSelectTool: (EditorToolId) -> Unit,
    onShowTools: () -> Unit,
    auto: PhotoAutoDock
) {
    when (id) {
        DOCK_ID_AUTO -> auto.onSelect()
        DOCK_ID_MORE -> onShowTools()
        PHOTO_PIN_LAYERS -> workspace.togglePanel(EditorWorkspacePanel.Layers)
        else -> onSelectTool(EditorToolId(id))
    }
}

/**
 * The dock's short label. "Crop & straighten" cannot fit a six-slot
 * capsule, so Crop carries its pill-only alias; every other slot uses
 * the registry title.
 */
@Composable
internal fun EditorToolEntry<PhotoEditorState, PhotoEditorActions>.pillLabel(): String =
    stringResource(
        if (descriptor.id == EditorToolIds.PhotoCrop) {
            Res.string.editor_tool_crop_short
        } else {
            descriptor.title
        }
    )

/**
 * One labelled dock destination — the 48×32 dp selection pill behind a
 * 22 dp icon with the 12 sp label below, centred in a full-height slot.
 * The hit region is the whole slot, never just the icon.
 */
@Composable
internal fun PillSlot(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelled: Boolean = true
) {
    // Six slots across a 68 dp capsule cannot hold six growing labels at
    // large text, so the dock falls back to icon-only slots there and
    // keeps the name on the merged semantics instead. Icon-only rails
    // ([labelled] false) keep the name there too.
    val showLabel = labelled && LocalDensity.current.fontScale < 1.5f
    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .semantics(mergeDescendants = true) {
                this.selected = selected
                role = Role.Button
                if (!showLabel) contentDescription = label
            }
            .clickable(
                enabled = enabled,
                onClickLabel = label,
                onClick = onClick
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val tint by animateColorAsState(
            targetValue = when {
                !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                selected -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            animationSpec = tween(180),
            label = "dockTint"
        )
        // The active slot pops with a small bouncy scale instead of a
        // hard swap.
        val slotScale by animateFloatAsState(
            targetValue = if (selected) 1.10f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "dockScale"
        )
        val iconBg by animateColorAsState(
            targetValue = if (selected) {
                MaterialTheme.colorScheme.surfaceContainerHighest
            } else {
                Color.Transparent
            },
            animationSpec = tween(180),
            label = "dockIconBg"
        )
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 32.dp)
                .graphicsLayer {
                    scaleX = slotScale
                    scaleY = slotScale
                }
                .clip(RoundedCornerShape(16.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }
        if (showLabel) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                color = tint,
                maxLines = 1
            )
        }
    }
}
