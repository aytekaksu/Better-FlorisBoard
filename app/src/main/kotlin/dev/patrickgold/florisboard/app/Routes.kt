/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import dev.patrickgold.florisboard.app.devtools.AndroidLocalesScreen
import dev.patrickgold.florisboard.app.devtools.AndroidSettingsScreen
import dev.patrickgold.florisboard.app.devtools.DevtoolsScreen
import dev.patrickgold.florisboard.app.devtools.ExportDebugLogScreen
import dev.patrickgold.florisboard.app.ext.ExtensionEditScreen
import dev.patrickgold.florisboard.app.ext.ExtensionExportScreen
import dev.patrickgold.florisboard.app.ext.ExtensionHomeScreen
import dev.patrickgold.florisboard.app.ext.ExtensionImportScreen
import dev.patrickgold.florisboard.app.ext.ExtensionImportScreenType
import dev.patrickgold.florisboard.app.ext.ExtensionListScreen
import dev.patrickgold.florisboard.app.ext.ExtensionListScreenType
import dev.patrickgold.florisboard.app.ext.ExtensionViewScreen
import dev.patrickgold.florisboard.app.settings.HomeScreen
import dev.patrickgold.florisboard.app.settings.about.AboutScreen
import dev.patrickgold.florisboard.app.settings.about.ProjectLicenseScreen
import dev.patrickgold.florisboard.app.settings.about.ThirdPartyLicensesScreen
import dev.patrickgold.florisboard.app.settings.advanced.BackupScreen
import dev.patrickgold.florisboard.app.settings.advanced.OtherScreen
import dev.patrickgold.florisboard.app.settings.advanced.PhysicalKeyboardScreen
import dev.patrickgold.florisboard.app.settings.advanced.RestoreScreen
import dev.patrickgold.florisboard.app.settings.clipboard.ClipboardScreen
import dev.patrickgold.florisboard.app.settings.dictionary.DictionaryScreen
import dev.patrickgold.florisboard.app.settings.dictionary.UserDictionaryScreen
import dev.patrickgold.florisboard.app.settings.dictionary.UserDictionaryType
import dev.patrickgold.florisboard.app.settings.gestures.GesturesScreen
import dev.patrickgold.florisboard.app.settings.keyboard.InputFeedbackScreen
import dev.patrickgold.florisboard.app.settings.keyboard.KeyboardScreen
import dev.patrickgold.florisboard.app.settings.localization.LanguagePackManagerScreen
import dev.patrickgold.florisboard.app.settings.localization.LanguagePackManagerScreenAction
import dev.patrickgold.florisboard.app.settings.localization.LocalizationScreen
import dev.patrickgold.florisboard.app.settings.localization.SelectLocaleScreen
import dev.patrickgold.florisboard.app.settings.localization.SubtypeEditorScreen
import dev.patrickgold.florisboard.app.settings.media.MediaScreen
import dev.patrickgold.florisboard.app.settings.smartbar.SmartbarScreen
import dev.patrickgold.florisboard.app.settings.theme.ThemeManagerScreen
import dev.patrickgold.florisboard.app.settings.theme.ThemeManagerScreenAction
import dev.patrickgold.florisboard.app.settings.theme.ThemeScreen
import dev.patrickgold.florisboard.app.settings.typing.AutocorrectPluginScreen
import dev.patrickgold.florisboard.app.settings.typing.AutocorrectPluginUiScreen
import dev.patrickgold.florisboard.app.settings.typing.TypingScreen
import dev.patrickgold.florisboard.app.setup.SetupScreen
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

private inline fun <reified T : Any> NavGraphBuilder.composableWithDeepLink(
    path: String,
    noinline content: @Composable (AnimatedContentScope.(NavBackStackEntry) -> Unit),
) {
    composable<T>(
        deepLinks = listOf(navDeepLink<T>(basePath = "ui://florisboard/$path")),
        content = content,
    )
}

object Routes {
    object Setup {
        @Serializable
        object Screen
    }

