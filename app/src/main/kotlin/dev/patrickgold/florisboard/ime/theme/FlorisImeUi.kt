/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.theme

import androidx.annotation.StringRes
import dev.patrickgold.florisboard.R

/** Enum names determine the Snygg selectors saved in theme stylesheets. */
@Suppress("ktlint:standard:property-naming")
enum class FlorisImeUi(@param:StringRes val resId: Int) {
    Root(R.string.snygg__rule_element__root),
    Window(R.string.snygg__rule_element__window),
    WindowInner(R.string.snygg__rule_element__window_inner),
    WindowMoveHandle(R.string.snygg__rule_element__window_move_handle),
    WindowResizeAction(R.string.snygg__rule_element__window_resize_action),
    WindowResizeHandle(R.string.snygg__rule_element__window_resize_handle),
    WindowResizeOverlayFixed(R.string.snygg__rule_element__window_resize_overlay_fixed),
    FloatingDockToFixedIndicator(R.string.snygg__rule_element__floating_dock_to_fixed_indicator),

    Key(R.string.snygg__rule_element__key),
    KeyIcon(R.string.snygg__rule_element__key_icon),
    KeyHint(R.string.snygg__rule_element__key_hint),
    KeyPopupBox(R.string.snygg__rule_element__key_popup_box),
    KeyPopupElement(R.string.snygg__rule_element__key_popup_element),
    KeyPopupExtendedIndicator(R.string.snygg__rule_element__key_popup_extended_indicator),

    ClipboardHeader(R.string.snygg__rule_element__clipboard_header),
    ClipboardHeaderButton(R.string.snygg__rule_element__clipboard_header_button),
    ClipboardHeaderText(R.string.snygg__rule_element__clipboard_header_text),
    ClipboardSubheader(R.string.snygg__rule_element__clipboard_subheader),
    ClipboardContent(R.string.snygg__rule_element__clipboard_content),
    ClipboardFilterRow(R.string.snygg__rule_element__clipboard_filter_row),
    ClipboardFilterChip(R.string.snygg__rule_element__clipboard_filter_chip),
    ClipboardFilterChipIcon(R.string.snygg__rule_element__clipboard_filter_chip_icon),
    ClipboardFilterChipText(R.string.snygg__rule_element__clipboard_filter_chip_text),
    ClipboardGrid(R.string.snygg__rule_element__clipboard_grid),
    ClipboardItem(R.string.snygg__rule_element__clipboard_item),
    ClipboardItemDescription(R.string.snygg__rule_element__clipboard_item_description),
    ClipboardItemPopup(R.string.snygg__rule_element__clipboard_item_popup),
    ClipboardItemTimestamp(R.string.snygg__rule_element__clipboard_item_timestamp),
    ClipboardItemActions(R.string.snygg__rule_element__clipboard_item_actions),
    ClipboardItemAction(R.string.snygg__rule_element__clipboard_item_action),
    ClipboardItemActionIcon(R.string.snygg__rule_element__clipboard_item_action_icon),
    ClipboardItemActionText(R.string.snygg__rule_element__clipboard_item_action_text),
    ClipboardClearAllDialog(R.string.snygg__rule_element__clipboard_clear_all_dialog),
    ClipboardClearAllDialogMessage(R.string.snygg__rule_element__clipboard_clear_all_dialog_message),
    ClipboardClearAllDialogButtons(R.string.snygg__rule_element__clipboard_clear_all_dialog_buttons),
    ClipboardClearAllDialogButton(R.string.snygg__rule_element__clipboard_clear_all_dialog_button),
    ClipboardHistoryDisabledTitle(R.string.snygg__rule_element__clipboard_history_disabled_title),
    ClipboardHistoryDisabledMessage(R.string.snygg__rule_element__clipboard_history_disabled_message),
    ClipboardHistoryDisabledButton(R.string.snygg__rule_element__clipboard_history_disabled_button),
    ClipboardHistoryLockedTitle(R.string.snygg__rule_element__clipboard_history_locked_title),
    ClipboardHistoryLockedMessage(R.string.snygg__rule_element__clipboard_history_locked_message),

    ExtractedLandscapeInputLayout(R.string.snygg__rule_element__extracted_landscape_input_layout),
    ExtractedLandscapeInputField(R.string.snygg__rule_element__extracted_landscape_input_field),
    ExtractedLandscapeInputAction(R.string.snygg__rule_element__extracted_landscape_input_action),

    GlideTrail(R.string.snygg__rule_element__glide_trail),

    IncognitoModeIndicator(R.string.snygg__rule_element__incognito_mode_indicator),

    InlineAutofillChip(R.string.snygg__rule_element__inline_autofill_chip),

    Media(R.string.snygg__rule_element__media),

    MediaEmojiSubheader(R.string.snygg__rule_element__media_emoji_subheader),
    MediaEmojiKey(R.string.snygg__rule_element__media_emoji_key),
    MediaEmojiKeyPopupBox(R.string.snygg__rule_element__media_emoji_key_popup_box),
    MediaEmojiKeyPopupElement(R.string.snygg__rule_element__media_emoji_key_popup_element),
    MediaEmojiKeyPopupExtendedIndicator(R.string.snygg__rule_element__media_emoji_key_popup_extended_indicator),
    MediaEmojiTab(R.string.snygg__rule_element__media_emoji_tab),

