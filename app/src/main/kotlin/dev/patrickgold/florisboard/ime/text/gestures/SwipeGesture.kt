/*
 * Copyright (C) 2020-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.text.gestures

import android.view.MotionEvent
import android.view.VelocityTracker
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.lib.Pointer
import dev.patrickgold.florisboard.lib.PointerMap
import dev.patrickgold.florisboard.lib.util.ViewUtils
import kotlin.math.abs
import kotlin.math.atan2

abstract class SwipeGesture {
    /** Each active pointer keeps its own start and last reported movement. */
    class Detector(private val listener: Listener) {
        private val prefs by FlorisPreferenceStore

        private val pointerMap = PointerMap { GesturePointer() }
        private val velocityTracker: VelocityTracker = VelocityTracker.obtain()

        fun onTouchEvent(event: MotionEvent) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                resetState()
            }
            velocityTracker.addMovement(event)
        }

        fun onTouchDown(event: MotionEvent, pointer: Pointer) {
            pointerMap.add(pointer.id, pointer.index)?.let { gesturePointer ->
                gesturePointer.firstX = ViewUtils.px2dp(event.getX(pointer.index))
                gesturePointer.firstY = ViewUtils.px2dp(event.getY(pointer.index))
                gesturePointer.lastX = gesturePointer.firstX
                gesturePointer.lastY = gesturePointer.firstY
            }
        }

        fun onTouchMove(event: MotionEvent, pointer: Pointer, alwaysTriggerOnMove: Boolean): Boolean {
            val gesture = pointerMap.findById(pointer.id) ?: return false
            gesture.index = pointer.index
            val currentX = ViewUtils.px2dp(event.getX(pointer.index))
            val currentY = ViewUtils.px2dp(event.getY(pointer.index))
            val absDiffX = currentX - gesture.firstX
            val absDiffY = currentY - gesture.firstY
            val relDiffX = currentX - gesture.lastX
            val relDiffY = currentY - gesture.lastY
            val threshold = distanceThreshold()
            if (!alwaysTriggerOnMove && !exceeds(relDiffX, relDiffY, threshold / 2.0)) return false

            gesture.lastX = currentX
            gesture.lastY = currentY
            val direction = detectDirection(relDiffX.toDouble(), relDiffY.toDouble())
            val unitWidth = threshold / 4.0
            val previousX = gesture.absUnitCountX
            val previousY = gesture.absUnitCountY
            gesture.absUnitCountX = (absDiffX / unitWidth).toInt()
            gesture.absUnitCountY = (absDiffY / unitWidth).toInt()
            return listener.onSwipe(
                Event(
                    direction = direction,
                    type = Type.TOUCH_MOVE,
                    pointerId = pointer.id,
                    absUnitCountX = gesture.absUnitCountX,
                    absUnitCountY = gesture.absUnitCountY,
                    relUnitCountX = gesture.absUnitCountX - previousX,
                    relUnitCountY = gesture.absUnitCountY - previousY,
                ),
            )
        }

        fun onTouchUp(event: MotionEvent, pointer: Pointer): Boolean {
            val gesture = pointerMap.findById(pointer.id) ?: return false
            val diffX = ViewUtils.px2dp(event.getX(pointer.index)) - gesture.firstX
            val diffY = ViewUtils.px2dp(event.getY(pointer.index)) - gesture.firstY
            velocityTracker.computeCurrentVelocity(1000)
            val velocityX = ViewUtils.px2dp(velocityTracker.getXVelocity(pointer.id))
            val velocityY = ViewUtils.px2dp(velocityTracker.getYVelocity(pointer.id))
            val speedThreshold = prefs.gestures.swipeVelocityThreshold.get().toDouble()
            val threshold = distanceThreshold()
            val swipeEvent = if (exceeds(diffX, diffY, threshold) && exceeds(velocityX, velocityY, speedThreshold)) {
                val direction = detectDirection(diffX.toDouble(), diffY.toDouble())
                val unitWidth = threshold / 4.0
                val unitsX = (diffX / unitWidth).toInt()
                val unitsY = (diffY / unitWidth).toInt()
                Event(
                    direction = direction,
                    type = Type.TOUCH_UP,
                    pointerId = pointer.id,
                    absUnitCountX = unitsX,
                    absUnitCountY = unitsY,
                    relUnitCountX = unitsX,
                    relUnitCountY = unitsY,
                )
            } else {
                null
            }
            // A listener can reuse this pointer immediately.
            pointerMap.removeById(pointer.id)
            return swipeEvent?.let(listener::onSwipe) ?: false
        }

        @Suppress("UNUSED_PARAMETER")
        fun onTouchCancel(event: MotionEvent, pointer: Pointer) {
            pointerMap.removeById(pointer.id)
        }

        private fun distanceThreshold() = prefs.gestures.swipeDistanceThreshold.get().dp.value.toDouble()

        private fun exceeds(x: Float, y: Float, threshold: Double) = abs(x) > threshold || abs(y) > threshold

        /** Clockwise from the positive x-axis in Android screen coordinates. */
        private fun detectDirection(diffX: Double, diffY: Double): Direction {
            val degrees = (Math.toDegrees(atan2(diffY, diffX)) + 360) % 360
            val diffAngle = degrees / 360.0
            return when {
                diffAngle >= (1/16.0) && diffAngle < (3/16.0) ->        Direction.DOWN_RIGHT
                diffAngle >= (3/16.0) && diffAngle < (5/16.0) ->        Direction.DOWN
                diffAngle >= (5/16.0) && diffAngle < (7/16.0) ->        Direction.DOWN_LEFT
                diffAngle >= (7/16.0) && diffAngle < (9/16.0) ->        Direction.LEFT
                diffAngle >= (9/16.0) && diffAngle < (11/16.0) ->       Direction.UP_LEFT
                diffAngle >= (11/16.0) && diffAngle < (13/16.0) ->      Direction.UP
                diffAngle >= (13/16.0) && diffAngle < (15/16.0) ->      Direction.UP_RIGHT
                else ->                                                 Direction.RIGHT
            }
        }

        private fun resetState() {
            pointerMap.clear()
            velocityTracker.clear()
        }

        class GesturePointer : Pointer() {
            var firstX: Float = 0.0f
            var firstY: Float = 0.0f
            var lastX: Float = 0.0f
            var lastY: Float = 0.0f
            var absUnitCountX: Int = 0
            var absUnitCountY: Int = 0

            override fun reset() {
                super.reset()
                firstX = 0.0f
                firstY = 0.0f
                lastX = 0.0f
                lastY = 0.0f
                absUnitCountX = 0
                absUnitCountY = 0
            }
        }
    }

    interface Listener {
        fun onSwipe(event: Event): Boolean
    }

    /**
     * Absolute units count from touch down. Relative units count from the last reported move;
     * on release both describe the entire swipe.
     */
    data class Event(
        val direction: Direction,
        val type: Type,
        val pointerId: Int,
        val absUnitCountX: Int,
        val absUnitCountY: Int,
        val relUnitCountX: Int,
        val relUnitCountY: Int,
    )

    enum class Direction {
        UP_LEFT,
        UP,
        UP_RIGHT,
        RIGHT,
        DOWN_RIGHT,
        DOWN,
        DOWN_LEFT,
        LEFT;
    }

    enum class Type {
        TOUCH_UP,
        TOUCH_MOVE;
    }
}
