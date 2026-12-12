/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings.advanced

import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.patrickgold.florisboard.R
import org.florisboard.lib.compose.ProvideLocalizedResources
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupFilesSelectorAndroidTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun restoreRowsToggleOnlyAvailableClipboardItems() {
        val available = setOf(BackupComponent.CLIPBOARD_TEXT, BackupComponent.CLIPBOARD_VIDEOS)
        val selector = Backup.FilesSelector().apply { resetForRestore(available) }
        val context = compose.activity
        compose.setContent {
            ProvideLocalizedResources(context, R.string.app_name) {
                BackupFilesSelector(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    filesSelector = selector,
                    title = context.getString(R.string.backup_and_restore__restore__files),
                    availableComponents = available,
                )
            }
        }
        fun row(@StringRes id: Int) = compose.onNodeWithText(context.getString(id))
            .performScrollTo().assertIsDisplayed()
        fun selected() = compose.runOnIdle { selector.snapshot() }

        row(R.string.backup_and_restore__back_up__files_clipboard_history__clipboard_image_items)
            .assertIsNotEnabled().performTouchInput { click() }
        assertEquals(emptySet<BackupComponent>(), selected())
        row(R.string.backup_and_restore__back_up__files_clipboard_history__clipboard_text_items).performClick()
        assertEquals(setOf(BackupComponent.CLIPBOARD_TEXT), selected())
        row(R.string.backup_and_restore__back_up__files_clipboard_history).performClick()
        assertEquals(available, selected())
        row(R.string.backup_and_restore__back_up__files_clipboard_history).performClick()
        assertEquals(emptySet<BackupComponent>(), selected())
        row(R.string.backup_and_restore__back_up__files_clipboard_history__clipboard_video_items).performClick()
        assertEquals(setOf(BackupComponent.CLIPBOARD_VIDEOS), selected())
    }
}
