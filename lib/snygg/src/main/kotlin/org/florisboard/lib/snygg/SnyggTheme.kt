/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: theme compilation simplified; license header standardized.
 */

package org.florisboard.lib.snygg

import android.graphics.Typeface
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.isSpecified
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.florisboard.lib.color.getColor
import org.florisboard.lib.snygg.value.SnyggAssetResolver
import org.florisboard.lib.snygg.value.SnyggDefaultAssetResolver
import org.florisboard.lib.snygg.value.SnyggDefinedVarValue
import org.florisboard.lib.snygg.value.SnyggDynamicDarkColorValue
import org.florisboard.lib.snygg.value.SnyggDynamicLightColorValue
import org.florisboard.lib.snygg.value.SnyggFontStyleValue
import org.florisboard.lib.snygg.value.SnyggFontWeightValue
import org.florisboard.lib.snygg.value.SnyggInheritValue
import org.florisboard.lib.snygg.value.SnyggSpSizeValue
import org.florisboard.lib.snygg.value.SnyggStaticColorValue
import org.florisboard.lib.snygg.value.SnyggUndefinedValue
import org.florisboard.lib.snygg.value.SnyggUriValue
import org.florisboard.lib.snygg.value.SnyggValue
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Pre-compiled style data for a SnyggTheme.
 *
 * The map must fulfill the following contract:
 * 1. The map key represents the element name.
 * 2. All rules mapped to a key are guaranteed to have the same element
 *    name. This is not checked again during style querying.
 * 3. All rules per key are sorted in ascending order based on the comparison
 *    logic defined by SnyggRule.
 * 4. All SnyggPropertySet values are pre-computed and must not contain
 *    variable references.
 * 5. All annotation elements have been pre-processed and stripped from the data.
 */
internal typealias CompiledStyleData = Map<String, List<Pair<SnyggElementRule, SnyggSinglePropertySet>>>

typealias SnyggQueryAttributes = Map<String, Any>

internal typealias CompiledFontFamilyData = Map<String, FontFamily>

/**
 * Represents the runtime style data, which is used for styling UI elements.
 */