    object Settings {
        @Serializable
        object Home

        @Serializable
        object Localization

        @Serializable
        object SelectLocale

        @Serializable
        data class LanguagePackManager(val action: LanguagePackManagerScreenAction)

        @Serializable
        object SubtypeAdd

        @Serializable
        data class SubtypeEdit(val id: Long)

        @Serializable
        object Theme

        @Serializable
        data class ThemeManager(val action: ThemeManagerScreenAction)

        @Serializable
        object Keyboard

        @Serializable
        object InputFeedback

        @Serializable
        object Smartbar

        @Serializable
        object Typing

        @Serializable
        object AutocorrectPlugins

        @Serializable
        object AutocorrectPluginUi

        @Serializable
        object Dictionary

        @Serializable
        data class UserDictionary(val type: UserDictionaryType)

        @Serializable
        object Gestures

        @Serializable
        object Clipboard

        @Serializable
        object Media

        @Serializable
        object Other

        @Serializable
        object PhysicalKeyboard

        @Serializable
        object Backup

        @Serializable
        object Restore

        @Serializable
        object About

        @Serializable
        object ProjectLicense

        @Serializable
        object ThirdPartyLicenses
    }

    object Devtools {
        @Serializable
        object Home

        @Serializable
        object AndroidLocales

        @Serializable
        data class AndroidSettings(val name: String)

        @Serializable
        object ExportDebugLog
    }

    object Ext {
        @Serializable
        object Home

        @Serializable
        data class List(val type: ExtensionListScreenType, val showUpdate: Boolean? = null)

        @Serializable
        data class Edit(val id: String, @SerialName("create") val serialType: String? = null)

        @Serializable
        data class Export(val id: String)

        @Serializable
        data class Import(val type: ExtensionImportScreenType, val uuid: String? = null)

        @Serializable
        data class View(val id: String)

        @Serializable
        object CheckUpdates
    }

