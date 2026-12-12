/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.patrickgold.florisboard.ime.text.keyboard

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.patrickgold.florisboard.ApplicationBootstrapState
import dev.patrickgold.florisboard.FlorisApplication
import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import dev.patrickgold.florisboard.ime.keyboard.ComputingEvaluator
import dev.patrickgold.florisboard.ime.keyboard.DefaultComputingEvaluator
import dev.patrickgold.florisboard.ime.keyboard.KeyboardMode
import dev.patrickgold.florisboard.ime.keyboard.LocalKeyboardRowBaseHeight
import dev.patrickgold.florisboard.ime.text.key.KeyType
import dev.patrickgold.florisboard.ime.theme.FlorisImeTheme
import dev.patrickgold.florisboard.ime.window.ImeInsets
import dev.patrickgold.florisboard.ime.window.ImeWindowController
import dev.patrickgold.florisboard.ime.window.LocalWindowController
import dev.patrickgold.jetpref.datastore.jetprefDataStoreOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TextKeyboardDensityAndroidTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun phoneHintsFollowTheDigitAndLeaveOtherKeysUnlabeled() {
        val keys = "0123456789*".map {
            TextKey(TextKeyData(type = KeyType.NUMERIC, code = it.code, label = it.toString()))
        }.toTypedArray()
        val evaluator = object : ComputingEvaluator by DefaultComputingEvaluator {
            override val keyboard = TextKeyboard(arrayOf(keys), KeyboardMode.PHONE, null, null)
        }
        keys.forEach { key ->
            key.compute(evaluator)
            key.computeLabelsAndDrawables(evaluator)
        }
        assertEquals(
            listOf("+", "", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", null),
            keys.map { it.hintedLabel },
        )
    }

    @Test
    fun mountedKeyboardUpdatesVisibleKeysAtFixedPixelSize() {
        val app = composeRule.activity.application as FlorisApplication
        val prefs by jetprefDataStoreOf(FlorisPreferenceModel::class)
        val window = ImeWindowController(prefs, composeRule.activity.lifecycleScope)
        val root = with(Density(1f)) { ImeInsets.Root.of(IntRect(0, 0, 400, 800)) }
        window.updateRootInsets(root)
        runBlocking {
            withTimeout(20_000L) {
                val state = app.applicationBootstrapState.first { it != ApplicationBootstrapState.LOADING }
                assertEquals(ApplicationBootstrapState.READY, state)
                window.activeWindowSpec.first { it.constraints.rootBounds == root.boundsDp }
            }
        }

        val row = "abc".map { TextKey(TextKeyData(code = it.code, label = it.toString())) }.toTypedArray()
        val evaluator = object : ComputingEvaluator by DefaultComputingEvaluator {
            override val keyboard = TextKeyboard(arrayOf(row), KeyboardMode.CHARACTERS, null, null)
        }
        row.forEach {
            it.compute(evaluator)
            it.computeLabelsAndDrawables(evaluator)
        }
        var scale by mutableFloatStateOf(1f)
        var frame = IntSize.Zero
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowController provides window,
                LocalKeyboardRowBaseHeight provides 50.dp,
                LocalDensity provides Density(scale),
            ) {
                FlorisImeTheme {
                    TextKeyboardLayout(
                        modifier = Modifier.requiredSize((400 / scale).dp, (160 / scale).dp)
                            .onSizeChanged { frame = it },
                        evaluator = evaluator,
                    )
                }
            }
        }

        // The middle key stays centered at x=200. Its 2 dp side margins widen as the row gets taller.
        composeRule.runOnIdle {
            assertEquals(IntSize(400, 160), frame)
            assertEquals(36f, row[1].visibleBounds.width, 0.01f)
            assertEquals(46f, row[1].visibleBounds.height, 0.01f)
            assertSame(row[1], evaluator.keyboard.getVisibleKeyForPos(183f, 30f))
            assertNull(evaluator.keyboard.getVisibleKeyForPos(200f, 80f))
            scale = 2f
        }
        composeRule.runOnIdle {
            assertEquals(IntSize(400, 160), frame)
            assertEquals(32f, row[1].visibleBounds.width, 0.01f)
            assertEquals(92f, row[1].visibleBounds.height, 0.01f)
            assertNull(evaluator.keyboard.getVisibleKeyForPos(183f, 30f))
            assertSame(row[1], evaluator.keyboard.getVisibleKeyForPos(200f, 80f))
        }
    }
}
