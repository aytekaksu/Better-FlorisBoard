/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app

import androidx.compose.ui.graphics.Color
import dev.patrickgold.florisboard.app.settings.theme.DisplayKbdAfterDialogs
import dev.patrickgold.florisboard.app.settings.theme.SnyggLevel
import dev.patrickgold.florisboard.ime.clipboard.ClipboardSyncBehavior
import dev.patrickgold.florisboard.ime.core.DisplayLanguageNamesIn
import dev.patrickgold.florisboard.ime.input.HapticVibrationMode
import dev.patrickgold.florisboard.ime.input.InputFeedbackActivationMode
import dev.patrickgold.florisboard.ime.keyboard.IncognitoMode
import dev.patrickgold.florisboard.ime.keyboard.SpaceBarMode
import dev.patrickgold.florisboard.ime.landscapeinput.LandscapeInputUiMode
import dev.patrickgold.florisboard.ime.media.emoji.EmojiSkinTone
import dev.patrickgold.florisboard.ime.smartbar.CandidatesDisplayMode
import dev.patrickgold.florisboard.ime.smartbar.ExtendedActionsPlacement
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickAction
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickActionArrangement
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickActionJsonConfig
import dev.patrickgold.florisboard.ime.text.gestures.SwipeAction
import dev.patrickgold.florisboard.ime.text.key.KeyHintMode
import dev.patrickgold.florisboard.ime.text.key.UtilityKeyAction
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.ThemeMode
import dev.patrickgold.jetpref.datastore.jetprefDataStoreOf
import dev.patrickgold.jetpref.datastore.runtime.DataStoreReader
import dev.patrickgold.jetpref.datastore.runtime.DataStoreWriter
import dev.patrickgold.jetpref.datastore.runtime.ImportStrategy
import dev.patrickgold.jetpref.material.ui.ColorRepresentation
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.florisboard.lib.color.DEFAULT_GREEN

