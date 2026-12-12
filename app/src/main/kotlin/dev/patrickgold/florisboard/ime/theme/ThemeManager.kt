/*
 * Copyright (C) 2020-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.theme

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.core.graphics.ColorUtils
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.extensionManager
import dev.patrickgold.florisboard.ime.smartbar.CachedInlineSuggestionsChipStyleSet
import dev.patrickgold.florisboard.lib.devtools.flogInfo
import dev.patrickgold.florisboard.lib.devtools.flogWarning
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import dev.patrickgold.florisboard.lib.io.BoundedExtensionArchive
import dev.patrickgold.florisboard.lib.io.ZipUtils
import dev.patrickgold.florisboard.lib.util.TimeUtils.javaLocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.florisboard.lib.android.conservativeUsableSpace
import org.florisboard.lib.kotlin.collectIn
import org.florisboard.lib.kotlin.io.FsDir
import org.florisboard.lib.kotlin.io.subDir
import org.florisboard.lib.snygg.SnyggStylesheet
import org.florisboard.lib.snygg.SnyggTheme
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Manages the keyboard theme independently of the settings UI. */
class ThemeManager(context: Context) {
    private val prefs by FlorisPreferenceStore
    private val appContext by context.appContext()
    private val extensionManager by context.extensionManager()
    private val fontResolver = createFontFamilyResolver(appContext)

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val _indexedThemeConfigs = MutableStateFlow(mapOf<ExtensionComponentName, ThemeExtensionComponent>() to 0)
    val indexedThemeConfigs get() = _indexedThemeConfigs.asStateFlow()
    private val indexedThemeConfigVersion = AtomicInteger(0)

    val previewThemeId = MutableStateFlow<ExtensionComponentName?>(null)
    val previewThemeInfo = MutableStateFlow<ThemeInfo?>(null)
    val configurationChangeCounter = MutableStateFlow(0)

    private val cachedThemes = mutableListOf<ActiveTheme>()
    private val materializationRoot = appContext.cacheDir.subDir("theme-materializations")
    private var materializationRootPrepared = false
    private var activeMaterializationLease: ThemeMaterialization.Lease? = null
    private var retireAfterThemeChange: ThemeMaterialization? = null
    private val activeThemeGuard = Mutex(locked = false)
    private val defaultTheme = ActiveTheme(
        ThemeInfo.DEFAULT,
        SnyggTheme.compileFrom(ThemeInfo.DEFAULT.stylesheet),
    )
    private val _activeTheme = MutableStateFlow(defaultTheme)
    val activeTheme get() = _activeTheme.asStateFlow()

    init {
        extensionManager.themes.collectIn(scope) { themeExtensions ->
            val version = indexedThemeConfigVersion.incrementAndGet()
            _indexedThemeConfigs.value = buildMap {
                for (themeExtension in themeExtensions) {
                    for (themeComponent in themeExtension.themes) {
                        put(ExtensionComponentName(themeExtension.meta.id, themeComponent.id), themeComponent)
                    }
                }
            } to version
        }
        indexedThemeConfigs.collectIn(scope) {
            updateActiveTheme { clearCachedThemes() }
        }
        scope.launch {
            combine(
                prefs.theme.mode.asFlow(),
                prefs.theme.dayThemeId.asFlow(),
                prefs.theme.nightThemeId.asFlow(),
                previewThemeId,
                previewThemeInfo,
                configurationChangeCounter,
            ) {}.collectLatest {
                updateActiveTheme()
            }
        }
    }

