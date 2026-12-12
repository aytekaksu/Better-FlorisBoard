/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.florisboard.lib.snygg.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.florisboard.lib.snygg.SnyggStylesheet
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SnyggSurfaceAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun buttonAcceptsTapsInPaddingButNotMarginOrDisabledState() {
        val stylesheet = SnyggStylesheet.v2 {
            "action" {
                margin = padding(20.dp)
                padding = padding(16.dp)
            }
        }
        var clicks = 0
        val enabled = mutableStateOf(true)
        compose.setContent {
            ProvideSnyggTheme(rememberSnyggTheme(stylesheet)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(Modifier.testTag("frame")) {
                        SnyggIconButton(onClick = { clicks++ }, elementName = "action", enabled = enabled.value) {
                            Spacer(Modifier.size(56.dp))
                        }
                    }
                }
            }
        }

        val frame = compose.onNodeWithTag("frame")
        // The button spans 20–108 dp in the frame; its content spans 36–92 dp.
        frame.performTouchInput { click(center.copy(x = 10.dp.toPx())) }
        compose.runOnIdle { assertEquals(0, clicks) }
        frame.performTouchInput { click(center.copy(x = 100.dp.toPx())) }
        compose.runOnIdle {
            assertEquals(1, clicks)
            enabled.value = false
        }
        frame.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }
}
