/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.autocorrect.api

import android.os.Bundle

data class AutocorrectKeyGeometry(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

data class AutocorrectTouchPoint(
    val text: String,
    val x: Float,
    val y: Float,
)

data class AutocorrectGesturePoint(
    val x: Float,
    val y: Float,
    val elapsedTimeMillis: Int,
)

enum class AutocorrectInputMode {
    TYPING,
    GESTURE,
}

/**
 * Optional normalized keyboard geometry and pointer data for engines which perform key-proximity
 * scoring or gesture decoding. Coordinates are in the range 0..1 and contain no physical screen
 * location.
 */
data class AutocorrectInputTrace(
    val keys: List<AutocorrectKeyGeometry>,
    val points: List<AutocorrectTouchPoint>,
    val gesturePoints: List<AutocorrectGesturePoint> = emptyList(),
    val mode: AutocorrectInputMode = AutocorrectInputMode.TYPING,
) {
    companion object {
        val Empty = AutocorrectInputTrace(emptyList(), emptyList())
    }
}

internal fun AutocorrectInputTrace.toBundle() = Bundle().apply {
    putTraceList(TraceKeys.KEYS, keys, AutocorrectPluginContract.MAX_TRACE_KEY_COUNT) { key ->
        putString(TraceKeys.TEXT, key.text.takeWireChars(TraceLimits.TEXT_CHARS))
        putFloat(TraceKeys.LEFT, key.left.normalized())
        putFloat(TraceKeys.TOP, key.top.normalized())
        putFloat(TraceKeys.RIGHT, key.right.normalized())
        putFloat(TraceKeys.BOTTOM, key.bottom.normalized())
    }
    putTraceList(TraceKeys.POINTS, points, AutocorrectPluginContract.MAX_TRACE_POINT_COUNT) { point ->
        putString(TraceKeys.TEXT, point.text.takeWireChars(TraceLimits.TEXT_CHARS))
        putFloat(TraceKeys.X, point.x.normalized())
        putFloat(TraceKeys.Y, point.y.normalized())
    }
    putTraceList(TraceKeys.GESTURE_POINTS, gesturePoints, AutocorrectPluginContract.MAX_GESTURE_POINT_COUNT) { point ->
        putFloat(TraceKeys.X, point.x.normalized())
        putFloat(TraceKeys.Y, point.y.normalized())
        putInt(TraceKeys.ELAPSED_TIME_MILLIS, point.elapsedTimeMillis.coerceIn(0, TraceLimits.MAX_ELAPSED_TIME_MILLIS))
    }
    putString(TraceKeys.MODE, mode.name)
}

internal fun Bundle.toAutocorrectInputTrace() = AutocorrectInputTrace(
    keys = readTraceList(TraceKeys.KEYS, AutocorrectPluginContract.MAX_TRACE_KEY_COUNT) {
        AutocorrectKeyGeometry(
            text = traceText() ?: return@readTraceList null,
            left = getFloat(TraceKeys.LEFT).normalized(),
            top = getFloat(TraceKeys.TOP).normalized(),
            right = getFloat(TraceKeys.RIGHT).normalized(),
            bottom = getFloat(TraceKeys.BOTTOM).normalized(),
        )
    },
    points = readTraceList(TraceKeys.POINTS, AutocorrectPluginContract.MAX_TRACE_POINT_COUNT) {
        AutocorrectTouchPoint(
            text = traceText() ?: return@readTraceList null,
            x = getFloat(TraceKeys.X).normalized(),
            y = getFloat(TraceKeys.Y).normalized(),
        )
    },
    gesturePoints = readTraceList(TraceKeys.GESTURE_POINTS, AutocorrectPluginContract.MAX_GESTURE_POINT_COUNT) {
        AutocorrectGesturePoint(
            x = getFloat(TraceKeys.X).normalized(),
            y = getFloat(TraceKeys.Y).normalized(),
            elapsedTimeMillis = getInt(TraceKeys.ELAPSED_TIME_MILLIS).coerceIn(0, TraceLimits.MAX_ELAPSED_TIME_MILLIS),
        )
    },
    mode = getString(TraceKeys.MODE)?.let { value ->
        AutocorrectInputMode.entries.firstOrNull { it.name == value }
    } ?: AutocorrectInputMode.TYPING,
)

private inline fun <T> Bundle.putTraceList(name: String, values: List<T>, limit: Int, write: Bundle.(T) -> Unit) {
    val items = ArrayList<Bundle>(minOf(values.size, limit))
    values.asSequence().take(limit).mapTo(items) { value -> Bundle().apply { write(value) } }
    putParcelableArrayList(name, items)
}

@Suppress("DEPRECATION")
private inline fun <T : Any> Bundle.readTraceList(name: String, limit: Int, read: Bundle.() -> T?): List<T> =
    // Invalid items still count toward the wire limit.
    getParcelableArrayList<Bundle>(name).orEmpty().asSequence().take(limit).mapNotNullTo(ArrayList(), read)

private fun Bundle.traceText(): String? = getString(TraceKeys.TEXT)
    ?.takeWireChars(TraceLimits.TEXT_CHARS)
    ?.takeIf(String::isNotBlank)

private fun Float.normalized() = takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f

private object TraceLimits {
    const val TEXT_CHARS = 8
    const val MAX_ELAPSED_TIME_MILLIS = 60_000
}

private object TraceKeys {
    const val KEYS = "keys"
    const val POINTS = "points"
    const val GESTURE_POINTS = "gesturePoints"
    const val MODE = "mode"
    const val TEXT = "text"
    const val LEFT = "left"
    const val TOP = "top"
    const val RIGHT = "right"
    const val BOTTOM = "bottom"
    const val X = "x"
    const val Y = "y"
    const val ELAPSED_TIME_MILLIS = "elapsedTimeMillis"
}
