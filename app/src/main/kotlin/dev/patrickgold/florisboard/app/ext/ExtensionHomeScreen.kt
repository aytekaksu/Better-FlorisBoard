/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.ext

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.app.settings.RoutePreference
import dev.patrickgold.florisboard.extensionManager
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import org.florisboard.lib.compose.stringRes

@Composable
fun ExtensionHomeScreen(updatesOnly: Boolean = false) = FlorisScreen {
    title = stringRes(if (updatesOnly) R.string.ext__check_updates__title else R.string.ext__home__title)
    previewFieldVisible = false

    val context = LocalContext.current
    val navController = LocalNavController.current
    val extensionManager by context.extensionManager()
    val extensionIndex by extensionManager.extensions.collectAsState()

    content {
        if (!updatesOnly) {
            ImportExtensionBox(navController)
        }
        UpdateBox(extensionIndex = extensionIndex)
        if (updatesOnly) return@content

        @Composable
        fun ExtensionList(type: ExtensionListScreenType, icon: ImageVector) {
            RoutePreference(Routes.Ext.List(type, showUpdate = false), type.titleResId, icon)
        }

        ExtensionList(ExtensionListScreenType.EXT_THEME, Icons.Default.Palette)
        ExtensionList(ExtensionListScreenType.EXT_KEYBOARD, Icons.Default.Keyboard)
        ExtensionList(ExtensionListScreenType.EXT_LANGUAGEPACK, Icons.Default.Language)
    }
}
