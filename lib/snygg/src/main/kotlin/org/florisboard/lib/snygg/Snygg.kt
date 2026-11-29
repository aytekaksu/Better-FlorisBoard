/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.lib.snygg

import org.florisboard.lib.snygg.SnyggSpecDecl.Declaration
import org.florisboard.lib.snygg.SnyggSpecDecl.Property
import org.florisboard.lib.snygg.SnyggSpecDecl.PropertySet
import org.florisboard.lib.snygg.value.SnyggCircleShapeValue
import org.florisboard.lib.snygg.value.SnyggContentScaleValue
import org.florisboard.lib.snygg.value.SnyggCustomFontFamilyValue
import org.florisboard.lib.snygg.value.SnyggCutCornerDpShapeValue
import org.florisboard.lib.snygg.value.SnyggCutCornerPercentShapeValue
import org.florisboard.lib.snygg.value.SnyggDefinedVarValue
import org.florisboard.lib.snygg.value.SnyggDpSizeValue
import org.florisboard.lib.snygg.value.SnyggDynamicDarkColorValue
import org.florisboard.lib.snygg.value.SnyggDynamicLightColorValue
import org.florisboard.lib.snygg.value.SnyggFontStyleValue
import org.florisboard.lib.snygg.value.SnyggFontWeightValue
import org.florisboard.lib.snygg.value.SnyggGenericFontFamilyValue
import org.florisboard.lib.snygg.value.SnyggInheritValue
import org.florisboard.lib.snygg.value.SnyggNoValue
import org.florisboard.lib.snygg.value.SnyggPaddingValue
import org.florisboard.lib.snygg.value.SnyggRectangleShapeValue
import org.florisboard.lib.snygg.value.SnyggRoundedCornerDpShapeValue
import org.florisboard.lib.snygg.value.SnyggRoundedCornerPercentShapeValue
import org.florisboard.lib.snygg.value.SnyggSpSizeValue
import org.florisboard.lib.snygg.value.SnyggStaticColorValue
import org.florisboard.lib.snygg.value.SnyggTextAlignValue
import org.florisboard.lib.snygg.value.SnyggTextDecorationLineValue
import org.florisboard.lib.snygg.value.SnyggTextMaxLinesValue
import org.florisboard.lib.snygg.value.SnyggTextOverflowValue
import org.florisboard.lib.snygg.value.SnyggUriValue
import org.florisboard.lib.snygg.value.SnyggValueEncoder
import org.florisboard.lib.snygg.value.SnyggVarValue
import org.florisboard.lib.snygg.value.SnyggYesValue

/**
 * Main object for defining all known Snygg property names.
 *
 * snygg = Swedish for stylish
 */
object Snygg {
    const val Background = "background"
    const val Foreground = "foreground"

    const val BackgroundImage = "background-image"
    const val ContentScale = "content-scale"

    const val BorderColor = "border-color"
    const val BorderStyle = "border-style" // unsupported as of now
    const val BorderWidth = "border-width"

    const val FontFamily = "font-family"
    const val FontSize = "font-size"
    const val FontStyle = "font-style"
    const val FontWeight = "font-weight"
    const val LetterSpacing = "letter-spacing"
    const val LineHeight = "line-height"

    const val Margin = "margin"
    const val Padding = "padding"

    const val ShadowColor = "shadow-color"
    const val ShadowElevation = "shadow-elevation"

    const val Shape = "shape"
    const val Clip = "clip"

    const val Src = "src"

    const val TextAlign = "text-align"
    const val TextDecorationLine = "text-decoration-line"
    const val TextMaxLines = "text-max-lines"
    const val TextOverflow = "text-overflow"
}

object SnyggSpec : SnyggSpecDecl(builtInDeclaration())

private val emptySchemaMeta = JsonSchemaMeta(title = "", description = "")

private fun property(
    vararg encoders: SnyggValueEncoder,
    inherits: Boolean = false,
    required: Boolean = false,
) = Property(
    encoders = encoders.toSet(),
    inheritBehavior = if (inherits) InheritBehavior.IMPLICITLY_OR_EXPLICITLY else InheritBehavior.EXPLICITLY_ONLY,
    required = required,
    meta = emptySchemaMeta,
)

