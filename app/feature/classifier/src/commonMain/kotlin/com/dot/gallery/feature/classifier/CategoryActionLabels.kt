/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.classifier

import androidx.compose.runtime.Composable
import com.dot.gallery.feature.classifier.generated.resources.Res
import com.dot.gallery.feature.classifier.generated.resources.category_remove_from_category
import org.jetbrains.compose.resources.stringResource

/** Label of the selection-bar action that removes the selected photos from the category being viewed. */
@Composable
fun categoryRemoveFromCategoryLabel(): String = stringResource(Res.string.category_remove_from_category)
