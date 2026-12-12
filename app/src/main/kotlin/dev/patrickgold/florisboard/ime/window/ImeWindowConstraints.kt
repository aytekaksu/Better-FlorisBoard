/*
 * Copyright (C) 2025-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.window

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.width

private class ScaledAxis(baseline: Dp, limit: Dp, minFactor: Float, maxFactor: Float, defaultFactor: Float) {
    val minimum = (baseline * minFactor).coerceAtMost(limit)
    val maximum = (baseline * maxFactor).coerceIn(minimum, limit)
    val default = (baseline * defaultFactor).coerceIn(minimum, maximum)
}

private class FixedSizing(
    val minHeightFactor: Float,
    val maxHeightFactor: Float,
    val defHeightFactor: Float,
    val keyMarginH: Dp,
    val keyMarginV: Dp,
)

private fun ImeFormFactor.Type.fixedSizing(): FixedSizing = when (this) {
    ImeFormFactor.Type.DESKTOP,
    ImeFormFactor.Type.LARGE_TABLET -> FixedSizing(0.27f, 0.64f, 0.35f, 6.dp, 6.dp)
    ImeFormFactor.Type.TABLET_LANDSCAPE -> FixedSizing(0.27f, 0.64f, 0.35f, 2.dp, 5.dp)
    ImeFormFactor.Type.TABLET_PORTRAIT -> FixedSizing(0.17f, 0.38f, 0.22f, 5.dp, 5.dp)
    ImeFormFactor.Type.PHONE_LANDSCAPE -> FixedSizing(0.35f, 0.66f, 0.47f, 2.dp, 5.dp)
    ImeFormFactor.Type.PHONE_PORTRAIT -> FixedSizing(0.16f, 0.46f, 0.26f, 2.dp, 5.dp)
}

private class FloatingSizing(
    val minWidthFactor: Float,
    val maxWidthFactor: Float,
    val defWidthFactor: Float,
    val minHeightFactor: Float,
    val maxHeightFactor: Float,
    val defHeightFactor: Float,
    val keyMarginH: Dp,
    val keyMarginV: Dp,
)

private fun ImeFormFactor.Type.floatingSizing(): FloatingSizing = when (this) {
    ImeFormFactor.Type.DESKTOP,
    ImeFormFactor.Type.LARGE_TABLET -> FloatingSizing(0.25f, 0.48f, 0.30f, 0.25f, 0.55f, 0.35f, 2.dp, 5.dp)
    ImeFormFactor.Type.TABLET_LANDSCAPE -> FloatingSizing(0.25f, 0.48f, 0.30f, 0.30f, 0.55f, 0.35f, 2.dp, 5.dp)
    ImeFormFactor.Type.TABLET_PORTRAIT -> FloatingSizing(0.40f, 0.70f, 0.45f, 0.18f, 0.35f, 0.22f, 2.dp, 5.dp)
    ImeFormFactor.Type.PHONE_LANDSCAPE -> FloatingSizing(0.28f, 0.40f, 0.30f, 0.28f, 0.60f, 0.45f, 1.5.dp, 3.dp)
    ImeFormFactor.Type.PHONE_PORTRAIT -> FloatingSizing(0.55f, 0.90f, 0.65f, 0.20f, 0.40f, 0.22f, 2.dp, 5.dp)
}

/**
 * Limits and defaults for finite, non-negative root bounds.
 * Clamp in order so `0dp <= min <= default <= max` even for an empty root.
 */
sealed class ImeWindowConstraints(rootInsets: ImeInsets.Root) {
    val rootBounds = rootInsets.boundsDp
    val formFactor = rootInsets.formFactor

    protected val baselineScreen = BaselineScreens.getValue(formFactor.typeGuess)

    abstract val minKeyboardWidth: Dp
    abstract val maxKeyboardWidth: Dp
    abstract val defKeyboardWidth: Dp

    abstract val minKeyboardHeight: Dp
    abstract val maxKeyboardHeight: Dp
    abstract val defKeyboardHeight: Dp

    abstract val defKeyMarginH: Dp
    abstract val defKeyMarginV: Dp

    val baselineRowCount = 4f
    val smartbarDynamicScalingFactor = 0.20f
    val smartbarStaticScalingFactor = 0.753f - smartbarDynamicScalingFactor

    val resizeHandleTouchSize = 48.dp
    val resizeHandleTouchOffsetFloating = resizeHandleTouchSize / 2
    val resizeHandleDrawSize = 32.dp
    val resizeHandleDrawPadding = (resizeHandleTouchSize - resizeHandleDrawSize) / 2
    val resizeHandleDrawThickness = resizeHandleDrawSize / 4
    val resizeHandleDrawCornerRadius = resizeHandleDrawSize / 2

    val dockToFixedHeight = if (formFactor.typeGuess == ImeFormFactor.Type.PHONE_LANDSCAPE) 50.dp else 80.dp
    val dockToFixedBorder = 2.dp

    abstract val defaultProps: ImeWindowProps

