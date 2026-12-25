/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RawOff
import androidx.compose.material.icons.outlined.RawOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.dot.gallery.feature.viewer.generated.resources.Res
import com.dot.gallery.feature.viewer.generated.resources.raw_full_develop
import org.jetbrains.compose.resources.stringResource

/**
 * The RAW switch pill under the viewer's date, between a RAW photo's embedded JPEG preview and its full
 * LibRaw develop. It is styled like the Motion photo pill and turns primary while [fullDevelop] is on.
 */
@Composable
fun RawDevelopPill(
    fullDevelop: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (fullDevelop) colors.primary else colors.surfaceVariant.copy(0.7f)
    val contentColor = if (fullDevelop) colors.onPrimary else colors.onSurfaceVariant
    Row(
        modifier = modifier
            .background(color = background, shape = CircleShape)
            .clip(CircleShape)
            .toggleable(value = fullDevelop, role = Role.Switch, onValueChange = onToggle)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (fullDevelop) Icons.Outlined.RawOn else Icons.Outlined.RawOff,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = stringResource(Res.string.raw_full_develop),
            style = MaterialTheme.typography.bodyMedium,
            color = contentColor,
        )
    }
}