    MediaBottomRow(R.string.snygg__rule_element__media_bottom_row),
    MediaBottomRowButton(R.string.snygg__rule_element__media_bottom_row_button),

    OneHandedPanel(R.string.snygg__rule_element__one_handed_panel),
    OneHandedPanelButton(R.string.snygg__rule_element__one_handed_panel_button),

    Smartbar(R.string.snygg__rule_element__smartbar),
    SmartbarSharedActionsRow(R.string.snygg__rule_element__smartbar_shared_actions_row),
    SmartbarSharedActionsToggle(R.string.snygg__rule_element__smartbar_shared_actions_toggle),
    SmartbarSharedActionsToggleIcon(R.string.snygg__rule_element__smartbar_shared_actions_toggle_icon),
    SmartbarExtendedActionsRow(R.string.snygg__rule_element__smartbar_extended_actions_row),
    SmartbarExtendedActionsToggle(R.string.snygg__rule_element__smartbar_extended_actions_toggle),
    SmartbarExtendedActionsToggleIcon(R.string.snygg__rule_element__smartbar_extended_actions_toggle_icon),
    SmartbarActionKey(R.string.snygg__rule_element__smartbar_action_key),
    SmartbarActionKeyIcon(R.string.snygg__rule_element__smartbar_action_key_icon),
    SmartbarActionKeyText(R.string.snygg__rule_element__smartbar_action_key_text),

    SmartbarActionTile(R.string.snygg__rule_element__smartbar_action_tile),
    SmartbarActionTileIcon(R.string.snygg__rule_element__smartbar_action_tile_icon),
    SmartbarActionTileText(R.string.snygg__rule_element__smartbar_action_tile_text),
    SmartbarActionsOverflow(R.string.snygg__rule_element__smartbar_actions_overflow),
    SmartbarActionsOverflowCustomizeButton(R.string.snygg__rule_element__smartbar_actions_overflow_customize_button),

    SmartbarActionsEditor(R.string.snygg__rule_element__smartbar_actions_editor),
    SmartbarActionsEditorHeader(R.string.snygg__rule_element__smartbar_actions_editor_header),
    SmartbarActionsEditorHeaderButton(R.string.snygg__rule_element__smartbar_actions_editor_header_button),
    SmartbarActionsEditorSubheader(R.string.snygg__rule_element__smartbar_actions_editor_subheader),
    SmartbarActionsEditorTileGrid(R.string.snygg__rule_element__smartbar_actions_editor_tile_grid),
    SmartbarActionsEditorTile(R.string.snygg__rule_element__smartbar_actions_editor_tile),
    SmartbarActionsEditorTileIcon(R.string.snygg__rule_element__smartbar_actions_editor_tile_icon),
    SmartbarActionsEditorTileText(R.string.snygg__rule_element__smartbar_actions_editor_tile_text),

    SmartbarCandidatesRow(R.string.snygg__rule_element__smartbar_candidates_row),
    SmartbarCandidateWord(R.string.snygg__rule_element__smartbar_candidate_word),
    SmartbarCandidateWordText(R.string.snygg__rule_element__smartbar_candidate_word_text),
    SmartbarCandidateWordSecondaryText(R.string.snygg__rule_element__smartbar_candidate_word_secondary_text),
    SmartbarCandidateClip(R.string.snygg__rule_element__smartbar_candidate_clip),
    SmartbarCandidateClipIcon(R.string.snygg__rule_element__smartbar_candidate_clip_icon),
    SmartbarCandidateClipText(R.string.snygg__rule_element__smartbar_candidate_clip_text),
    SmartbarCandidateSpacer(R.string.snygg__rule_element__smartbar_candidate_spacer),

    SubtypePanel(R.string.snygg__rule_element__subtype_panel),
    SubtypePanelHeader(R.string.snygg__rule_element__subtype_panel_header),
    SubtypePanelList(R.string.snygg__rule_element__subtype_panel_list),
    SubtypePanelListItem(R.string.snygg__rule_element__subtype_panel_list_item),
    SubtypePanelListItemIconLeading(R.string.snygg__rule_element__subtype_panel_list_item_icon_leading),
    SubtypePanelListItemText(R.string.snygg__rule_element__subtype_panel_list_item_text),
    ;

    val elementName = buildString {
        name.forEachIndexed { index, character ->
            if (index > 0 && character.isUpperCase()) append('-')
            append(character.lowercaseChar())
        }
    }

    companion object {
        val elementNames by lazy { entries.map { it.elementName } }

        val elementNamesToOrdinals by lazy { entries.associate { it.elementName to it.ordinal } }

        val elementNamesToTranslation by lazy {
            buildMap {
                put("defines", R.string.snygg__rule_annotation__defines)
                put("font", R.string.snygg__rule_annotation__font)
                FlorisImeUi.entries.associateTo(this) { it.elementName to it.resId }
            }
        }
    }

    object Attr {
        const val Code = "code"
        const val Mode = "mode"
        const val ShiftState = "shiftstate"
        const val WindowMode = "windowmode"
    }
}
