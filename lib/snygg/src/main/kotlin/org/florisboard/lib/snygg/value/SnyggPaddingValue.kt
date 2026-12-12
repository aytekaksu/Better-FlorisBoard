/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.lib.snygg.value

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private const val PaddingStart = "paddingStart"
private const val PaddingTop = "paddingTop"
private const val PaddingEnd = "paddingEnd"
private const val PaddingBottom = "paddingBottom"
private const val PaddingHorizontal = "paddingHorizontal"
private const val PaddingVertical = "paddingVertical"
private const val PaddingAll = "paddingAll"

private fun SnyggValueSpecBuilder.padding(vararg sides: String) = spacedList {
    sides.forEach { +float(it, unit = "dp") }
}

data class SnyggPaddingValue(val values: PaddingValues) : SnyggValue {
    companion object : SnyggValueEncoder {
        override val spec = SnyggValueSpec {
            padding(PaddingStart, PaddingTop, PaddingEnd, PaddingBottom)
        }

        override val alternativeSpecs = listOf(
            SnyggValueSpec { padding(PaddingHorizontal, PaddingVertical) },
            SnyggValueSpec { padding(PaddingAll) },
        )

        override fun defaultValue() = SnyggPaddingValue(PaddingValues(all = 0.dp))

        override fun serialize(v: SnyggValue) = encodeValue<SnyggPaddingValue>(v) {
            snyggIdToValueMapOf(
                PaddingStart to values.calculateStartPadding(LayoutDirection.Ltr).value,
                PaddingTop to values.calculateTopPadding().value,
                PaddingEnd to values.calculateEndPadding(LayoutDirection.Ltr).value,
                PaddingBottom to values.calculateBottomPadding().value,
            )
        }

        override fun deserialize(v: String) = runCatching<SnyggValue> {
            val format = spec.takeIf { it.parsePattern.matches(v) }
                ?: alternativeSpecs.firstOrNull { it.parsePattern.matches(v) }
                ?: error("No matching spec found for \"$v\"")
            val map = snyggIdToValueMapOf()
            format.parse(v, map)
            val values = when {
                PaddingAll in map -> PaddingValues(all = map.getFloat(PaddingAll).dp)
                PaddingHorizontal in map -> PaddingValues(
                    horizontal = map.getFloat(PaddingHorizontal).dp,
                    vertical = map.getFloat(PaddingVertical).dp,
                )
                else -> PaddingValues(
                    start = map.getFloat(PaddingStart).dp,
                    top = map.getFloat(PaddingTop).dp,
                    end = map.getFloat(PaddingEnd).dp,
                    bottom = map.getFloat(PaddingBottom).dp,
                )
            }
            SnyggPaddingValue(values)
        }
    }

    override fun encoder() = Companion
}
