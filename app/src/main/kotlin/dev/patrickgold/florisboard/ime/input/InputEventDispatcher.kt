/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.input

import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.collection.SparseArrayCompat
import androidx.collection.isNotEmpty
import androidx.collection.set
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.keyboard.KeyData
import dev.patrickgold.florisboard.ime.text.gestures.SwipeAction
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps semantic input callbacks ordered around asynchronous input operations without delaying
 * raw touch handling, feedback, long presses, or key-repeat timers.
 */
internal class OrderedInputEventQueue {
    private class Barrier(
        val onLaterInputQueued: () -> Unit,
        val onInvalidated: () -> Unit,
        val start: ((() -> Unit) -> Unit),
    ) {
        var wasLaterInputSignalled = false
    }

    private val entries = ArrayDeque<() -> Unit>()
    private var activeBarrier: Barrier? = null
    private var isDraining = false

    @Synchronized
    fun dispatch(action: () -> Unit) {
        if (activeBarrier == null && (entries.isEmpty() || isDraining)) {
            action()
        } else {
            enqueue(action)
        }
    }

    @Synchronized
    fun defer(
        onLaterInputQueued: () -> Unit = {},
        onInvalidated: () -> Unit = {},
        start: ((() -> Unit) -> Unit),
    ) {
        val barrier = Barrier(onLaterInputQueued, onInvalidated, start)
        if (isDraining && activeBarrier == null) {
            startBarrier(barrier)
        } else {
            enqueue { startBarrier(barrier) }
        }
    }

    private fun enqueue(action: () -> Unit) {
        signalLaterInput()
        entries.addLast(action)
        drain()
    }

    @Synchronized
    fun invalidate() {
        val invalidatedBarrier = activeBarrier
        activeBarrier = null
        entries.clear()
        runCatching { invalidatedBarrier?.onInvalidated?.invoke() }
    }

    private fun signalLaterInput() {
        val barrier = activeBarrier ?: return
        if (barrier.wasLaterInputSignalled) return
        barrier.wasLaterInputSignalled = true
        // Hooks must be fast and non-blocking. They may complete this barrier reentrantly.
        barrier.onLaterInputQueued()
    }

    @Synchronized
    private fun complete(barrier: Barrier) {
        if (activeBarrier !== barrier) return
        activeBarrier = null
        drain()
    }

    private fun drain() {
        if (isDraining || activeBarrier != null) return
        isDraining = true
        var firstError: Throwable? = null
        try {
            while (activeBarrier == null && entries.isNotEmpty()) {
                try {
                    entries.removeFirst().invoke()
                } catch (error: Throwable) {
                    if (firstError == null) {
                        firstError = error
                    } else {
                        firstError.addSuppressed(error)
                    }
                }
            }
        } finally {
            isDraining = false
        }
        firstError?.let { throw it }
    }

    private fun startBarrier(barrier: Barrier) {
        activeBarrier = barrier
        try {
            barrier.start { complete(barrier) }
        } catch (error: Throwable) {
            complete(barrier)
            throw error
        }
        if (activeBarrier === barrier && entries.isNotEmpty()) {
            signalLaterInput()
        }
    }
}

