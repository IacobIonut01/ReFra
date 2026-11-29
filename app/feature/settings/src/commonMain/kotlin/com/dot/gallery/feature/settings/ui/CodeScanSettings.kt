/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.Position
import com.dot.gallery.core.SettingsEntity
import com.dot.gallery.core.ui.components.PreferenceOption
import com.dot.gallery.core.ui.components.SettingsItem
import com.dot.gallery.core.ui.components.SwitchPreferenceDetailScreen
import com.dot.gallery.core.ui.settings.rememberPreference
import com.dot.gallery.domain.settings.CODE_SCAN_GROUP_LINEAR
import com.dot.gallery.domain.settings.CODE_SCAN_GROUP_MATRIX
import com.dot.gallery.domain.settings.CODE_SCAN_GROUP_PRODUCT
import com.dot.gallery.domain.settings.CODE_SCAN_GROUP_QR
import com.dot.gallery.domain.settings.CODE_SCAN_MODE_AUTO
import com.dot.gallery.domain.settings.CODE_SCAN_MODE_ON_TAP
import com.dot.gallery.domain.settings.SettingsKeys
import com.dot.gallery.feature.settings.generated.resources.Res
import com.dot.gallery.feature.settings.generated.resources.code_scan_description
import com.dot.gallery.feature.settings.generated.resources.code_scan_header
import com.dot.gallery.feature.settings.generated.resources.code_scan_mode_auto
import com.dot.gallery.feature.settings.generated.resources.code_scan_mode_auto_summary
import com.dot.gallery.feature.settings.generated.resources.code_scan_mode_description
import com.dot.gallery.feature.settings.generated.resources.code_scan_mode_on_tap
import com.dot.gallery.feature.settings.generated.resources.code_scan_mode_on_tap_summary
import com.dot.gallery.feature.settings.generated.resources.code_scan_mode_title
import com.dot.gallery.feature.settings.generated.resources.code_scan_options_summary
import com.dot.gallery.feature.settings.generated.resources.code_scan_options_summary_off
import com.dot.gallery.feature.settings.generated.resources.code_scan_options_title
import com.dot.gallery.feature.settings.generated.resources.code_scan_title
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_description
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_linear
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_linear_summary
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_matrix
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_matrix_summary
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_none
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_product
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_product_summary
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_qr
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_qr_summary
import com.dot.gallery.feature.settings.generated.resources.code_scan_types_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal const val DETAIL_CODE_SCAN = "code_scan"

private data class CodeGroup(val key: String, val title: StringResource, val summary: StringResource)

private val codeGroups = listOf(
    CodeGroup(CODE_SCAN_GROUP_QR, Res.string.code_scan_types_qr, Res.string.code_scan_types_qr_summary),
    CodeGroup(CODE_SCAN_GROUP_MATRIX, Res.string.code_scan_types_matrix, Res.string.code_scan_types_matrix_summary),
    CodeGroup(CODE_SCAN_GROUP_PRODUCT, Res.string.code_scan_types_product, Res.string.code_scan_types_product_summary),
    CodeGroup(CODE_SCAN_GROUP_LINEAR, Res.string.code_scan_types_linear, Res.string.code_scan_types_linear_summary),
)

/**
 * The "Codes in photos" section of Settings > Media viewer: one row opening the combined
 * QR code and barcode options page. Its summary reflects the switch, scan mode and code types.
 */
