/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.text.gestures

import android.content.Context
import android.view.MotionEvent
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.keyboard.KeyData
import dev.patrickgold.florisboard.ime.keyboard.KeyboardMode
import dev.patrickgold.florisboard.ime.keyboard.isWordInput
import dev.patrickgold.florisboard.ime.text.keyboard.TextKey
import dev.patrickgold.florisboard.lib.util.ViewUtils
import kotlin.math.pow
import kotlin.math.sqrt

class GlideTypingGesture {
    /** A second pointer suppresses glide until the next ACTION_DOWN. */
    class Detector(context: Context) {
        private val prefs by FlorisPreferenceStore
        private val pointerData = PointerData(mutableListOf())
        private val keySize = ViewUtils.px2dp(context.resources.getDimension(R.dimen.key_width))
        private val listeners: ArrayList<Listener> = arrayListOf()
        private var pointerId: Int = -1
        private var thresholdScale = 1f
        private var suppressedUntilNextDown = false
        val activePointerId: Int get() = pointerId

        companion object {
            private const val MAX_DETECT_TIME = 500
            private const val VELOCITY_THRESHOLD = 0.10 // dp per ms
        }

        /** Only move events that belong to a recognized glide consume the touch. */
        fun onTouchEvent(event: MotionEvent, initialKeyData: KeyData?, currentKey: TextKey?): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        cancel()
                        suppressedUntilNextDown = false
                        thresholdScale = if (prefs.glide.sensitive.get()) 0.5f else 1f
                    } else if (pointerId != -1) {
                        cancel()
                        suppressedUntilNextDown = true
                        return false
                    }
                    if (suppressedUntilNextDown || pointerId != -1) return false
                    val pointerIndex = event.actionIndex
                    pointerId = event.getPointerId(pointerIndex)
                    pointerData.positions.add(event.position(pointerIndex))
                }
                MotionEvent.ACTION_MOVE -> {
                    if (suppressedUntilNextDown) return false
                    val pointerIndex = event.findPointerIndex(pointerId)
                    if (pointerIndex < 0) return false
                    val positions = pointerData.positions
                    for (i in 0..event.historySize) {
                        val pos = event.position(pointerIndex, i)
                        positions.add(pos)
                        if (pointerData.isActuallyGesture == null) {
                            val dist = ViewUtils.px2dp(positions.first().dist(pos))
                            val time = pos.elapsedTimeMillis.toLong() + 1L
                            if (
                                dist > keySize * thresholdScale &&
                                (dist / time) > VELOCITY_THRESHOLD * thresholdScale &&
                                initialKeyData?.isWordInput(KeyboardMode.CHARACTERS) == true &&
                                currentKey.isGlideKey()
                            ) {
                                pointerData.isActuallyGesture = true
                                // Replay the undecided prefix before publishing the point that crossed the threshold.
                                positions.take(positions.lastIndex).forEach { publish(it) }
                            } else if (time > MAX_DETECT_TIME) {
                                pointerData.isActuallyGesture = false
                            }
                        }
                        if (pointerData.isActuallyGesture == true) publish(positions.last())
                    }
                    return pointerData.isActuallyGesture ?: false
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_POINTER_UP -> {
                    if (pointerId != event.getPointerId(event.actionIndex)) return false
                    if (pointerData.isActuallyGesture == true) {
                        listeners.forEach { listener -> listener.onGlideComplete(pointerData) }
                    }
                    resetState()
                }
                MotionEvent.ACTION_CANCEL -> cancel()
            }
            return false
        }

        private fun MotionEvent.position(pointer: Int, sample: Int = historySize): Position {
            return if (sample == historySize) {
                Position(getX(pointer), getY(pointer), motionEventElapsedTimeMillis(eventTime, downTime))
            } else {
                Position(
                    getHistoricalX(pointer, sample),
                    getHistoricalY(pointer, sample),
                    motionEventElapsedTimeMillis(getHistoricalEventTime(sample), downTime),
                )
            }
        }

        private fun publish(point: Position) {
            listeners.forEach { it.onGlideAddPoint(point) }
        }

        fun registerListener(listener: Listener) {
            listeners.add(listener)
        }

        fun unregisterListener(listener: Listener) {
            listeners.remove(listener)
        }

        fun cancel() {
            if (pointerData.isActuallyGesture == true) {
                listeners.forEach { it.onGlideCancelled() }
            }
            resetState()
        }

        private fun resetState() {
            pointerData.positions.clear()
            pointerData.isActuallyGesture = null
            pointerId = -1
        }

        private fun TextKey?.isGlideKey(): Boolean {
            val key = this ?: return false
            return key.isEnabled &&
                key.isVisible &&
                key.computedData.isWordInput(KeyboardMode.CHARACTERS)
        }

        data class PointerData(
            val positions: MutableList<Position>,
            var isActuallyGesture: Boolean? = null,
        )

        data class Position(val x: Float, val y: Float, val elapsedTimeMillis: Int = 0) {
            fun dist(p2: Position): Float {
                return sqrt((p2.x - x).pow(2) + (p2.y - y).pow(2))
            }
        }
    }

    interface Listener {
        fun onGlideComplete(data: Detector.PointerData) {}

        /** Includes the earlier points once the gesture is recognized. */
        fun onGlideAddPoint(point: Detector.Position) {}

        fun onGlideCancelled() {}
    }
}

internal fun motionEventElapsedTimeMillis(eventTime: Long, downTime: Long): Int {
    return (eventTime - downTime).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
}
