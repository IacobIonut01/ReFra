package com.dot.gallery.editor.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Light's rhythm for every parameter tool: the parameter chips above the
 * ruler they drive, on the phone card and in the inspector alike; the
 * settings rows follow where the surface shows them (the inspector).
 */
@Composable
internal fun PhotoParameterControls(
    modifier: Modifier = Modifier,
    tabs: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    details: @Composable () -> Unit
) {
    val sheetExpanded = LocalPhotoToolSheetExpanded.current
    Column(modifier.fillMaxWidth()) {
        tabs()
        controls()
        if (sheetExpanded != false) details()
    }
}
