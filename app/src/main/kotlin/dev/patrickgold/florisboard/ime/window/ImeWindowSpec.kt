/*
 * Copyright (C) 2025-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.window

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.width
import kotlin.math.abs

/**
 * The current window, including any edit in progress. Gestures use visible distances;
 * preferences store the baseline height for four keyboard rows and no Smartbar.
 */
sealed class ImeWindowSpec {
    abstract val props: ImeWindowProps
    abstract val constraints: ImeWindowConstraints
    abstract val userPreferredOptions: UserPreferredOptions

    val keyMarginH: Dp by lazy { props.calcKeyMarginH(constraints) * userPreferredOptions.keySpacingFactorH }

    val keyMarginV: Dp by lazy { props.calcKeyMarginV(constraints) * userPreferredOptions.keySpacingFactorV }

    val fontScale: Float by lazy {
        val windowScale = when (userPreferredOptions.contentScaleMode) {
            KeyboardContentScaleMode.FOLLOW_KEYBOARD_HEIGHT -> props.calcFontScale(constraints)
            KeyboardContentScaleMode.FIXED -> 1f
        }
        windowScale * userPreferredOptions.fontScale
    }

    /** Move by a finite offset for the current layout (4–6 keyboard rows, 0–2 Smartbar rows). */
    abstract fun movedBy(
        offset: DpOffset,
        rowCount: Int,
        smartbarRowCount: Int,
    ): ImeWindowSpec

    /** Resize from the dragged edges, leaving the opposite edges in place where possible. */
    abstract fun resizedBy(
        offset: DpOffset,
        handle: ImeWindowResizeHandle,
        rowCount: Int,
        smartbarRowCount: Int,
    ): ImeWindowSpec

    fun calcRowHeight(keyboardHeight: Dp): Dp = keyboardHeight / constraints.baselineRowCount

    fun calcSmartbarRowHeight(keyboardHeight: Dp): Dp {
        val defRowHeight = calcRowHeight(constraints.defKeyboardHeight)
        val rowHeight = calcRowHeight(keyboardHeight)
        return defRowHeight * constraints.smartbarStaticScalingFactor +
            rowHeight * constraints.smartbarDynamicScalingFactor
    }

    protected fun Dp.toEffective(rowCount: Int, smartbarRowCount: Int): Dp {
        require(rowCount in 4..6)
        require(smartbarRowCount in 0..2)
        return calcRowHeight(this) * rowCount + calcSmartbarRowHeight(this) * smartbarRowCount
    }

    protected fun Dp.toBaseline(rowCount: Int, smartbarRowCount: Int): Dp {
        require(rowCount in 4..6)
        require(smartbarRowCount in 0..2)
        val staticSmartbarHeight = calcRowHeight(
            constraints.defKeyboardHeight * constraints.smartbarStaticScalingFactor * smartbarRowCount,
        )
        return ((this - staticSmartbarHeight) * constraints.baselineRowCount) /
            (rowCount + constraints.smartbarDynamicScalingFactor * smartbarRowCount)
    }

    data class Fixed(
        val fixedMode: ImeWindowMode.Fixed,
        override val props: ImeWindowProps.Fixed,
        override val constraints: ImeWindowConstraints.Fixed,
        override val userPreferredOptions: UserPreferredOptions,
    ) : ImeWindowSpec() {
        override fun movedBy(
            offset: DpOffset,
            rowCount: Int,
            smartbarRowCount: Int,
        ): ImeWindowSpec {
            var paddingLeft = props.paddingLeft
            var paddingRight = props.paddingRight

            if (offset.x < 0.dp) {
                paddingLeft = (props.paddingLeft + offset.x).coerceAtLeast(0.dp)
                paddingRight -= paddingLeft - props.paddingLeft
            } else {
                paddingRight = (props.paddingRight - offset.x).coerceAtLeast(0.dp)
                paddingLeft -= paddingRight - props.paddingRight
            }

            if (fixedMode == ImeWindowMode.Fixed.NORMAL && paddingLeft != 0.dp && paddingRight != 0.dp &&
                abs((paddingLeft - paddingRight).value).dp <= constraints.snapToCenterWidth
            ) {
                val average = (paddingLeft + paddingRight) / 2
                paddingLeft = average
                paddingRight = average
            }

            val height = props.keyboardHeight.toEffective(rowCount, smartbarRowCount)
            val paddingBottom = (props.paddingBottom - offset.y)
                .coerceAtMost(constraints.maxKeyboardHeight - height)
                .coerceAtLeast(0.dp)

            val newProps = props.copy(
                paddingLeft = paddingLeft,
                paddingRight = paddingRight,
                paddingBottom = paddingBottom,
            ).constrained(constraints)
            return copy(props = newProps)
        }

        override fun resizedBy(
            offset: DpOffset,
            handle: ImeWindowResizeHandle,
            rowCount: Int,
            smartbarRowCount: Int,
        ): ImeWindowSpec {
            val height = props.keyboardHeight.toEffective(rowCount, smartbarRowCount)
            val resizedHeight = when {
                handle.top -> (height - offset.y)
                    .coerceAtLeast(constraints.minKeyboardHeight.toEffective(rowCount, smartbarRowCount))
                    .coerceAtMost(constraints.maxKeyboardHeight - props.paddingBottom)
                handle.bottom -> (height + offset.y)
                    .coerceAtLeast(constraints.minKeyboardHeight.toEffective(rowCount, smartbarRowCount))
                    .coerceAtMost(height + props.paddingBottom)
                else -> height
            }

            fun boundedPadding(requested: Dp, opposite: Dp) = requested
                .coerceAtLeast(constraints.minPaddingHorizontal - opposite)
                .coerceAtLeast(0.dp)
                .coerceAtMost(max(constraints.rootBounds.width - opposite - constraints.minKeyboardWidth, 0.dp))

            val newProps = ImeWindowProps.Fixed(
                keyboardHeight = resizedHeight.toBaseline(rowCount, smartbarRowCount),
                paddingLeft = if (handle.left) {
                    boundedPadding(props.paddingLeft + offset.x, props.paddingRight)
                } else props.paddingLeft,
                paddingRight = if (handle.right) {
                    boundedPadding(props.paddingRight - offset.x, props.paddingLeft)
                } else props.paddingRight,
                paddingBottom = if (handle.bottom) {
                    props.paddingBottom + (height - resizedHeight)
                } else props.paddingBottom,
            ).constrained(constraints)
            return copy(props = newProps)
        }
    }

