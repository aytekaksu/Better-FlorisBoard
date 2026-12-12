/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.lib.snygg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DefaultShadowColor
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import com.materialkolor.rememberDynamicColorScheme
import org.florisboard.lib.color.MaterialYouFlags
import org.florisboard.lib.color.systemAccentOrDefault
import org.florisboard.lib.snygg.CompiledFontFamilyData
import org.florisboard.lib.snygg.Snygg
import org.florisboard.lib.snygg.SnyggQueryAttributes
import org.florisboard.lib.snygg.SnyggRule
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.SnyggSinglePropertySet
import org.florisboard.lib.snygg.SnyggStylesheet
import org.florisboard.lib.snygg.SnyggTheme
import org.florisboard.lib.snygg.value.SnyggAssetResolver
import org.florisboard.lib.snygg.value.SnyggDefaultAssetResolver
import org.florisboard.lib.snygg.value.SnyggDpSizeValue
import org.florisboard.lib.snygg.value.SnyggNoValue
import org.florisboard.lib.snygg.value.SnyggPaddingValue
import org.florisboard.lib.snygg.value.SnyggSpSizeValue
import org.florisboard.lib.snygg.value.SnyggStaticColorValue
import org.florisboard.lib.snygg.value.SnyggUriValue
import org.florisboard.lib.snygg.value.SnyggValue

private fun <T> requiredSnyggLocal(): ProvidableCompositionLocal<T> =
    compositionLocalOf { error("ProvideSnyggTheme not called.") }

internal val LocalSnyggTheme = requiredSnyggLocal<SnyggTheme>()
internal val LocalSnyggDynamicLightColorScheme = requiredSnyggLocal<ColorScheme>()
internal val LocalSnyggDynamicDarkColorScheme = requiredSnyggLocal<ColorScheme>()
internal val LocalSnyggFontSizeMultiplier = requiredSnyggLocal<Float>()
internal val LocalSnyggAssetResolver = requiredSnyggLocal<SnyggAssetResolver>()
internal val LocalSnyggPreloadedCustomFontFamilies = requiredSnyggLocal<CompiledFontFamilyData>()
internal val LocalSnyggParentStyle = requiredSnyggLocal<SnyggSinglePropertySet>()

internal val LocalSnyggParentSelector: ProvidableCompositionLocal<SnyggSelector> =
    compositionLocalOf {
        SnyggSelector.NONE
    }

/**
 * Caches the compiled theme until its stylesheet or asset resolver changes.
 * Compilation is synchronous; file-font themes should be prepared before composition.
 */
@Composable
fun rememberSnyggTheme(
    stylesheet: SnyggStylesheet,
    assetResolver: SnyggAssetResolver = SnyggDefaultAssetResolver,
) = remember(stylesheet, assetResolver) {
    SnyggTheme.compileFrom(stylesheet, assetResolver)
}

/**
 * Provides the compiled theme to Snygg UI children. Use [rememberSnyggTheme] to compile a stylesheet.
 * [Color.Unspecified] uses the platform/default accent.
 */
@Composable
fun ProvideSnyggTheme(
    snyggTheme: SnyggTheme,
    dynamicAccentColor: Color = Color.Unspecified,
    fontSizeMultiplier: Float = 1.0f,
    assetResolver: SnyggAssetResolver = SnyggDefaultAssetResolver,
    rootAttributes: SnyggQueryAttributes = emptyMap(),
    materialYouFlags: MaterialYouFlags = MaterialYouFlags(),
    content: @Composable () -> Unit,
) {
    val (colorPalette, contrastLevel, specVersion) = materialYouFlags
    val accentColor = systemAccentOrDefault(dynamicAccentColor)
    val lightScheme = rememberDynamicColorScheme(
        primary = accentColor,
        isDark = false,
        style = colorPalette,
        contrastLevel = contrastLevel.value,
        specVersion = specVersion
    )
    val darkScheme = rememberDynamicColorScheme(
        primary = accentColor,
        isDark = true,
        style = colorPalette,
        contrastLevel = contrastLevel.value,
        specVersion = specVersion
    )

    val initFontSize = MaterialTheme.typography.bodyMedium.fontSize
    val initParentStyle = remember(initFontSize) {
        SnyggSinglePropertySet(mapOf(Snygg.FontSize to SnyggSpSizeValue(initFontSize)))
    }

    CompositionLocalProvider(
        LocalSnyggTheme provides snyggTheme,
        LocalSnyggDynamicLightColorScheme provides lightScheme,
        LocalSnyggDynamicDarkColorScheme provides darkScheme,
        LocalSnyggFontSizeMultiplier provides fontSizeMultiplier,
        LocalSnyggAssetResolver provides assetResolver,
        LocalSnyggPreloadedCustomFontFamilies provides snyggTheme.fontFamilies,
        LocalSnyggParentStyle provides initParentStyle,
    ) {
        ProvideSnyggStyle("root", rootAttributes, SnyggSelector.NONE) {
            content()
        }
    }
}