class FlorisPreferenceMigrationTest :
    FunSpec({
        test("minimum supported lowercase preferences preserve behavior") {
            runTest {
                val fixture = loadedPreferences(
                    """b;advanced__force_private_mode;true""",
                    """s;advanced__settings_theme;"dark"""",
                    """s;gestures__swipe_up;"shift"""",
                    """s;theme__mode;"always_night"""",
                )

                fixture.prefs.suggestion.incognitoMode.get() shouldBe IncognitoMode.FORCE_ON
                fixture.prefs.other.settingsTheme.get() shouldBe AppTheme.DARK
                fixture.prefs.gestures.swipeUp.get() shouldBe SwipeAction.SHIFT
                fixture.prefs.theme.mode.get() shouldBe ThemeMode.ALWAYS_NIGHT
                fixture.exportedKeys() shouldContainExactlyInAnyOrder setOf(
                    "suggestion__incognito_mode",
                    "other__settings_theme",
                    "gestures__swipe_up",
                    "theme__mode",
                )
            }
        }

        test("every retained lowercase enum selector loads a real enum value") {
            runTest {
                legacyLowercaseEnums.forEach { (key, value, expected) ->
                    val fixture = loadedPreferences("""s;$key;"$value"""")
                    val migratedValue = fixture.prefs.declaredPreferenceEntries
                        .entries
                        .single { it.key.key == key }
                        .value
                        .getOrNull()
                    val exportedKeys = fixture.exportedKeys()

                    withClue(key) {
                        migratedValue shouldBe expected
                        exportedKeys shouldBe setOf(key)
                    }
                }
            }
        }

        test("retired spell checker preferences do not survive import") {
            runTest {
                val fixture = loadedPreferences(
                    """s;spelling__language_mode;"use_keyboard_subtypes"""",
                    """b;devtools__show_spelling_overlay;true""",
                    """b;correction__auto_capitalization;false""",
                )

                fixture.prefs.correction.autoCapitalization.get() shouldBe false
                fixture.exportedKeys() shouldBe setOf("correction__auto_capitalization")
            }
        }

        test("disabled legacy private mode does not override the current default") {
            runTest {
                val fixture = loadedPreferences("""b;advanced__force_private_mode;false""")

                fixture.prefs.suggestion.incognitoMode.getOrNull() shouldBe null
                fixture.prefs.suggestion.incognitoMode.get() shouldBe IncognitoMode.DYNAMIC_ON_OFF
                fixture.exportedKeys() shouldBe emptySet()
            }
        }

        test("legacy input feedback booleans retain their meaning") {
            runTest {
                val fixture = loadedPreferences(
                    """b;input_feedback__audio_ignore_system_settings;true""",
                    """b;input_feedback__haptic_ignore_system_settings;false""",
                    """b;input_feedback__haptic_use_vibrator;false""",
                )

                fixture.prefs.inputFeedback.audioActivationMode.get() shouldBe
                    InputFeedbackActivationMode.IGNORE_SYSTEM_SETTINGS
                fixture.prefs.inputFeedback.hapticActivationMode.get() shouldBe
                    InputFeedbackActivationMode.RESPECT_SYSTEM_SETTINGS
                fixture.prefs.inputFeedback.hapticVibrationMode.get() shouldBe
                    HapticVibrationMode.USE_HAPTIC_FEEDBACK_INTERFACE
                fixture.exportedKeys() shouldContainExactlyInAnyOrder setOf(
                    "input_feedback__audio_activation_mode",
                    "input_feedback__haptic_activation_mode",
                    "input_feedback__haptic_vibration_mode",
                )
            }
        }

        test("legacy media and space-bar preferences retain their meaning") {
            runTest {
                val fixture = loadedPreferences(
                    """s;media__emoji_preferred_skin_tone;"medium_dark_skin_tone"""",
                    """b;keyboard__space_bar_language_display_enabled;false""",
                )

                fixture.prefs.emoji.preferredSkinTone.get() shouldBe EmojiSkinTone.MEDIUM_DARK_SKIN_TONE
                fixture.prefs.keyboard.spaceBarMode.get() shouldBe SpaceBarMode.NOTHING
                fixture.exportedKeys() shouldContainExactlyInAnyOrder setOf(
                    "emoji__preferred_skin_tone",
                    "keyboard__space_bar_display_mode",
                )
            }
        }

        test("legacy Material You choices preserve explicit accent behavior") {
            runTest {
                val fixedFixture = loadedPreferences("""b;advanced__use_material_you;false""")
                fixedFixture.prefs.other.accentColor.get() shouldBe DEFAULT_GREEN

                val dynamicFixture = PreferenceFixture()
                dynamicFixture.prefs.other.accentColor.set(DEFAULT_GREEN)
                dynamicFixture.load(
                    raw = encodedPreferences("""b;advanced__use_material_you;true"""),
                    strategy = ImportStrategy.Merge,
                )
                dynamicFixture.prefs.other.accentColor.get() shouldBe Color.Unspecified
            }
        }

        test("empty legacy emoji history stays empty") {
            runTest {
                val fixture = loadedPreferences("""s;media__emoji_recently_used;"  ; ;  """")

                val migrated = fixture.prefs.emoji.historyData.get()
                migrated.recent.size shouldBe 0
            }
        }

        test("legacy emoji history trims and drops blank entries") {
            runTest {
                val fixture = loadedPreferences("""s;media__emoji_recently_used;" alpha ; ; beta """")

                val migrated = fixture.prefs.emoji.historyData.get()
                migrated.recent.size shouldBe 2
                migrated.recent.all { it.value.isNotEmpty() && it.value == it.value.trim() } shouldBe true
            }
        }

        test("legacy clipboard sync booleans retain their meaning") {
            runTest {
                val fixture = loadedPreferences(
                    """b;clipboard__sync_to_floris;false""",
                    """b;clipboard__sync_to_system;true""",
                )

                fixture.prefs.clipboard.syncToFloris.get() shouldBe ClipboardSyncBehavior.NO_EVENTS
                fixture.prefs.clipboard.syncToSystem.get() shouldBe ClipboardSyncBehavior.ALL_EVENTS
            }
        }

        test("legacy Smartbar names retain their one-to-one settings") {
            runTest {
                val betaFixture = loadedPreferences(
                    """b;smartbar__primary_row_flip_toggles;true""",
                    """b;smartbar__action_row_expanded;true""",
                    """b;smartbar__secondary_row_expanded;true""",
                    """s;smartbar__secondary_row_placement;"below_primary"""",
                )

                betaFixture.prefs.smartbar.flipToggles.get() shouldBe true
                betaFixture.prefs.smartbar.sharedActionsExpanded.get() shouldBe true
                betaFixture.prefs.smartbar.extendedActionsExpanded.get() shouldBe true
                betaFixture.prefs.smartbar.extendedActionsPlacement.get() shouldBe
                    ExtendedActionsPlacement.BELOW_CANDIDATES

                val releaseFixture = loadedPreferences(
                    """b;smartbar__primary_actions_expanded;true""",
                    """b;smartbar__secondary_actions_expanded;true""",
                    """s;smartbar__secondary_actions_placement;"OVERLAY_APP_UI"""",
                )

                releaseFixture.prefs.smartbar.sharedActionsExpanded.get() shouldBe true
                releaseFixture.prefs.smartbar.extendedActionsExpanded.get() shouldBe true
                releaseFixture.prefs.smartbar.extendedActionsPlacement.get() shouldBe
                    ExtendedActionsPlacement.OVERLAY_APP_UI
            }
        }

        test("legacy aliases preserve their typed values and final keys") {
            runTest {
                val cases = listOf(
                    "b;smartbar__primary_row_flip_toggles;true" to "b;smartbar__flip_toggles;true",
                    "b;smartbar__action_row_expanded;true" to "b;smartbar__shared_actions_expanded;true",
                    "b;smartbar__primary_actions_expanded;true" to "b;smartbar__shared_actions_expanded;true",
                    "b;smartbar__secondary_row_expanded;true" to "b;smartbar__extended_actions_expanded;true",
                    "b;smartbar__secondary_actions_expanded;true" to "b;smartbar__extended_actions_expanded;true",
                    "i;media__emoji_recently_used_max_size;42" to "i;emoji__history_recent_max_size;42",
                    "s;advanced__accent_color;\"0000000000000000\"" to "s;other__accent_color;\"0000000000000000\"",
                    "s;advanced__settings_language;\"en-US\"" to "s;other__settings_language;\"en-US\"",
                    "b;advanced__show_app_icon;false" to "b;other__show_app_icon;false",
                    "b;advanced__force_incognito_mode_from_dynamic;true" to
                        "b;suggestion__force_incognito_mode_from_dynamic;true",
                    "b;suggestion__clipboard_content_enabled;false" to "b;clipboard__suggestion_enabled;false",
                    "i;suggestion__clipboard_content_timeout;17" to "i;clipboard__suggestion_timeout;17",
                    "i;clipboard__num_history_grid_columns_portrait;3" to
                        "i;clipboard__history_num_grid_columns_portrait;3",
                    "i;clipboard__num_history_grid_columns_landscape;4" to
                        "i;clipboard__history_num_grid_columns_landscape;4",
                    "b;clipboard__clean_up_old;true" to "b;clipboard__history_auto_clean_old_enabled;true",
                    "i;clipboard__clean_up_after;13" to "i;clipboard__history_auto_clean_old_after;13",
                    "b;clipboard__auto_clean_sensitive;true" to
                        "b;clipboard__history_auto_clean_sensitive_enabled;true",
                    "i;clipboard__auto_clean_sensitive_after;11" to
                        "i;clipboard__history_auto_clean_sensitive_after;11",
                    "b;clipboard__limit_history_size;false" to "b;clipboard__history_size_limit_enabled;false",
                    "i;clipboard__max_history_size;123" to "i;clipboard__history_size_limit;123",
                    "b;clipboard__clear_primary_clip_deletes_last_item;false" to
                        "b;clipboard__clear_primary_clip_affects_history_if_unpinned;false",
                    "s;media__emoji_preferred_skin_tone;\"medium_dark_skin_tone\"" to
                        "s;emoji__preferred_skin_tone;\"MEDIUM_DARK_SKIN_TONE\"",
                    "s;advanced__settings_theme;\"dark\"" to "s;other__settings_theme;\"DARK\"",
                    "s;advanced__incognito_mode;\"force_off\"" to "s;suggestion__incognito_mode;\"FORCE_OFF\"",
                )
                for ((legacy, expected) in cases) {
                    val fixture = loadedPreferences(legacy)
                    withClue(legacy.substringBeforeLast(';')) { fixture.exportRaw().trim() shouldBe expected }
                }
                for (key in listOf("keyboard__key_spacing_horizontal", "keyboard__key_spacing_vertical")) {
                    val oldFloat = loadedPreferences("f;$key;1.5")
                    oldFloat.exportedKeys() shouldBe emptySet()
                    val currentInt = loadedPreferences("i;$key;95")
                    currentInt.exportRaw().trim() shouldBe "i;$key;95"
                }
            }
        }

        test("malformed legacy values are dropped") {
            runTest {
                val fixture = loadedPreferences(
                    """s;smartbar__secondary_row_placement;"somewhere_else"""",
                    """b;input_feedback__audio_ignore_system_settings;not-a-boolean""",
                    """i;input_feedback__haptic_ignore_system_settings;1""",
                    """i;clipboard__sync_to_floris;1""",
                    """s;theme__editor_display_colors_as;"unknown"""",
                )

                fixture.prefs.smartbar.extendedActionsPlacement.getOrNull() shouldBe null
                fixture.prefs.inputFeedback.audioActivationMode.getOrNull() shouldBe null
                fixture.prefs.inputFeedback.hapticActivationMode.getOrNull() shouldBe null
                fixture.prefs.clipboard.syncToFloris.getOrNull() shouldBe null
                fixture.prefs.theme.editorColorRepresentation.getOrNull() shouldBe null
                fixture.exportedKeys() shouldBe emptySet()
            }
        }

        test("malformed legacy Smartbar data is dropped without aborting valid siblings") {
            runTest {
                val fixture = loadedPreferences(
                    """s;smartbar__action_arrangement;"not-json"""",
                    """b;correction__auto_capitalization;false""",
                )

                fixture.prefs.smartbar.actionArrangement.getOrNull() shouldBe null
                fixture.prefs.correction.autoCapitalization.get() shouldBe false
                fixture.exportedKeys() shouldBe setOf("correction__auto_capitalization")
            }
        }

        test("Smartbar arrangement migration retains actions and adds required controls") {
            runTest {
                val original = QuickActionArrangement(
                    stickyAction = QuickAction.InsertKey(TextKeyData.COMPACT_LAYOUT_TO_RIGHT),
                    dynamicActions = emptyList(),
                    hiddenActions = emptyList(),
                )
                val rawValue = QuickActionJsonConfig.encodeToString(original)
                val fixture = loadedPreferences(
                    "s;smartbar__action_arrangement;${Json.encodeToString(rawValue)}",
                )

                val migrated = fixture.prefs.smartbar.actionArrangement.get()
                val requiredActions = listOf(
                    TextKeyData.LANGUAGE_SWITCH,
                    TextKeyData.FORWARD_DELETE,
                    TextKeyData.IME_HIDE_UI,
                    TextKeyData.TOGGLE_FLOATING_WINDOW,
                    TextKeyData.TOGGLE_RESIZE_MODE,
                ).map { QuickAction.InsertKey(it) }
                migrated.stickyAction shouldBe QuickAction.InsertKey(TextKeyData.TOGGLE_COMPACT_LAYOUT)
                requiredActions.all { it in migrated } shouldBe true
                migrated.dynamicActions.size shouldBe requiredActions.size
            }
        }

        test("migrated output loads without applying migrations again") {
            runTest {
                val first = loadedPreferences(
                    """s;advanced__incognito_mode;"force_off"""",
                    """s;theme__editor_display_colors_as;"rgba"""",
                    """b;suggestion__clipboard_content_enabled;false""",
                )

                val second = PreferenceFixture()
                second.load(first.exportRaw())

                second.prefs.suggestion.incognitoMode.get() shouldBe IncognitoMode.FORCE_OFF
                second.prefs.clipboard.suggestionEnabled.get() shouldBe false
                second.prefs.theme.editorColorRepresentation.get() shouldBe ColorRepresentation.RGB
                second.exportedKeys() shouldContainExactlyInAnyOrder first.exportedKeys()
            }
        }

        test("legacy HEX8 color display remains HEX") {
            runTest {
                val fixture = loadedPreferences("""s;theme__editor_display_colors_as;"hex8"""")

                fixture.prefs.theme.editorColorRepresentation.get() shouldBe ColorRepresentation.HEX
                fixture.exportedKeys() shouldBe setOf("theme__editor_color_representation")
            }
        }
    })

private suspend fun loadedPreferences(vararg lines: String): PreferenceFixture =
    PreferenceFixture().apply { load(encodedPreferences(*lines)) }

private class PreferenceFixture {
    private val dataStore = jetprefDataStoreOf(FlorisPreferenceModel::class)
    val prefs by dataStore

    suspend fun load(raw: String, strategy: ImportStrategy = ImportStrategy.Erase) {
        dataStore.import(
            strategy = strategy,
            reader = DataStoreReader { raw },
        ).getOrThrow()
    }

    suspend fun exportRaw(): String {
        var raw = ""
        dataStore.export(DataStoreWriter { raw = it }).getOrThrow()
        return raw
    }

    suspend fun exportedKeys(): Set<String> = exportRaw()
        .lineSequence()
        .filterNot(String::isBlank)
        .map { line -> line.substringAfter(';').substringBefore(';') }
        .toSet()
}

private fun encodedPreferences(vararg lines: String): String = lines.joinToString(separator = "\n", postfix = "\n")

private val legacyLowercaseEnums = listOf<Triple<String, String, Enum<*>>>(
    Triple("gestures__swipe_up", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__swipe_down", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__swipe_left", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__swipe_right", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__space_bar_swipe_up", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__space_bar_swipe_left", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__space_bar_swipe_right", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__space_bar_long_press", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__delete_key_swipe_left", "no_action", SwipeAction.NO_ACTION),
    Triple("gestures__delete_key_long_press", "no_action", SwipeAction.NO_ACTION),
    Triple("keyboard__hinted_number_row_mode", "smart_priority", KeyHintMode.SMART_PRIORITY),
    Triple("keyboard__hinted_symbols_mode", "smart_priority", KeyHintMode.SMART_PRIORITY),
    Triple(
        "keyboard__utility_key_action",
        "dynamic_switch_language_emojis",
        UtilityKeyAction.DYNAMIC_SWITCH_LANGUAGE_EMOJIS,
    ),
    Triple("keyboard__landscape_input_ui_mode", "dynamically_show", LandscapeInputUiMode.DYNAMICALLY_SHOW),
    Triple("localization__display_language_names_in", "system_locale", DisplayLanguageNamesIn.SYSTEM_LOCALE),
    Triple("suggestion__display_mode", "dynamic_scrollable", CandidatesDisplayMode.DYNAMIC_SCROLLABLE),
    Triple("theme__mode", "follow_system", ThemeMode.FOLLOW_SYSTEM),
    Triple("theme__editor_display_kbd_after_dialogs", "remember", DisplayKbdAfterDialogs.REMEMBER),
    Triple("theme__editor_level", "advanced", SnyggLevel.ADVANCED),
)
