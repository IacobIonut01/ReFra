/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RawOff
import androidx.compose.material.icons.outlined.RawOn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.dot.gallery.feature.viewer.generated.resources.Res
import com.dot.gallery.feature.viewer.generated.resources.raw_full_develop
import org.jetbrains.compose.resources.stringResource

/**
 * The top-bar switch between a RAW photo's embedded JPEG preview and its full LibRaw develop.
 * While [fullDevelop] is on it turns primary.
 */
@Composable
fun RawDevelopButton(
    fullDevelop: Boolean,
    followTheme: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        fullDevelop -> colors.onPrimary
        followTheme -> LocalContentColor.current
        else -> Color.White
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .background(if (fullDevelop) colors.primary else Color.Transparent)
            .toggleable(value = fullDevelop, role = Role.Switch, onValueChange = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (fullDevelop) Icons.Outlined.RawOn else Icons.Outlined.RawOff,
            contentDescription = stringResource(Res.string.raw_full_develop),
            tint = tint,
        )
    }
}
