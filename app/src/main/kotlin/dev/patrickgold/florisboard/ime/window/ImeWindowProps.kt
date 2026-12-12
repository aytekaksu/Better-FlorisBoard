/*
 * Copyright (C) 2025-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

@file:UseSerializers(DpSizeSerializer::class)

package dev.patrickgold.florisboard.ime.window

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.takeOrElse
import androidx.compose.ui.unit.width
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import org.florisboard.lib.compose.DpSizeSerializer
import kotlin.math.sqrt

private fun Dp.constrainedHeight(constraints: ImeWindowConstraints) =
    takeOrElse { constraints.defaultProps.keyboardHeight }
        .coerceIn(constraints.minKeyboardHeight, constraints.maxKeyboardHeight)

/** Saved sizes use four keyboard rows and no Smartbar. The window spec scales them for the current layout. */
sealed interface ImeWindowProps {
    val keyboardHeight: Dp

    fun keyboardWidth(constraints: ImeWindowConstraints): Dp

    fun calcKeyMarginH(constraints: ImeWindowConstraints): Dp {
        val factor = keyboardWidth(constraints) / constraints.defKeyboardWidth
        return constraints.defKeyMarginH * sqrt(factor)
    }

    fun calcKeyMarginV(constraints: ImeWindowConstraints): Dp =
        constraints.defKeyMarginV * calcFontScale(constraints)

    fun calcFontScale(constraints: ImeWindowConstraints): Float =
        sqrt(keyboardHeight / constraints.defKeyboardHeight)

    /** The keyboard fills the space between the left, right and bottom paddings. */
    @Serializable
    data class Fixed(
        override val keyboardHeight: Dp,
        val paddingLeft: Dp,
        val paddingRight: Dp,
        val paddingBottom: Dp,
    ) : ImeWindowProps {
        /** Keep the keyboard on screen. When space runs out, preserve the left padding first. */
        fun constrained(constraints: ImeWindowConstraints.Fixed): Fixed {
            val rootBounds = constraints.rootBounds
            val height = keyboardHeight.constrainedHeight(constraints)
            val left = paddingLeft.takeOrElse { constraints.defPaddingHorizontal }.coerceIn(0.dp, rootBounds.width)
            val right = paddingRight.takeOrElse { 0.dp }.coerceIn(0.dp, rootBounds.width)
            val horizontal = (left + right).coerceIn(constraints.minPaddingHorizontal, constraints.maxPaddingHorizontal)
            val boundedLeft = horizontal.coerceAtMost(left)
            return Fixed(
                keyboardHeight = height,
                paddingLeft = boundedLeft,
                paddingRight = horizontal - boundedLeft,
                paddingBottom = paddingBottom.takeOrElse { 0.dp }
                    .coerceIn(0.dp, constraints.maxKeyboardHeight - height),
            )
        }

        override fun keyboardWidth(constraints: ImeWindowConstraints): Dp {
            val rootBounds = constraints.rootBounds
            return (rootBounds.width - paddingLeft - paddingRight).coerceIn(0.dp, rootBounds.width)
        }
    }

    /** Floating offsets are measured from the left and bottom edges of the root. */
    @Serializable
    data class Floating(
        override val keyboardHeight: Dp,
        val keyboardWidth: Dp,
        val offsetLeft: Dp,
        val offsetBottom: Dp,
    ) : ImeWindowProps {
        fun constrained(constraints: ImeWindowConstraints.Floating): Floating {
            val defaultProps = constraints.defaultProps
            val height = keyboardHeight.constrainedHeight(constraints)
            val width = keyboardWidth.takeOrElse { defaultProps.keyboardWidth }
                .coerceIn(constraints.minKeyboardWidth, constraints.maxKeyboardWidth)
            return Floating(
                keyboardHeight = height,
                keyboardWidth = width,
                offsetLeft = offsetLeft.takeOrElse { defaultProps.offsetLeft }
                    .coerceIn(0.dp, constraints.rootBounds.width - width),
                offsetBottom = offsetBottom.takeOrElse { defaultProps.offsetBottom }
                    .coerceIn(0.dp, constraints.rootBounds.height - height),
            )
        }

        override fun keyboardWidth(constraints: ImeWindowConstraints): Dp {
            return keyboardWidth
        }
    }
}