    @Composable
    fun AppNavHost(
        modifier: Modifier,
        navController: NavHostController,
        startDestination: KClass<*>,
    ) {
        NavHost(
            modifier = modifier,
            navController = navController,
            startDestination = startDestination,
            enterTransition = {
                slideIn { IntOffset(it.width, 0) } + fadeIn()
            },
            exitTransition = {
                slideOut { IntOffset(-it.width, 0) } + fadeOut()
            },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = {
                scaleOut(
                    targetScale = 0.85F,
                    transformOrigin = TransformOrigin(pivotFractionX = 0.8f, pivotFractionY = 0.5f)
                ) + fadeOut(spring(stiffness = Spring.StiffnessMedium))
            },
        ) {
            composable<Setup.Screen> { SetupScreen() }

            composableWithDeepLink<Settings.Home>("settings/home") { HomeScreen() }

            composableWithDeepLink<Settings.Localization>("settings/localization") { LocalizationScreen() }
            composableWithDeepLink<Settings.SelectLocale>("settings/localization/select-locale") {
                SelectLocaleScreen()
            }
            composableWithDeepLink<Settings.LanguagePackManager>("settings/localization/language-pack-manage") {
                LanguagePackManagerScreen(it.toRoute<Settings.LanguagePackManager>().action)
            }
            composableWithDeepLink<Settings.SubtypeAdd>("settings/localization/subtype/add") {
                SubtypeEditorScreen(null)
            }
            composableWithDeepLink<Settings.SubtypeEdit>("settings/localization/subtype/edit") { entry ->
                SubtypeEditorScreen(entry.toRoute<Settings.SubtypeEdit>().id)
            }

            composableWithDeepLink<Settings.Theme>("settings/theme") { ThemeScreen() }
            composableWithDeepLink<Settings.ThemeManager>("settings/theme/manage") { entry ->
                ThemeManagerScreen(entry.toRoute<Settings.ThemeManager>().action)
            }

            composableWithDeepLink<Settings.Keyboard>("settings/keyboard") { KeyboardScreen() }
            composableWithDeepLink<Settings.InputFeedback>("settings/keyboard/input-feedback") { InputFeedbackScreen() }

            composableWithDeepLink<Settings.Smartbar>("settings/smartbar") { SmartbarScreen() }

            composableWithDeepLink<Settings.Typing>("settings/typing") { TypingScreen() }
            composableWithDeepLink<Settings.AutocorrectPlugins>("settings/typing/autocorrect-plugins") {
                AutocorrectPluginScreen()
            }
            composableWithDeepLink<Settings.AutocorrectPluginUi>("settings/typing/autocorrect-plugin-ui") {
                AutocorrectPluginUiScreen()
            }

            composableWithDeepLink<Settings.Dictionary>("settings/dictionary") { DictionaryScreen() }
            composableWithDeepLink<Settings.UserDictionary>("settings/dictionary/user-dictionary") { entry ->
                UserDictionaryScreen(entry.toRoute<Settings.UserDictionary>().type, entry)
            }

            composableWithDeepLink<Settings.Gestures>("settings/gestures") { GesturesScreen() }

            composableWithDeepLink<Settings.Clipboard>("settings/clipboard") { ClipboardScreen() }

            composableWithDeepLink<Settings.Media>("settings/media") { MediaScreen() }

            composableWithDeepLink<Settings.Other>("settings/other") { OtherScreen() }
            composableWithDeepLink<Settings.PhysicalKeyboard>("settings/other/physical-keyboard") {
                PhysicalKeyboardScreen()
            }
            composableWithDeepLink<Settings.Backup>("settings/other/backup") { routeEntry ->
                BackupScreen(routeEntry)
            }
            composableWithDeepLink<Settings.Restore>("settings/other/restore") { routeEntry ->
                RestoreScreen(routeEntry)
            }

            composableWithDeepLink<Settings.About>("settings/about") { AboutScreen() }
            composableWithDeepLink<Settings.ProjectLicense>("settings/about/project-license") { ProjectLicenseScreen() }
            composableWithDeepLink<Settings.ThirdPartyLicenses>("settings/about/third-party-licenses") {
                ThirdPartyLicensesScreen()
            }

            composableWithDeepLink<Devtools.Home>("devtools") { DevtoolsScreen() }
            composableWithDeepLink<Devtools.AndroidLocales>("devtools/android/locales") { AndroidLocalesScreen() }
            composableWithDeepLink<Devtools.AndroidSettings>("devtools/android/settings") { entry ->
                AndroidSettingsScreen(entry.toRoute<Devtools.AndroidSettings>().name)
            }
            composableWithDeepLink<Devtools.ExportDebugLog>("export-debug-log") { ExportDebugLogScreen() }

            composableWithDeepLink<Ext.Home>("ext") { ExtensionHomeScreen() }
            composableWithDeepLink<Ext.List>("ext/list") { entry ->
                val payload = entry.toRoute<Ext.List>()
                ExtensionListScreen(payload.type, showUpdate = payload.showUpdate == true)
            }
            composableWithDeepLink<Ext.Edit>("ext/edit") { entry ->
                val payload = entry.toRoute<Ext.Edit>()
                ExtensionEditScreen(
                    id = payload.id,
                    createSerialType = payload.serialType.takeIf { !it.isNullOrBlank() },
                    routeEntry = entry,
                )
            }
            composableWithDeepLink<Ext.Export>("ext/export") { entry ->
                ExtensionExportScreen(entry.toRoute<Ext.Export>().id, entry)
            }
            composableWithDeepLink<Ext.Import>("ext/import") { entry ->
                val payload = entry.toRoute<Ext.Import>()
                ExtensionImportScreen(payload.type, payload.uuid, entry)
            }
            composableWithDeepLink<Ext.View>("ext/view") { entry ->
                ExtensionViewScreen(id = entry.toRoute<Ext.View>().id, routeEntry = entry)
            }
            composableWithDeepLink<Ext.CheckUpdates>("ext/check-updates") {
                ExtensionHomeScreen(updatesOnly = true)
            }
        }
    }
}
