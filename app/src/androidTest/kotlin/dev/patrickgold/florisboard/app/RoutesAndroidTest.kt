/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.patrickgold.florisboard.app

import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.patrickgold.florisboard.ApplicationBootstrapState
import dev.patrickgold.florisboard.FlorisApplication
import dev.patrickgold.florisboard.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.florisboard.lib.compose.ProvideLocalizedResources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoutesAndroidTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun extensionLinkSelectsCategoryAndShowsStoreOnlyWhenRequested() {
        val app = ApplicationProvider.getApplicationContext<FlorisApplication>()
        val state = runBlocking {
            withTimeout(20_000L) { app.applicationBootstrapState.first { it != ApplicationBootstrapState.LOADING } }
        }
        assertEquals(ApplicationBootstrapState.READY, state)
        lateinit var navigation: NavHostController
        composeRule.setContent {
            val controller = rememberNavController()
            navigation = controller
            ProvideLocalizedResources(app, R.string.app_name) {
                MaterialTheme {
                    CompositionLocalProvider(LocalNavController provides controller) {
                        Routes.AppNavHost(Modifier, controller, Routes.Settings.Home::class)
                    }
                }
            }
        }

        fun row(@StringRes label: Int) = composeRule.onNodeWithText(app.getString(label))
        row(R.string.ext__home__title).performScrollTo().performClick()
        row(R.string.ext__list__ext_theme).performScrollTo().performClick()
        row(R.string.ext__list__ext_theme).assertIsDisplayed()
        row(R.string.ext__home__visit_store).assertDoesNotExist()

        val link = Intent(Intent.ACTION_VIEW, Uri.parse("ui://florisboard/ext/list/EXT_KEYBOARD?showUpdate=true"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        composeRule.runOnIdle { assertTrue(navigation.handleDeepLink(link)) }
        row(R.string.ext__list__ext_keyboard).assertIsDisplayed()
        row(R.string.ext__list__ext_theme).assertDoesNotExist()
        row(R.string.ext__home__visit_store).assertIsDisplayed()
    }
}