class InputEventDispatcher internal constructor(
    repeatableKeyCodes: IntArray,
    private val uptimeMillis: () -> Long,
    private val doubleTapTimeout: Long,
    private val keyRepeatDelay: Long,
) {
    companion object {
        fun new(repeatableKeyCodes: IntArray = intArrayOf()) = InputEventDispatcher(
            repeatableKeyCodes = repeatableKeyCodes,
            uptimeMillis = SystemClock::uptimeMillis,
            doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong(),
            keyRepeatDelay = ViewConfiguration.getKeyRepeatDelay().toLong(),
        )
    }

    private val prefs by FlorisPreferenceStore
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val repeatableKeyCodes = repeatableKeyCodes.clone()
    private val pressedKeysLock = Any()
    private val pressedKeys = SparseArrayCompat<PressedKeyInfo>()
    private var lastKeyEventDown: EventData = EventData(0L, TextKeyData.UNSPECIFIED)
    private var lastKeyEventUp: EventData = EventData(0L, TextKeyData.UNSPECIFIED)
    private val receiverQueue = OrderedInputEventQueue()
    private val activeReceiverState = ThreadLocal<ReceiverState?>()

    /** Physical key state and history still advance when no receiver is attached. */
    var keyEventReceiver: InputKeyEventReceiver? = null
    var keyRepeatFeedbackReceiver: ((KeyData) -> Unit)? = null

    internal fun deferInputEvents(
        onLaterInputQueued: () -> Unit = {},
        onInvalidated: () -> Unit = {},
        start: ((() -> Unit) -> Unit),
    ) {
        receiverQueue.defer(onLaterInputQueued, onInvalidated, start)
    }

    internal fun dispatchInputEvent(action: () -> Unit) {
        receiverQueue.dispatch(action)
    }

    internal fun invalidatePendingInputEvents() {
        receiverQueue.invalidate()
        lastKeyEventDown = EventData(0L, TextKeyData.UNSPECIFIED)
        lastKeyEventUp = EventData(0L, TextKeyData.UNSPECIFIED)
        activeReceiverState.remove()
    }

    private fun dispatchToReceiver(
        eventTime: Long = uptimeMillis(),
        isStillValid: () -> Boolean = { true },
        recordDown: EventData? = null,
        recordUp: EventData? = null,
        action: InputKeyEventReceiver.() -> Unit,
    ) {
        val receiver = keyEventReceiver
        val state = if (receiver == null) null else ReceiverState(
            pressedKeyCodes = synchronized(pressedKeysLock) {
                IntArray(pressedKeys.size()) { index -> pressedKeys.keyAt(index) }
            },
            lastKeyEventDown = lastKeyEventDown,
            lastKeyEventUp = lastKeyEventUp,
            eventTime = eventTime,
        )
        // Keep this event out of its own snapshot, but visible to reentrant input.
        recordDown?.let { lastKeyEventDown = it }
        recordUp?.let { lastKeyEventUp = it }
        if (receiver == null) return
        receiverQueue.dispatch receiverDispatch@ {
            if (!isStillValid()) return@receiverDispatch
            val previousState = activeReceiverState.get()
            activeReceiverState.set(state)
            try {
                receiver.action()
            } finally {
                if (previousState == null) {
                    activeReceiverState.remove()
                } else {
                    activeReceiverState.set(previousState)
                }
            }
        }
    }

    private fun determineLongPressDelay(data: KeyData): Long {
        val delayMillis = prefs.keyboard.longPressDelay.get().toLong()
        val factor = when (data.code) {
            KeyCode.SPACE, KeyCode.CJK_SPACE, KeyCode.SHIFT -> 2.5f
            KeyCode.LANGUAGE_SWITCH -> 2.0f
            else -> 1.0f
        }
        return (delayMillis * factor).toLong()
    }

    private fun determineRepeatDelay(data: KeyData): Long {
        val factor = when (data.code) {
            KeyCode.DELETE_WORD, KeyCode.FORWARD_DELETE_WORD, KeyCode.UNDO, KeyCode.REDO -> 5.0f
            else -> 1.0f
        }
        return (keyRepeatDelay * factor).toLong()
    }

    private fun determineRepeatData(data: KeyData): KeyData {
        val code = data.code
        if (code != KeyCode.DELETE && code != KeyCode.FORWARD_DELETE) return data
        val byWord = prefs.gestures.deleteKeyLongPress.get() == SwipeAction.DELETE_WORD
        return if (code == KeyCode.DELETE) {
            if (byWord) TextKeyData.DELETE_WORD else TextKeyData.DELETE
        } else {
            if (byWord) TextKeyData.FORWARD_DELETE_WORD else TextKeyData.FORWARD_DELETE
        }
    }

    fun sendDown(
        data: KeyData,
        allowLongPress: Boolean = true,
        allowRepeat: Boolean = true,
        onLongPress: () -> Boolean = { false },
        onRepeat: () -> Boolean = { true },
    ): PressedKeyInfo? {
        val eventTime = uptimeMillis()
        val owner = synchronized(pressedKeysLock) {
            if (pressedKeys.containsKey(data.code)) return null
            val key = PressedKeyInfo(data)
            if (allowLongPress || allowRepeat) {
                key.job = startPressTimers(key, allowLongPress, allowRepeat, onLongPress, onRepeat)
            }
            pressedKeys[data.code] = key
            key
        }
        dispatchToReceiver(eventTime, recordDown = EventData(eventTime, data)) { onInputKeyDown(data) }
        return owner
    }

    private fun startPressTimers(
        key: PressedKeyInfo,
        allowLongPress: Boolean,
        allowRepeat: Boolean,
        onLongPress: () -> Boolean,
        onRepeat: () -> Boolean,
    ) = scope.launch {
        val data = key.data
        delay(determineLongPressDelay(data))
        val longPressed = allowLongPress && withContext(Dispatchers.Main.immediate) {
            val handled = isPressed(data, key) && onLongPress()
            if (handled) key.blockUp = true
            handled
        }
        if (longPressed || !allowRepeat || !isRepeatable(data)) return@launch

        val repeatData = determineRepeatData(data)
        val repeatDelay = determineRepeatDelay(repeatData)
        while (isActive) {
            withContext(Dispatchers.Main.immediate) {
                // Both the callback and a wait behind a barrier can outlive this press.
                if (!isPressed(data, key) || !onRepeat() || !isPressed(data, key)) return@withContext
                keyRepeatFeedbackReceiver?.invoke(repeatData)
                dispatchToReceiver(isStillValid = { isPressed(data, key) }) {
                    key.blockUp = true
                    onInputKeyRepeat(repeatData)
                }
            }
            delay(repeatDelay)
        }
    }

    fun sendUp(
        data: KeyData,
        expected: PressedKeyInfo? = null,
    ): Boolean {
        val isBlocked = removePressedKey(data, expected) ?: return false
        if (!isBlocked) {
            val eventTime = uptimeMillis()
            dispatchToReceiver(eventTime, recordUp = EventData(eventTime, data)) { onInputKeyUp(data) }
        } else {
            dispatchToReceiver { onInputKeyCancel(data) }
        }
        return true
    }

    fun sendDownUp(data: KeyData) {
        removePressedKey(data)
        val eventData = EventData(uptimeMillis(), data)
        dispatchToReceiver(eventData.time, recordDown = eventData) { onInputKeyDown(data) }
        dispatchToReceiver(eventData.time, recordUp = eventData) { onInputKeyUp(data) }
    }

    fun sendCancel(
        data: KeyData,
        expected: PressedKeyInfo? = null,
    ): Boolean {
        if (removePressedKey(data, expected) == null) return false
        dispatchToReceiver { onInputKeyCancel(data) }
        return true
    }

    /** Receivers see the keys held at the time of their event, even after a queue delay. */
    fun isPressed(code: Int): Boolean = activeReceiverState.get()?.pressedKeyCodes?.contains(code)
        ?: synchronized(pressedKeysLock) { pressedKeys.containsKey(code) }

    fun isAnyPressed(): Boolean = activeReceiverState.get()?.pressedKeyCodes?.isNotEmpty()
        ?: synchronized(pressedKeysLock) { pressedKeys.isNotEmpty() }

    fun isConsecutiveDown(data: KeyData) = isConsecutive(data, down = true)

    fun isConsecutiveUp(data: KeyData) = isConsecutive(data, down = false)

    private fun isConsecutive(data: KeyData, down: Boolean): Boolean {
        val state = activeReceiverState.get()
        val previous = if (down) {
            state?.lastKeyEventDown ?: lastKeyEventDown
        } else {
            state?.lastKeyEventUp ?: lastKeyEventUp
        }
        val eventTime = state?.eventTime ?: uptimeMillis()
        return previous.data.code == data.code && eventTime - previous.time < doubleTapTimeout
    }

    fun isUninterruptedEventSequence(data: KeyData): Boolean {
        return (activeReceiverState.get()?.lastKeyEventDown ?: lastKeyEventDown).data.code == data.code
    }

    fun isRepeatable(data: KeyData): Boolean {
        return repeatableKeyCodes.contains(data.code)
    }

    internal fun isPressed(data: KeyData, expected: PressedKeyInfo): Boolean {
        return synchronized(pressedKeysLock) { pressedKeys[data.code] === expected }
    }

    internal fun cancelPressedKeys() {
        drainPressedKeys().forEach { pressedKey ->
            dispatchToReceiver { onInputKeyCancel(pressedKey.data) }
        }
    }

    private fun removePressedKey(data: KeyData, expected: PressedKeyInfo? = null): Boolean? {
        val removedKey: PressedKeyInfo
        val blockUp = synchronized(pressedKeysLock) {
            removedKey = pressedKeys[data.code] ?: return null
            if (expected != null && removedKey !== expected) return null
            pressedKeys.remove(data.code)
            removedKey.blockUp
        }
        removedKey.cancelJobs()
        return blockUp
    }

    private fun drainPressedKeys(): List<PressedKeyInfo> {
        val removedKeys = synchronized(pressedKeysLock) {
            List(pressedKeys.size()) { index -> pressedKeys.valueAt(index) }
                .also { pressedKeys.clear() }
        }
        removedKeys.forEach(PressedKeyInfo::cancelJobs)
        return removedKeys
    }

    fun close() {
        keyEventReceiver = null
        keyRepeatFeedbackReceiver = null
        invalidatePendingInputEvents()
        drainPressedKeys()
        scope.cancel()
    }

    class PressedKeyInfo(
        val data: KeyData,
        var job: Job? = null,
        var blockUp: Boolean = false,
    ) {
        fun cancelJobs() {
            job?.cancel()
        }
    }

    data class EventData(
        val time: Long,
        val data: KeyData,
    )

    private data class ReceiverState(
        val pressedKeyCodes: IntArray,
        val lastKeyEventDown: EventData,
        val lastKeyEventUp: EventData,
        val eventTime: Long,
    )
}

/** Ordered key callbacks. A handled long press or repeat replaces the ordinary release with cancellation. */
interface InputKeyEventReceiver {
    fun onInputKeyDown(data: KeyData)
    fun onInputKeyUp(data: KeyData)
    fun onInputKeyRepeat(data: KeyData)
    fun onInputKeyCancel(data: KeyData)
}