    data class Floating(
        val floatingMode: ImeWindowMode.Floating,
        override val props: ImeWindowProps.Floating,
        override val constraints: ImeWindowConstraints.Floating,
        override val userPreferredOptions: UserPreferredOptions,
    ) : ImeWindowSpec() {
        override fun movedBy(
            offset: DpOffset,
            rowCount: Int,
            smartbarRowCount: Int,
        ): ImeWindowSpec {
            val newProps = props.copy(
                offsetLeft = props.offsetLeft + offset.x,
                offsetBottom = props.offsetBottom - offset.y,
            ).constrained(constraints)
            return copy(props = newProps)
        }

        override fun resizedBy(
            offset: DpOffset,
            handle: ImeWindowResizeHandle,
            rowCount: Int,
            smartbarRowCount: Int,
        ): ImeWindowSpec {
            val height = props.keyboardHeight.toEffective(rowCount, smartbarRowCount)
            var resizedHeight = height
            if (handle.top || handle.bottom) {
                val requested = if (handle.top) {
                    val offsetTop = constraints.rootBounds.height - height - props.offsetBottom
                    height - offset.y.coerceAtLeast(-offsetTop)
                } else {
                    height + offset.y.coerceAtLeast(-props.offsetBottom)
                }
                resizedHeight = requested
                    .coerceAtLeast(constraints.minKeyboardHeight.toEffective(rowCount, smartbarRowCount))
                    .coerceAtMost(constraints.maxKeyboardHeight)
            }

            val width = props.keyboardWidth
            var resizedWidth = width
            if (handle.left || handle.right) {
                val requested = if (handle.left) {
                    width - offset.x.coerceAtLeast(-props.offsetLeft)
                } else {
                    width + offset.x
                }
                resizedWidth = requested.coerceIn(constraints.minKeyboardWidth..constraints.maxKeyboardWidth)
                    .coerceAtMost(constraints.rootBounds.width - props.offsetLeft)
            }

            // Anchor the opposite corner in visible units, before converting back to the saved height.
            val newProps = ImeWindowProps.Floating(
                keyboardHeight = resizedHeight.toBaseline(rowCount, smartbarRowCount),
                keyboardWidth = resizedWidth,
                offsetLeft = if (handle.left) props.offsetLeft - (resizedWidth - width) else props.offsetLeft,
                offsetBottom = if (handle.bottom) props.offsetBottom - (resizedHeight - height) else props.offsetBottom,
            ).constrained(constraints)
            return copy(props = newProps)
        }
    }

    data class UserPreferredOptions(
        val keySpacingFactorH: Float,
        val keySpacingFactorV: Float,
        val fontScale: Float,
        val contentScaleMode: KeyboardContentScaleMode = KeyboardContentScaleMode.FOLLOW_KEYBOARD_HEIGHT,
    )

    companion object {
        /** Used until the root is measured; its size need not fit the zero-sized root. */
        val Fallback: ImeWindowSpec = Fixed(
            fixedMode = ImeWindowMode.Fixed.NORMAL,
            props = ImeWindowProps.Fixed(
                keyboardHeight = 250.dp,
                paddingLeft = 0.dp,
                paddingRight = 0.dp,
                paddingBottom = 0.dp,
            ),
            userPreferredOptions = UserPreferredOptions(
                keySpacingFactorH = 1f,
                keySpacingFactorV = 1f,
                fontScale = 1f,
            ),
            constraints = ImeWindowConstraints.of(ImeInsets.Root.Zero, ImeWindowMode.Fixed.NORMAL),
        )
    }
}
