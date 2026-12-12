/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings.gestures

import androidx.compose.runtime.Composable
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.EnumSetting
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.jetpref.datastore.model.PreferenceDataEvaluator
import dev.patrickgold.jetpref.datastore.ui.DialogSliderPreference
import dev.patrickgold.jetpref.datastore.ui.ExperimentalJetPrefDatastoreUi
import dev.patrickgold.jetpref.datastore.ui.PreferenceGroup
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import org.florisboard.lib.compose.stringRes

@OptIn(ExperimentalJetPrefDatastoreUi::class)
@Composable
fun GesturesScreen() = FlorisScreen {
    title = stringRes(R.string.settings__gestures__title)
    previewFieldVisible = true

    content {
        PreferenceGroup(title = stringRes(R.string.pref__glide__title)) {
            SwitchPreference(
                prefs.glide.enabled,
                title = stringRes(R.string.pref__glide__enabled__label),
                summary = stringRes(R.string.pref__glide__enabled__summary),
            )
            SwitchPreference(
                prefs.glide.sensitive,
                title = stringRes(R.string.pref__glide__sensitive__label),
                summary = stringRes(R.string.pref__glide__sensitive__summary),
                enabledIf = { prefs.glide.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.glide.showTrail,
                title = stringRes(R.string.pref__glide__show_trail__label),
                summary = stringRes(R.string.pref__glide__show_trail__summary),
                enabledIf = { prefs.glide.enabled isEqualTo true },
            )
            DialogSliderPreference(
                prefs.glide.trailDuration,
                title = stringRes(R.string.pref__glide_trail_fade_duration),
                valueLabel = { stringRes(R.string.unit__milliseconds__symbol, "v" to it) },
                min = 0,
                max = 500,
                stepIncrement = 10,
                enabledIf = { prefs.glide.enabled isEqualTo true && prefs.glide.showTrail isEqualTo true },
            )
            SwitchPreference(
                prefs.glide.showPreview,
                title = stringRes(R.string.pref__glide__show_preview),
                enabledIf = { prefs.glide.enabled isEqualTo true },
            )
            DialogSliderPreference(
                prefs.glide.previewRefreshDelay,
                title = stringRes(R.string.pref__glide_preview_refresh_delay),
                valueLabel = { stringRes(R.string.unit__milliseconds__symbol, "v" to it) },
                min = 50,
                max = 500,
                stepIncrement = 25,
                enabledIf = { prefs.glide.enabled isEqualTo true && prefs.glide.showPreview isEqualTo true },
            )
            SwitchPreference(
                prefs.glide.immediateBackspaceDeletesWord,
                title = stringRes(R.string.pref__glide__immediate_backspace_deletes_word__label),
                summary = stringRes(R.string.pref__glide__immediate_backspace_deletes_word__summary),
                enabledIf = { prefs.glide.enabled isEqualTo true },
            )
        }

        val gestures = prefs.gestures
        val glideDisabled: PreferenceDataEvaluator = { prefs.glide.enabled isEqualTo false }
        PreferenceGroup(title = stringRes(R.string.pref__gestures__general_title)) {
            EnumSetting(
                gestures.swipeActivationArea, R.string.pref__gestures__swipe_activation_area__label,
                enabledIf = glideDisabled,
            )
            EnumSetting(
                gestures.swipeUp, R.string.pref__gestures__swipe_up__label,
                variant = "general", enabledIf = glideDisabled,
            )
            EnumSetting(
                gestures.swipeDown, R.string.pref__gestures__swipe_down__label,
                variant = "general", enabledIf = glideDisabled,
            )
            EnumSetting(
                gestures.swipeLeft, R.string.pref__gestures__swipe_left__label,
                variant = "general", enabledIf = glideDisabled,
            )
            EnumSetting(
                gestures.swipeRight, R.string.pref__gestures__swipe_right__label,
                variant = "general", enabledIf = glideDisabled,
            )
        }

        PreferenceGroup(title = stringRes(R.string.pref__gestures__space_bar_title)) {
            EnumSetting(gestures.spaceBarSwipeUp, R.string.pref__gestures__space_bar_swipe_up__label, "general")
            EnumSetting(gestures.spaceBarSwipeLeft, R.string.pref__gestures__space_bar_swipe_left__label, "general")
            EnumSetting(gestures.spaceBarSwipeRight, R.string.pref__gestures__space_bar_swipe_right__label, "general")
            EnumSetting(gestures.spaceBarLongPress, R.string.pref__gestures__space_bar_long_press__label, "general")
        }

        PreferenceGroup(title = stringRes(R.string.pref__gestures__other_title)) {
            EnumSetting(
                gestures.deleteKeySwipeLeft, R.string.pref__gestures__delete_key_swipe_left__label,
                variant = "deleteSwipe",
            )
            EnumSetting(
                gestures.deleteKeyLongPress, R.string.pref__gestures__delete_key_long_press__label,
                variant = "deleteLongPress",
            )
            DialogSliderPreference(
                gestures.swipeVelocityThreshold,
                title = stringRes(R.string.pref__gestures__swipe_velocity_threshold__label),
                valueLabel = { stringRes(R.string.unit__display_pixel_per_seconds__symbol, "v" to it) },
                min = 400,
                max = 4000,
                stepIncrement = 100,
            )
            DialogSliderPreference(
                gestures.swipeDistanceThreshold,
                title = stringRes(R.string.pref__gestures__swipe_distance_threshold__label),
                valueLabel = { stringRes(R.string.unit__display_pixel__symbol, "v" to it) },
                min = 12,
                max = 72,
                stepIncrement = 1,
            )
        }
    }
}