/**
 * Queries the current theme, passes the style to [content], and provides the style,
 * selector, and foreground color to descendants.
 * A null [elementName] inherits the parent style; [attributes] refine the style query.
 * A null [selector] inherits the parent selector. Requires [ProvideSnyggTheme].
 */
@Composable
internal fun ProvideSnyggStyle(
    elementName: String?,
    attributes: SnyggQueryAttributes,
    selector: SnyggSelector?,
    content: @Composable (style: SnyggSinglePropertySet) -> Unit
) {
    val theme = LocalSnyggTheme.current
    val style = theme.rememberQuery(elementName, attributes, selector)
    val parentSelector = selector ?: LocalSnyggParentSelector.current
    CompositionLocalProvider(
        LocalSnyggParentStyle provides style,
        LocalSnyggParentSelector provides parentSelector,
        LocalContentColor provides style.foreground(),
    ) {
        content(style)
    }
}

val SnyggRule.Companion.Saver: Saver<SnyggRule?, String>
    get() = Saver(
        save = { it?.toString() ?: "" },
        restore = { fromOrNull(it) },
    )

val SnyggRule.Companion.NonNullSaver: Saver<SnyggRule, String>
    get() = Saver(
        save = { it.toString() },
        restore = { fromOrNull(it)!! },
    )

/** Returns the current style for [elementName], refined by [attributes] and [selector]. */
@Composable
fun rememberSnyggThemeQuery(
    elementName: String,
    attributes: SnyggQueryAttributes = emptyMap(),
    selector: SnyggSelector? = null,
): SnyggSinglePropertySet {
    val theme = LocalSnyggTheme.current
    return theme.rememberQuery(elementName, attributes, selector)
}

/**
 * Returns whether the active stylesheet defines at least one rule for [elementName].
 */
@Composable
fun isSnyggThemeElementDefined(elementName: String): Boolean {
    return LocalSnyggTheme.current.style.containsKey(elementName)
}

@Composable
internal fun SnyggTheme.rememberQuery(
    elementName: String?,
    attributes: SnyggQueryAttributes,
    selector: SnyggSelector? = null,
): SnyggSinglePropertySet {
    val mergedSelector = selector ?: LocalSnyggParentSelector.current
    val parentStyle = LocalSnyggParentStyle.current
    val dynamicLightColorScheme = LocalSnyggDynamicLightColorScheme.current
    val dynamicDarkColorScheme = LocalSnyggDynamicDarkColorScheme.current
    val fontSizeMultiplier = LocalSnyggFontSizeMultiplier.current
    return remember(this, elementName, attributes, mergedSelector, parentStyle, dynamicLightColorScheme, dynamicDarkColorScheme, fontSizeMultiplier) {
        query(
            elementName = elementName ?: "",
            attributes,
            mergedSelector,
            parentStyle,
            dynamicLightColorScheme,
            dynamicDarkColorScheme,
            fontSizeMultiplier,
        )
    }
}

/// Modifier helpers

/** Clicks include padding but not margin. Spacers skip the border and fall back to the foreground. */
internal fun Modifier.snyggSurface(
    style: SnyggSinglePropertySet,
    allowClip: Boolean = true,
    clickAndSemanticsModifier: Modifier = Modifier,
    spacer: Boolean = false,
): Modifier {
    val shape = style.shape()
    val elevation = style.shadowElevation().takeOrElse { 0.dp }.coerceAtLeast(0.dp)
    val shadow = style.shadowColor(DefaultShadowColor)
    var surface = snyggPadding(style.margin)
        .shadow(elevation, shape, clip = false, ambientColor = shadow, spotColor = shadow)

    val border = style.borderColor.colorOrDefault(Color.Unspecified)
    if (!spacer && border.isSpecified) {
        val width = style.borderWidth.dpSize().takeOrElse { 0.dp }.coerceAtLeast(0.dp)
        surface = surface.border(width, border, shape)
    }
    val background = style.background
    if (background is SnyggStaticColorValue) {
        surface = surface.background(background.color, shape)
    } else if (spacer) {
        val fallback = style.foreground()
        if (fallback.isSpecified) surface = surface.background(fallback, shape)
    }
    if (allowClip && style.clip !is SnyggNoValue) {
        surface = surface.clip(shape)
    }
    return surface.then(clickAndSemanticsModifier).snyggPadding(style.padding)
}

private fun Modifier.snyggPadding(value: SnyggValue): Modifier =
    if (value is SnyggPaddingValue) padding(value.values) else this

@Composable
internal fun Modifier.snyggIconSize(style: SnyggSinglePropertySet): Modifier {
    val fontSize = style.fontSize(default = 0.sp)
    return if (fontSize.isSp && fontSize >= 1.sp) {
        size(with(LocalDensity.current) { fontSize.toDp() })
    } else this
}

/// SnyggValue helpers

internal fun SnyggValue.colorOrDefault(default: Color): Color =
    (this as? SnyggStaticColorValue)?.color ?: default

internal fun SnyggValue.dpSize(default: Dp = Dp.Unspecified): Dp =
    (this as? SnyggDpSizeValue)?.dp ?: default

fun SnyggValue.uriOrNull(): String? = (this as? SnyggUriValue)?.uri
