/*
 * Copyright (C) 2025-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.window

import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass

/**
 * The form factor describes the size class of a window, and takes a guess at the type of device and orientation.
 *
 * @property sizeClass The size class of the window, as calculated by androidx. Refer to the
 *  [Android documentation](https://developer.android.com/develop/ui/compose/layouts/adaptive/use-window-size-classes)
 *  for more information.
 * @property typeGuess The type guess of device and orientation on a best-effort basis. May be incorrect.
 */
data class ImeFormFactor(
    val sizeClass: WindowSizeClass,
    val typeGuess: Type,
) {
    /**
     * Identifies a type guess.
     */
    enum class Type {
        PHONE_PORTRAIT,
        PHONE_LANDSCAPE,
        TABLET_PORTRAIT,
        TABLET_LANDSCAPE,
        LARGE_TABLET,
        DESKTOP;
    }

    companion object {
        /**
         * The form factor for a zero-size window.
         */
        val Zero = of(DpRect(0.dp, 0.dp, 0.dp, 0.dp))

        /**
         * Constructs a new form factor based on a given root window size.
         *
         * @param boundsDp The root window bounds in dp.
         */
        fun of(boundsDp: DpRect): ImeFormFactor {
            val breakpoints = WindowSizeClass.Companion
            val sizeClass = WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(
                widthDp = boundsDp.width.value,
                heightDp = boundsDp.height.value,
            )
            val typeGuess = when {
                sizeClass.isWidthAtLeastBreakpoint(breakpoints.WIDTH_DP_EXTRA_LARGE_LOWER_BOUND) -> {
                    Type.DESKTOP
                }
                sizeClass.isWidthAtLeastBreakpoint(breakpoints.WIDTH_DP_LARGE_LOWER_BOUND) -> {
                    Type.LARGE_TABLET
                }
                sizeClass.isAtLeastBreakpoint(
                    breakpoints.WIDTH_DP_MEDIUM_LOWER_BOUND,
                    breakpoints.HEIGHT_DP_EXPANDED_LOWER_BOUND,
                ) -> {
                    Type.TABLET_PORTRAIT
                }
                sizeClass.isAtLeastBreakpoint(
                    breakpoints.WIDTH_DP_EXPANDED_LOWER_BOUND,
                    breakpoints.HEIGHT_DP_MEDIUM_LOWER_BOUND,
                ) -> {
                    Type.TABLET_LANDSCAPE
                }
                sizeClass.isHeightAtLeastBreakpoint(breakpoints.HEIGHT_DP_MEDIUM_LOWER_BOUND) -> {
                    Type.PHONE_PORTRAIT
                }
                else -> Type.PHONE_LANDSCAPE
            }
            return ImeFormFactor(sizeClass, typeGuess)
        }
    }
}