data class SnyggTheme internal constructor(
    internal val style: CompiledStyleData,
    internal val fontFamilies: CompiledFontFamilyData,
) {
    /** Loads file fonts before text renders; failed families use the system font. */
    suspend fun preloadFonts(resolver: FontFamily.Resolver): SnyggTheme = withContext(Dispatchers.IO) {
        val loaded = mutableMapOf<String, FontFamily>()
        for ((name, family) in fontFamilies) {
            currentCoroutineContext().ensureActive()
            loaded[name] = try {
                resolver.preload(family)
                family
            } catch (error: CancellationException) {
                throw error
            } catch (error: InterruptedException) {
                throw error
            } catch (_: Exception) {
                FontFamily.Default
            }
        }
        copy(fontFamilies = loaded)
    }

    internal fun query(
        elementName: String,
        attributes: SnyggQueryAttributes,
        selector: SnyggSelector,
        parentStyle: SnyggSinglePropertySet,
        dynamicLightColorScheme: ColorScheme,
        dynamicDarkColorScheme: ColorScheme,
        fontSizeMultiplier: Float,
    ): SnyggSinglePropertySet {
        val parentProperties = parentStyle.properties
        val properties = buildMap {
            inheritMissingFrom(parentProperties)
            val styleSets = style[elementName] ?: return@buildMap
            for ((rule, propertySet) in styleSets) {
                if (!rule.isMatchForQuery(attributes, selector)) continue
                for ((property, value) in propertySet.properties) {
                    val resolved = when {
                        value is SnyggUndefinedValue -> null

                        value is SnyggInheritValue -> parentProperties[property]

                        value is SnyggSpSizeValue && value.sp.isSpecified ->
                            SnyggSpSizeValue(value.sp * fontSizeMultiplier)

                        else -> value
                    }
                    if (resolved == null) remove(property) else put(property, resolved)
                }
                inheritMissingFrom(parentProperties)
            }
            for (entry in entries) {
                val color = when (val value = entry.value) {
                    is SnyggDynamicLightColorValue -> dynamicLightColorScheme.getColor(value.colorName)
                    is SnyggDynamicDarkColorValue -> dynamicDarkColorScheme.getColor(value.colorName)
                    else -> continue
                }
                entry.setValue(SnyggStaticColorValue(color))
            }
        }
        return SnyggSinglePropertySet(properties)
    }

    private fun MutableMap<String, SnyggValue>.inheritMissingFrom(parent: Map<String, SnyggValue>) {
        for ((property, spec) in SnyggSpec.elementsSpec.properties) {
            if (spec.inheritsImplicitly() && property !in this) {
                parent[property]?.let { put(property, it) }
            }
        }
    }

    companion object {
        /** Compiles styles and resolves font paths. File fonts still need [preloadFonts] before display. */
        fun compileFrom(
            stylesheet: SnyggStylesheet,
            assetResolver: SnyggAssetResolver = SnyggDefaultAssetResolver,
        ): SnyggTheme {
            val elements = mutableMapOf<String, MutableList<Pair<SnyggElementRule, SnyggSinglePropertySet>>>()
            var variablesSet: SnyggSinglePropertySet? = null
            val fonts = mutableMapOf<String, MutableList<Font>>()
            stylesheet.rules.forEach { (rule, propertySet) ->
                when (rule) {
                    is SnyggAnnotationRule.Defines -> {
                        check(propertySet is SnyggSinglePropertySet)
                        variablesSet = propertySet
                    }

                    is SnyggAnnotationRule.Font -> {
                        check(propertySet is SnyggMultiplePropertySets)
                        val fontList = fonts.getOrDefault(rule.fontName, mutableListOf())
                        propertySet.sets.forEach { fontSet ->
                            val src = fontSet.src as? SnyggUriValue ?: return@forEach
                            val fontPath = assetResolver.resolveAbsolutePath(src.uri).getOrNull()
                            if (fontPath == null) return@forEach
                            val fontStyle = (fontSet.fontStyle as? SnyggFontStyleValue)?.fontStyle
                            val fontWeight = (fontSet.fontWeight as? SnyggFontWeightValue)?.fontWeight
                            try {
                                val file = File(fontPath)
                                // Compose can silently use a fallback for a damaged file.
                                if (Typeface.Builder(file).build() == null) return@forEach
                                fontList.add(
                                    Font(
                                        file = file,
                                        weight = fontWeight ?: FontWeight.Normal,
                                        style = fontStyle ?: FontStyle.Normal,
                                    ),
                                )
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: InterruptedException) {
                                throw error
                            } catch (_: Exception) {
                                // One damaged face must not break the keyboard theme.
                            }
                        }
                        if (fontList.isNotEmpty()) {
                            fonts.put(rule.fontName, fontList)
                        }
                    }

                    is SnyggElementRule -> {
                        check(propertySet is SnyggSinglePropertySet)
                        elements.getOrPut(rule.elementName) { mutableListOf() }.add(rule to propertySet)
                    }
                }
            }
            val variables = variablesSet?.properties ?: emptyMap()
            val style = elements.mapValues { (_, rulesets) ->
                rulesets.sortBy { it.first }
                rulesets.map { (rule, propertySet) ->
                    rule to SnyggSinglePropertySet(
                        propertySet.properties.mapValues { (_, value) ->
                            if (value is SnyggDefinedVarValue) variables[value.key] ?: SnyggUndefinedValue else value
                        }.toMap(),
                    )
                }
            }
            val fontFamilies = fonts.mapValues { (_, fonts) ->
                FontFamily(fonts)
            }
            return SnyggTheme(style, fontFamilies)
        }
    }
}

private fun SnyggElementRule.isMatchForQuery(
    queryAttributes: SnyggQueryAttributes,
    querySelector: SnyggSelector,
): Boolean = selector.isMatchForQuery(querySelector) &&
    attributes.matches(queryAttributes)

private fun SnyggSelector.isMatchForQuery(query: SnyggSelector): Boolean = this == SnyggSelector.NONE || this == query