    /** Keep the current theme visible until its replacement is ready and still selected. */
    suspend fun updateActiveTheme(action: () -> Unit = { }): Unit = activeThemeGuard.withLock {
        action()
        previewThemeInfo.value?.let { preview ->
            try {
                compileCurrentTheme(
                    materialization = preview.materialization,
                    fallbackDir = preview.loadedDir,
                    isCurrent = { previewThemeInfo.value === preview },
                    compile = { directory ->
                        compileThemeOffMain(preview.stylesheet, FlorisAssetResolver(directory), fontResolver)
                    },
                    publish = { compiled -> publishTheme(ActiveTheme(preview, compiled)) },
                )
            } catch (error: Exception) {
                publishLoadFailure(error) { previewThemeInfo.value === preview }
            }
            return@withLock
        }
        val activeName = evaluateActiveThemeName()
        val cachedTheme = cachedThemes.find { it.info.name == activeName }
        if (cachedTheme != null) {
            if (!isCurrent(activeName)) return@withLock
            val published = publishTheme(cachedTheme)
            cachedThemes.remove(cachedTheme)
            if (published) {
                cachedThemes.add(cachedTheme)
                return@withLock
            }
            cachedTheme.info.materialization?.retire()
        }
        val themeExt = extensionManager.getExtensionById(activeName.extensionId) as? ThemeExtension
        val themeExtRef = themeExt?.sourceRef
        val themeConfig = themeExt?.themes?.find { it.id == activeName.componentId }
        if (themeExtRef == null || themeConfig == null) {
            if (isCurrent(activeName)) publishTheme(defaultTheme)
            return@withLock
        }
        // Cancellation can discard the IO result before the caller resumes to take ownership.
        val pendingMaterialization = AtomicReference<ThemeMaterialization?>()
        val loaded = try {
            val materialized = runInterruptible(Dispatchers.IO) {
                prepareMaterializationRoot()
                check(
                    materializationRoot.conservativeUsableSpace() >=
                        BoundedExtensionArchive.DefaultLimits.maxExpandedBytes + MinFreeSpaceBytes,
                ) {
                    "Not enough space to load theme assets."
                }
                val loadedDir = materializationRoot.subDir(UUID.randomUUID().toString())
                try {
                    val stylesheetJson = ZipUtils.readFileFromArchive(
                        appContext,
                        themeExtRef,
                        themeConfig.stylesheetPath(),
                    ).getOrThrow()
                    val stylesheet = SnyggStylesheet.fromJson(stylesheetJson).getOrThrow()
                    ZipUtils.unzip(appContext, themeExtRef, loadedDir).getOrThrow()
                    val compiled = SnyggTheme.compileFrom(stylesheet, FlorisAssetResolver(loadedDir))
                    val materialization = ThemeMaterialization(loadedDir, ::scheduleMaterializationDelete)
                    pendingMaterialization.set(materialization)
                    ActiveTheme(
                        ThemeInfo(activeName, themeConfig, stylesheet, loadedDir, null, materialization),
                        compiled,
                    )
                } catch (error: Throwable) {
                    loadedDir.deleteRecursively()
                    throw error
                }
            }
            val assets = materialized.copy(snyggTheme = materialized.snyggTheme.preloadFonts(fontResolver))
            currentCoroutineContext().ensureActive()
            check(pendingMaterialization.compareAndSet(assets.info.materialization, null)) {
                "Theme asset ownership transfer failed."
            }
            assets
        } catch (error: Exception) {
            pendingMaterialization.getAndSet(null)?.retire()
            publishLoadFailure(error) { isCurrent(activeName) }
            return@withLock
        }
        if (isCurrent(activeName) && publishTheme(loaded)) {
            flogInfo { "Theme extension loaded" }
            cacheTheme(loaded)
        } else {
            loaded.info.materialization?.retire()
        }
    }

    private fun isCurrent(name: ExtensionComponentName) =
        previewThemeInfo.value == null && evaluateActiveThemeName() == name

    private inline fun publishLoadFailure(error: Exception, isCurrent: () -> Boolean) {
        if (error is CancellationException || error is InterruptedException) throw error
        if (isCurrent()) {
            publishTheme(defaultTheme.copy(info = ThemeInfo.DEFAULT.copy(loadFailure = LoadFailure(error))))
        }
    }

    private fun prepareMaterializationRoot() {
        if (materializationRootPrepared) return
        check(!materializationRoot.exists() || materializationRoot.deleteRecursively()) {
            "Unable to clean stale theme assets."
        }
        check(materializationRoot.mkdirs()) { "Unable to create theme asset cache." }
        materializationRootPrepared = true
    }

    private fun cacheTheme(theme: ActiveTheme) {
        while (cachedThemes.size >= MaxCachedThemes) {
            cachedThemes.removeAt(0).info.materialization?.retire()
        }
        cachedThemes.add(theme)
    }

    private fun clearCachedThemes() {
        val activeMaterialization = _activeTheme.value.info.materialization
        cachedThemes.forEach { theme ->
            val materialization = theme.info.materialization
            if (materialization != null && materialization === activeMaterialization) {
                retireAfterThemeChange = materialization
            } else {
                materialization?.retire()
            }
        }
        cachedThemes.clear()
    }

    private fun publishTheme(theme: ActiveTheme): Boolean {
        val materialization = theme.info.materialization
        val nextLease = materialization?.tryAcquire()
        if (materialization != null && nextLease == null) return false
        val previousLease = activeMaterializationLease
        activeMaterializationLease = nextLease
        _activeTheme.value = theme
        if (retireAfterThemeChange !== materialization) {
            retireAfterThemeChange?.retire()
            retireAfterThemeChange = null
        }
        previousLease?.close()
        return true
    }

