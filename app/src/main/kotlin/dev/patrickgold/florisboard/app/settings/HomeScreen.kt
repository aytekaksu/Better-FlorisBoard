/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SentimentSatisfiedAlt
import androidx.compose.material.icons.filled.SmartButton
import androidx.compose.material.icons.filled.Spellcheck
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.util.InputMethodUtils
import dev.patrickgold.jetpref.datastore.model.PreferenceDataEvaluator
import dev.patrickgold.jetpref.datastore.ui.Preference
import org.florisboard.lib.compose.FlorisErrorCard
import org.florisboard.lib.compose.FlorisWarningCard
import org.florisboard.lib.compose.stringRes

@Composable
internal fun <T : Any> RoutePreference(
    route: T,
    @StringRes title: Int,
    icon: ImageVector? = null,
    summary: String? = null,
    enabledIf: PreferenceDataEvaluator = { true },
) {
    val navController = LocalNavController.current
    Preference(
        title = stringRes(title),
        icon = icon,
        summary = summary,
        enabledIf = enabledIf,
        onClick = { navController.navigate(route) },
    )
}

@Composable
fun HomeScreen() = FlorisScreen {
    title = stringRes(R.string.settings__home__title)
    navigationIconVisible = false
    previewFieldVisible = true

    val context = LocalContext.current

    content {
        val isFlorisBoardEnabled by InputMethodUtils.observeIsFlorisboardEnabled(foregroundOnly = true)
        val isFlorisBoardSelected by InputMethodUtils.observeIsFlorisboardSelected(foregroundOnly = true)
        if (!isFlorisBoardEnabled) {
            FlorisErrorCard(
                modifier = Modifier.padding(8.dp),
                showIcon = false,
                text = stringRes(R.string.settings__home__ime_not_enabled),
                onClick = { InputMethodUtils.showImeEnablerActivity(context) },
            )
        } else if (!isFlorisBoardSelected) {
            FlorisWarningCard(
                modifier = Modifier.padding(8.dp),
                showIcon = false,
                text = stringRes(R.string.settings__home__ime_not_selected),
                onClick = { InputMethodUtils.showImePicker(context) },
            )
        }

        RoutePreference(Routes.Settings.Localization, R.string.settings__localization__title, Icons.Default.Language)
        RoutePreference(Routes.Settings.Theme, R.string.settings__theme__title, Icons.Outlined.Palette)
        RoutePreference(Routes.Settings.Keyboard, R.string.settings__keyboard__title, Icons.Outlined.Keyboard)
        RoutePreference(Routes.Settings.Smartbar, R.string.settings__smartbar__title, Icons.Default.SmartButton)
        RoutePreference(Routes.Settings.Typing, R.string.settings__typing__title, Icons.Default.Spellcheck)
        RoutePreference(Routes.Settings.Gestures, R.string.settings__gestures__title, Icons.Default.Gesture)
        RoutePreference(
            Routes.Settings.Clipboard, R.string.settings__clipboard__title,
            Icons.AutoMirrored.Outlined.Assignment,
        )
        RoutePreference(Routes.Settings.Media, R.string.settings__media__title, Icons.Default.SentimentSatisfiedAlt)
        RoutePreference(Routes.Ext.Home, R.string.ext__home__title, Icons.Default.Extension)
        RoutePreference(Routes.Settings.Other, R.string.settings__other__title, Icons.Outlined.Build)
        RoutePreference(Routes.Settings.About, R.string.about__title, Icons.Outlined.Info)
    }
}
