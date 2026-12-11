/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.nlp.plugin

import dev.patrickgold.florisboard.ime.keyboard.KeyData
import dev.patrickgold.florisboard.ime.keyboard.isAutocorrectTraceInput
import dev.patrickgold.florisboard.ime.text.keyboard.AutocorrectInputLayoutSnapshot
import dev.patrickgold.florisboard.ime.text.keyboard.isTraceCompatibleWith
import org.florisboard.autocorrect.api.AutocorrectInputTrace
import org.florisboard.autocorrect.api.AutocorrectPluginContract
import org.florisboard.autocorrect.api.AutocorrectTouchPoint

/** The host holds its monitor while reading or changing this bounded tap buffer. */
internal class AutocorrectTapTrace {
    private val points = mutableListOf<AutocorrectTouchPoint>()
    private var layout: AutocorrectInputLayoutSnapshot? = null

    /** Ignored taps keep the trace valid. Only an incompatible layout invalidates it. */
    fun appendIfCompatible(data: KeyData, input: AutocorrectInputLayoutSnapshot, x: Float, y: Float): Boolean {
        if (!data.isAutocorrectTraceInput(input.mode) || input.width <= 0f || input.height <= 0f) return true
        val text = data.asString(isForDisplay = false).takeIf { it.isNotBlank() } ?: return true
        if (layout?.isTraceCompatibleWith(input) == false) return false
        if (layout == null) layout = input
        if (points.size < AutocorrectPluginContract.MAX_TRACE_POINT_COUNT) {
            points.add(AutocorrectTouchPoint(text, x / input.width, y / input.height))
        }
        return true
    }

    fun updateLayout(input: AutocorrectInputLayoutSnapshot): Boolean {
        val previous = layout ?: return true
        if (!previous.isTraceCompatibleWith(input)) return false
        layout = input
        return true
    }

    fun snapshot(word: String): AutocorrectInputTrace? =
        if (traceTextMatches(points, word)) AutocorrectInputTrace(layout?.keys.orEmpty(), points.toList()) else null

    fun clear() {
        points.clear()
        layout = null
    }
}

/** Compare in place to avoid making a joined copy of sensitive input. */
internal fun traceTextMatches(points: List<AutocorrectTouchPoint>, expectedText: String): Boolean {
    var offset = 0
    for (point in points) {
        if (!expectedText.startsWith(point.text, offset)) return false
        offset += point.text.length
    }
    return offset == expectedText.length
}