    private fun scheduleMaterializationDelete(directory: FsDir) {
        scope.launch(Dispatchers.IO) {
            if (!deleteRetiredThemeAssets(directory)) {
                flogWarning { "Theme asset cache cleanup failed" }
            }
        }
    }

    private fun evaluateActiveThemeName(): ExtensionComponentName {
        previewThemeId.value?.let { return it }
        val isNight = when (prefs.theme.mode.get()) {
            ThemeMode.ALWAYS_DAY -> false
            ThemeMode.ALWAYS_NIGHT -> true
            ThemeMode.FOLLOW_SYSTEM -> appContext.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            ThemeMode.FOLLOW_TIME -> {
                val current = LocalTime.now()
                val sunrise = prefs.theme.sunriseTime.get().javaLocalTime
                val sunset = prefs.theme.sunsetTime.get().javaLocalTime
                current !in sunrise..sunset
            }
        }
        return if (isNight) prefs.theme.nightThemeId.get() else prefs.theme.dayThemeId.get()
    }

    /** Styles autofill suggestions when a keyboard chip style is available. */
    @SuppressLint("RestrictedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    fun createInlineSuggestionUiStyleBundle(context: Context): Bundle? {
        val styleSet = CachedInlineSuggestionsChipStyleSet ?: return null
        val bgColor = styleSet.background(default = Color.White)
        val fgColor = styleSet.foreground(default = Color.Black).toArgb()
        val bgHorizontalPadding = context.resources
            .getDimension(R.dimen.suggestion_chip_bg_padding_horizontal)
            .toInt()
        val fgHorizontalMargin = context.resources
            .getDimension(R.dimen.suggestion_chip_fg_margin_horizontal)
            .toInt()

        val bgDrawable = Icon.createWithResource(context, R.drawable.inline_autofill_chip_bg).apply {
            setTint(bgColor.toArgb())
        }
        val chipStyle = ViewStyle.Builder().run {
            setBackground(bgDrawable)
            setPadding(bgHorizontalPadding, 0, bgHorizontalPadding, 0)
            build()
        }
        val iconStyle = ImageViewStyle.Builder().run {
            setLayoutMargin(0, 0, 0, 0)
            build()
        }
        fun textStyle(color: Int, size: Float) = TextViewStyle.Builder().run {
            setLayoutMargin(fgHorizontalMargin, 0, fgHorizontalMargin, 0)
            setTextColor(color)
            setTextSize(size)
            build()
        }
        val suggestionStyle = InlineSuggestionUi.newStyleBuilder().run {
            setSingleIconChipStyle(chipStyle)
            setChipStyle(chipStyle)
            setStartIconStyle(iconStyle)
            setEndIconStyle(iconStyle)
            setTitleStyle(textStyle(fgColor, 16f))
            setSubtitleStyle(textStyle(ColorUtils.setAlphaComponent(fgColor, 150), 14f))
            build()
        }
        return UiVersions.newStylesBuilder().run {
            addStyle(suggestionStyle)
            build()
        }
    }

    data class ActiveTheme(val info: ThemeInfo, val snyggTheme: SnyggTheme)

    data class ThemeInfo(
        val name: ExtensionComponentName,
        val config: ThemeExtensionComponent,
        val stylesheet: SnyggStylesheet,
        val loadedDir: FsDir?,
        val loadFailure: LoadFailure?,
        val materialization: ThemeMaterialization? = null,
    ) {
        override fun toString(): String {
            return "ThemeInfo(hasAssets=${loadedDir != null}, failed=${loadFailure != null})"
        }

        companion object {
            val DEFAULT = ThemeInfo(
                name = extCoreTheme("base"),
                config = ThemeExtensionComponentImpl(id = "base", label = "Base", authors = listOf()),
                stylesheet = FlorisImeThemeBaseStyle,
                loadedDir = null,
                loadFailure = null,
            )
        }
    }

    class LoadFailure(val cause: Throwable) {
        override fun toString() = "LoadFailure(type=${cause.javaClass.simpleName})"
    }

    private companion object {
        const val MaxCachedThemes = 2
        const val MinFreeSpaceBytes = 128L * 1_024 * 1_024
    }
}

internal fun deleteRetiredThemeAssets(
    directory: FsDir,
    delete: (FsDir) -> Boolean = { it.deleteRecursively() },
): Boolean {
    repeat(2) {
        try {
            if (!directory.exists()) return true
            delete(directory)
            if (!directory.exists()) return true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // A failed attempt must not prevent the retry.
        }
    }
    return false
}