@Composable
internal fun rememberCodeScanSettings(onDetailClick: (String) -> Unit): List<SettingsEntity> {
    val enabled by rememberPreference(SettingsKeys.codeScanEnabled)
    val mode by rememberPreference(SettingsKeys.codeScanMode)
    val groups by rememberPreference(SettingsKeys.codeScanFormats)

    val header = stringResource(Res.string.code_scan_header)
    val title = stringResource(Res.string.code_scan_options_title)
    val offSummary = stringResource(Res.string.code_scan_options_summary_off)
    val modeSummary = stringResource(
        if (mode == CODE_SCAN_MODE_ON_TAP) Res.string.code_scan_mode_on_tap else Res.string.code_scan_mode_auto
    )
    val groupTitles = codeGroups.map { it.key to stringResource(it.title) }
    val noneLabel = stringResource(Res.string.code_scan_types_none)
    val typesSummary = groupTitles.filter { it.first in groups }.joinToString(", ") { it.second }.ifEmpty { noneLabel }
    val summary = if (enabled) {
        stringResource(Res.string.code_scan_options_summary, modeSummary, typesSummary)
    } else {
        offSummary
    }

    return remember(enabled, header, title, summary) {
        listOf(
            SettingsEntity.Header(title = header),
            SettingsEntity.Preference(
                title = title,
                icon = Icons.Outlined.QrCodeScanner,
                summary = summary,
                onClick = { onDetailClick(DETAIL_CODE_SCAN) },
                screenPosition = Position.Alone,
            )
        )
    }
}

/** Detail screen for the section; returns false for keys it does not own. */
@Composable
internal fun CodeScanSettingsDetail(detailKey: String?): Boolean {
    when (detailKey) {
        DETAIL_CODE_SCAN -> {
            var enabled by rememberPreference(SettingsKeys.codeScanEnabled)
            var mode by rememberPreference(SettingsKeys.codeScanMode)
            var groups by rememberPreference(SettingsKeys.codeScanFormats)

            val autoLabel = stringResource(Res.string.code_scan_mode_auto)
            val autoSummary = stringResource(Res.string.code_scan_mode_auto_summary)
            val tapLabel = stringResource(Res.string.code_scan_mode_on_tap)
            val tapSummary = stringResource(Res.string.code_scan_mode_on_tap_summary)
            val modeOptions = listOf(
                PreferenceOption(CODE_SCAN_MODE_AUTO, autoLabel, mode != CODE_SCAN_MODE_ON_TAP, autoSummary),
                PreferenceOption(CODE_SCAN_MODE_ON_TAP, tapLabel, mode == CODE_SCAN_MODE_ON_TAP, tapSummary),
            )

            SwitchPreferenceDetailScreen(
                title = stringResource(Res.string.code_scan_options_title),
                switchLabel = stringResource(Res.string.code_scan_title),
                isChecked = enabled,
                onCheckedChange = { enabled = it },
                description = stringResource(Res.string.code_scan_description),
                customContent = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                    ) {
                        HubSectionLabel(
                            title = stringResource(Res.string.code_scan_mode_title),
                            description = stringResource(Res.string.code_scan_mode_description),
                        )
                        modeOptions.forEachIndexed { index, option ->
                            SettingsItem(
                                item = SettingsEntity.Preference(
                                    title = option.label,
                                    summary = option.description,
                                    onClick = { mode = option.value },
                                    screenPosition = if (index == 0) Position.Top else Position.Bottom,
                                ),
                                customTrailingContent = {
                                    RadioButton(
                                        selected = option.isSelected,
                                        onClick = { mode = option.value },
                                    )
                                }
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        HubSectionLabel(
                            title = stringResource(Res.string.code_scan_types_title),
                            description = stringResource(Res.string.code_scan_types_description),
                        )
                        codeGroups.forEachIndexed { index, group ->
                            SettingsItem(
                                item = SettingsEntity.SwitchPreference(
                                    title = stringResource(group.title),
                                    summary = stringResource(group.summary),
                                    isChecked = group.key in groups,
                                    onCheck = { checked ->
                                        groups = if (checked) groups + group.key else groups - group.key
                                    },
                                    screenPosition = when (index) {
                                        0 -> Position.Top
                                        codeGroups.lastIndex -> Position.Bottom
                                        else -> Position.Middle
                                    },
                                )
                            )
                        }
                    }
                },
            )
        }
        else -> return false
    }
    return true
}