    class Fixed internal constructor(rootInsets: ImeInsets.Root, compact: Boolean) :
        ImeWindowConstraints(rootInsets) {
        private val availableWidth = rootBounds.width - if (compact) 50.dp else 0.dp
        private val widthFloor = if (formFactor.typeGuess == ImeFormFactor.Type.TABLET_PORTRAIT) 400.dp else 250.dp
        override val minKeyboardWidth = min(availableWidth, widthFloor).coerceIn(0.dp, rootBounds.width)
        override val maxKeyboardWidth = availableWidth.coerceAtLeast(minKeyboardWidth)
        override val defKeyboardWidth = (rootBounds.width - if (compact) 70.dp else 0.dp)
            .coerceAtLeast(minKeyboardWidth)

        val minPaddingHorizontal = rootBounds.width - maxKeyboardWidth
        val maxPaddingHorizontal = rootBounds.width - minKeyboardWidth
        val defPaddingHorizontal = rootBounds.width - defKeyboardWidth

        private val sizing = formFactor.typeGuess.fixedSizing()
        private val height = ScaledAxis(
            baselineScreen.height, rootBounds.height,
            sizing.minHeightFactor, sizing.maxHeightFactor, sizing.defHeightFactor,
        )
        override val minKeyboardHeight = height.minimum
        override val maxKeyboardHeight = height.maximum
        override val defKeyboardHeight = if (compact) {
            (height.default * 0.8f).coerceAtLeast(minKeyboardHeight)
        } else height.default
        override val defKeyMarginH = sizing.keyMarginH
        override val defKeyMarginV = sizing.keyMarginV

        val snapToCenterWidth = when (formFactor.typeGuess) {
            ImeFormFactor.Type.DESKTOP -> 80.dp
            ImeFormFactor.Type.LARGE_TABLET,
            ImeFormFactor.Type.TABLET_LANDSCAPE,
            ImeFormFactor.Type.TABLET_PORTRAIT -> 64.dp
            ImeFormFactor.Type.PHONE_LANDSCAPE -> 48.dp
            ImeFormFactor.Type.PHONE_PORTRAIT -> 32.dp
        }

        override val defaultProps = ImeWindowProps.Fixed(
            keyboardHeight = defKeyboardHeight,
            paddingLeft = if (compact) defPaddingHorizontal else 0.dp,
            paddingRight = 0.dp,
            paddingBottom = if (compact) height.default - defKeyboardHeight else 0.dp,
        )
    }

    class Floating internal constructor(rootInsets: ImeInsets.Root) : ImeWindowConstraints(rootInsets) {
        private val sizing = formFactor.typeGuess.floatingSizing()
        private val width = ScaledAxis(
            baselineScreen.width, rootBounds.width,
            sizing.minWidthFactor, sizing.maxWidthFactor, sizing.defWidthFactor,
        )
        private val height = ScaledAxis(
            baselineScreen.height, rootBounds.height,
            sizing.minHeightFactor, sizing.maxHeightFactor, sizing.defHeightFactor,
        )
        override val minKeyboardWidth = width.minimum
        override val maxKeyboardWidth = width.maximum
        override val defKeyboardWidth = width.default
        override val minKeyboardHeight = height.minimum
        override val maxKeyboardHeight = height.maximum
        override val defKeyboardHeight = height.default
        override val defKeyMarginH = sizing.keyMarginH
        override val defKeyMarginV = sizing.keyMarginV

        override val defaultProps = ImeWindowProps.Floating(
            keyboardHeight = defKeyboardHeight,
            keyboardWidth = defKeyboardWidth,
            offsetLeft = 60.dp.coerceAtMost(rootBounds.width - defKeyboardWidth),
            offsetBottom = 60.dp.coerceAtMost(rootBounds.height - defKeyboardHeight),
        )
    }

    companion object {
        val BaselineScreens = mapOf(
            ImeFormFactor.Type.PHONE_PORTRAIT to DpSize(width = 395.dp, height = 875.dp),
            ImeFormFactor.Type.PHONE_LANDSCAPE to DpSize(width = 835.dp, height = 365.dp),
            ImeFormFactor.Type.TABLET_PORTRAIT to DpSize(width = 800.dp, height = 1310.dp),
            ImeFormFactor.Type.TABLET_LANDSCAPE to DpSize(width = 850.dp, height = 800.dp),
            ImeFormFactor.Type.LARGE_TABLET to DpSize(width = 1335.dp, height = 775.dp),
            ImeFormFactor.Type.DESKTOP to DpSize(width = 0.dp, height = 0.dp),
        )

        fun of(rootInsets: ImeInsets.Root, fixedMode: ImeWindowMode.Fixed): Fixed = when (fixedMode) {
            ImeWindowMode.Fixed.NORMAL, ImeWindowMode.Fixed.THUMBS -> Fixed(rootInsets, compact = false)
            ImeWindowMode.Fixed.COMPACT -> Fixed(rootInsets, compact = true)
        }

        fun of(rootInsets: ImeInsets.Root, floatingMode: ImeWindowMode.Floating): Floating = when (floatingMode) {
            ImeWindowMode.Floating.NORMAL -> Floating(rootInsets)
        }
    }
}