private fun colorProperty(inherits: Boolean = false) =
    property(SnyggStaticColorValue, SnyggDynamicLightColorValue, SnyggDynamicDarkColorValue, inherits = inherits)

private fun builtInDeclaration(): Declaration {
    val fontProperties = mapOf(
        Snygg.Src to property(SnyggUriValue, required = true),
        Snygg.FontStyle to property(SnyggFontStyleValue),
        Snygg.FontWeight to property(SnyggFontWeightValue),
    )
    val elementProperties = mapOf(
        Snygg.Background to colorProperty(),
        Snygg.Foreground to colorProperty(inherits = true),
        Snygg.BackgroundImage to property(SnyggUriValue),
        Snygg.ContentScale to property(SnyggContentScaleValue),
        Snygg.BorderColor to colorProperty(),
        Snygg.BorderStyle to property(), // Only accepts inherit and variables.
        Snygg.BorderWidth to property(SnyggDpSizeValue),
        Snygg.FontFamily to property(SnyggGenericFontFamilyValue, SnyggCustomFontFamilyValue, inherits = true),
        Snygg.FontSize to property(SnyggSpSizeValue, inherits = true),
        Snygg.FontStyle to property(SnyggFontStyleValue, inherits = true),
        Snygg.FontWeight to property(SnyggFontWeightValue, inherits = true),
        Snygg.LetterSpacing to property(SnyggSpSizeValue, inherits = true),
        Snygg.LineHeight to property(SnyggSpSizeValue, inherits = true),
        Snygg.Margin to property(SnyggPaddingValue),
        Snygg.Padding to property(SnyggPaddingValue),
        Snygg.ShadowColor to colorProperty(),
        Snygg.ShadowElevation to property(SnyggDpSizeValue),
        Snygg.Shape to property(
            SnyggRectangleShapeValue,
            SnyggCircleShapeValue,
            SnyggRoundedCornerDpShapeValue,
            SnyggRoundedCornerPercentShapeValue,
            SnyggCutCornerDpShapeValue,
            SnyggCutCornerPercentShapeValue,
        ),
        Snygg.Clip to property(SnyggYesValue, SnyggNoValue),
        Snygg.TextAlign to property(SnyggTextAlignValue, inherits = true),
        Snygg.TextDecorationLine to property(SnyggTextDecorationLineValue, inherits = true),
        Snygg.TextMaxLines to property(SnyggTextMaxLinesValue, inherits = true),
        Snygg.TextOverflow to property(SnyggTextOverflowValue, inherits = true),
    )

    // Decoders try encoders in order. @defines keeps the full list in declaration order;
    // element rules try inherit and variables before the encoders specific to that property.
    val implicitEncoders = setOf<SnyggValueEncoder>(SnyggInheritValue, SnyggDefinedVarValue)
    val allEncoders = buildSet {
        fontProperties.values.forEach { addAll(it.encoders) }
        elementProperties.values.forEach { addAll(it.encoders) }
        addAll(implicitEncoders)
    }
    return Declaration(
        annotationSpecs = mapOf(
            SnyggAnnotationRule.Defines to PropertySet(
                type = PropertySet.Type.SINGLE_SET,
                patternProperties = mapOf(SnyggVarValue.VariableNameRegex to property().copy(encoders = allEncoders)),
                properties = emptyMap(),
                meta = emptySchemaMeta,
            ),
            SnyggAnnotationRule.Font to PropertySet(
                type = PropertySet.Type.MULTIPLE_SETS,
                patternProperties = emptyMap(),
                properties = fontProperties,
                meta = emptySchemaMeta,
            ),
        ),
        elementsSpec = PropertySet(
            type = PropertySet.Type.SINGLE_SET,
            patternProperties = emptyMap(),
            properties = elementProperties.mapValues { (_, property) ->
                property.copy(encoders = implicitEncoders + property.encoders)
            },
            meta = emptySchemaMeta,
        ),
        meta = JsonSchemaMeta(
            title = "Snygg Stylesheet Specification",
            description = "This document describes the Snygg stylesheet specification.",
        ),
        allEncoders = allEncoders,
    )
}
