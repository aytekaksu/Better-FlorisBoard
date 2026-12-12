/*
 * Copyright (C) 2025-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.window

import android.inputmethodservice.InputMethodService
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.width
import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.florisboard.lib.kotlin.collectIn

/** Combines saved sizes and live edits into the keyboard window shown on the current form factor. */
class ImeWindowController(
    private val prefs: FlorisPreferenceModel,
    val scope: CoroutineScope,
) {
    val actions = Actions()
    val editor = Editor()

    /** Use [ImeRootWindow]'s bounds for layout. They may differ from the screen bounds. */
    val activeRootInsets: StateFlow<ImeInsets.Root>
        field = MutableStateFlow(ImeInsets.Root.Zero)

    /** Bounds within the root, unknown until [ImeWindow] reports its first layout. */
    val activeWindowInsets: StateFlow<ImeInsets.Window?>
        field = MutableStateFlow(null)

    /** Saved settings for the current form factor. */
    val activeWindowConfig: StateFlow<ImeWindowConfig>
        field = MutableStateFlow(ImeWindowConfig.Default)

    /** Includes temporary changes while the user moves or resizes the window. */
    val activeWindowSpec: StateFlow<ImeWindowSpec>
        field = MutableStateFlow<ImeWindowSpec>(ImeWindowSpec.Fallback)

    val isWindowShown: StateFlow<Boolean>
        field = MutableStateFlow(false)

    private val updateConfigMutex = Mutex()

    init {
        combine(
            activeRootInsets,
            prefs.keyboard.windowConfig.asFlow(),
        ) { rootInsets, windowConfigByType ->
            val typeGuess = rootInsets.formFactor.typeGuess
            windowConfigByType[typeGuess] ?: ImeWindowConfig.Default
        }.collectIn(scope) { windowConfig ->
            activeWindowConfig.value = windowConfig
        }

        val baseUserPreferredOptions = combine(
            activeRootInsets,
            prefs.keyboard.keySpacingHorizontal.asFlow(),
            prefs.keyboard.keySpacingVertical.asFlow(),
            prefs.keyboard.fontSizeMultiplierPortrait.asFlow(),
            prefs.keyboard.fontSizeMultiplierLandscape.asFlow(),
        ) { rootInsets, keySpacingFactorH, keySpacingFactorV, multiplierP, multiplierL ->
            // Font size still follows the root's orientation, not its form factor.
            val rootBounds = rootInsets.boundsDp
            val fontSize = if (rootBounds.width <= rootBounds.height) multiplierP else multiplierL
            ImeWindowSpec.UserPreferredOptions(
                keySpacingFactorH = keySpacingFactorH / 100f,
                keySpacingFactorV = keySpacingFactorV / 100f,
                fontScale = fontSize / 100f,
            )
        }
        val userPreferredOptions = combine(
            baseUserPreferredOptions,
            prefs.keyboard.contentScaleMode.asFlow(),
        ) { options, contentScaleMode ->
            options.copy(contentScaleMode = contentScaleMode)
        }

        combine(
            activeRootInsets,
            activeWindowConfig,
            userPreferredOptions,
            editor.version,
        ) { rootInsets, windowConfig, userConfig, _ ->
            doComputeWindowSpec(rootInsets, windowConfig, userConfig)
        }.collectIn(scope) { windowSpec ->
            activeWindowSpec.value = windowSpec
        }
    }

    fun updateRootInsets(newInsets: ImeInsets.Root) {
        activeRootInsets.value = newInsets
    }

    fun updateWindowInsets(newInsets: ImeInsets.Window) {
        activeWindowInsets.value = newInsets
    }

    /**
     * Updates the saved config for the form factor active when called, keeping other configs intact.
     * Queued updates use that form factor's latest saved config, even if the root insets change.
     *
     * All window-config preference writes must go through this function; concurrent outside writes can be lost.
     */
    fun updateWindowConfig(function: (ImeWindowConfig) -> ImeWindowConfig) {
        val typeGuess = activeRootInsets.value.formFactor.typeGuess
        scope.launch {
            updateConfigMutex.withLock {
                val byType = prefs.keyboard.windowConfig.get()
                val newWindowConfig = function(byType[typeGuess] ?: ImeWindowConfig.Default)
                if (activeRootInsets.value.formFactor.typeGuess == typeGuess) {
                    activeWindowConfig.value = newWindowConfig
                }
                prefs.keyboard.windowConfig.set(byType.plus(typeGuess to newWindowConfig))
            }
        }
    }

    /**
     * Leave Android's insets untouched until the window is measured. Floating keyboards don't
     * resize the underlying app, even when an overlay or editor needs touches across the root.
     */
    fun onComputeInsets(
        outInsets: InputMethodService.Insets,
        isFullscreenInputRequired: Boolean,
    ) {
        val root = activeRootInsets.value.boundsPx
        val window = activeWindowInsets.value?.boundsPx ?: return
        val top = when (activeWindowSpec.value) {
            is ImeWindowSpec.Fixed -> window.top
            is ImeWindowSpec.Floating -> root.bottom
        }
        val touch = if (isFullscreenInputRequired || editor.state.value.isEnabled) root else window

        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        // Other touch modes can stop Android from delivering events to the root.
        outInsets.touchableRegion.set(touch.left, touch.top, touch.right, touch.bottom)
        outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
    }

    fun onConfigurationChanged() {
        editor.disable()
    }

    fun onWindowShown(): Boolean {
        return isWindowShown.compareAndSet(expect = false, update = true)
    }

    fun onWindowHidden(): Boolean {
        editor.disable()
        return isWindowShown.compareAndSet(expect = true, update = false)
    }

    private fun doComputeWindowSpec(
        rootInsets: ImeInsets.Root,
        windowConfig: ImeWindowConfig,
        userPreferredOptions: ImeWindowSpec.UserPreferredOptions,
    ): ImeWindowSpec {
        return when (windowConfig.mode) {
            ImeWindowMode.FIXED -> {
                val constraints = ImeWindowConstraints.of(rootInsets, windowConfig.fixedMode)
                val props = (windowConfig.fixedProps[windowConfig.fixedMode] ?: constraints.defaultProps)
                    .constrained(constraints)
                ImeWindowSpec.Fixed(
                    fixedMode = windowConfig.fixedMode,
                    props = props,
                    userPreferredOptions = userPreferredOptions,
                    constraints = constraints,
                )
            }
            ImeWindowMode.FLOATING -> {
                val constraints = ImeWindowConstraints.of(rootInsets, windowConfig.floatingMode)
                val props = (windowConfig.floatingProps[windowConfig.floatingMode] ?: constraints.defaultProps)
                    .constrained(constraints)
                ImeWindowSpec.Floating(
                    floatingMode = windowConfig.floatingMode,
                    props = props,
                    userPreferredOptions = userPreferredOptions,
                    constraints = constraints,
                )
            }
        }
    }

    inner class Actions {
        fun toggleFloatingWindow() {
            updateWindowConfig { config ->
                val newMode = when (config.mode) {
                    ImeWindowMode.FIXED -> ImeWindowMode.FLOATING
                    ImeWindowMode.FLOATING -> ImeWindowMode.FIXED
                }
                config.copy(mode = newMode)
            }
        }

        fun toggleCompactLayout() {
            updateWindowConfig { config ->
                val compact = config.mode == ImeWindowMode.FIXED && config.fixedMode == ImeWindowMode.Fixed.COMPACT
                config.copy(
                    mode = ImeWindowMode.FIXED,
                    fixedMode = if (compact) ImeWindowMode.Fixed.NORMAL else ImeWindowMode.Fixed.COMPACT,
                )
            }
        }

        private inline fun updateCompactLayout(
            crossinline updateProps: (ImeWindowProps.Fixed) -> ImeWindowProps.Fixed,
        ) {
            val mode = ImeWindowMode.Fixed.COMPACT
            val constraints = ImeWindowConstraints.of(activeRootInsets.value, mode)
            updateWindowConfig { config ->
                val props = config.fixedProps[mode] ?: constraints.defaultProps
                config.copy(
                    mode = ImeWindowMode.FIXED,
                    fixedMode = mode,
                    fixedProps = config.fixedProps + (mode to updateProps(props)),
                )
            }
        }

        fun compactLayoutToLeft() = alignCompactLayout(left = true)

        fun compactLayoutToRight() = alignCompactLayout(left = false)

        private fun alignCompactLayout(left: Boolean) = updateCompactLayout { props ->
            val near = min(props.paddingLeft, props.paddingRight)
            val far = max(props.paddingLeft, props.paddingRight)
            props.copy(
                paddingLeft = if (left) near else far,
                paddingRight = if (left) far else near,
            )
        }

        fun compactLayoutFlipSide() = updateCompactLayout { props ->
            props.copy(paddingLeft = props.paddingRight, paddingRight = props.paddingLeft)
        }

        fun resetFixedSize() = updateWindowConfig { config ->
            config.copy(fixedProps = config.fixedProps - config.fixedMode)
        }

        fun resetFloatingSize() {
            val rootInsets = activeRootInsets.value
            updateWindowConfig { config ->
                if (config.mode != ImeWindowMode.FLOATING) return@updateWindowConfig config
                val mode = config.floatingMode
                val constraints = ImeWindowConstraints.of(rootInsets, mode)
                val defaults = constraints.defaultProps
                val resized = config.floatingProps[mode]?.copy(
                    keyboardHeight = defaults.keyboardHeight,
                    keyboardWidth = defaults.keyboardWidth,
                ) ?: defaults
                config.copy(floatingProps = config.floatingProps + (mode to resized.constrained(constraints)))
            }
        }
    }

    /** Previews move and resize gestures without saving intermediate positions. */
    inner class Editor {
        val state: StateFlow<EditorState>
            field = MutableStateFlow(EditorState.INACTIVE)

        /** Recompute the spec from saved settings even if the settings haven't changed. */
        val version: StateFlow<Int>
            field = MutableStateFlow(0)

        private fun syncFromPrefs() {
            version.update { it + 1 }
        }

        fun enable() {
            state.value = EditorState.ACTIVE
            syncFromPrefs()
        }

        fun disable() {
            state.value = EditorState.INACTIVE
            syncFromPrefs()
        }

        fun disableIfNoGestureInProgress() {
            val newState = state.updateAndGet { state ->
                if (state.isAnyGesture) state else EditorState.INACTIVE
            }
            if (!newState.isEnabled) {
                syncFromPrefs()
            }
        }

        fun toggleEnabled() {
            state.update { if (it.isEnabled) EditorState.INACTIVE else EditorState.ACTIVE }
            syncFromPrefs()
        }

        fun beginMoveGesture(): ImeWindowSpec {
            state.value = EditorState.ACTIVE_MOVE_GESTURE
            return activeWindowSpec.value
        }

        fun endMoveGesture(spec: ImeWindowSpec) {
            if (spec is ImeWindowSpec.Floating && spec.props.offsetBottom <= spec.constraints.dockToFixedHeight) {
                // Dock without overwriting the last floating position.
                updateWindowConfig { it.copy(mode = ImeWindowMode.FIXED) }
                state.value = EditorState.INACTIVE
            } else {
                finishGesture(spec)
            }
        }

        fun beginResizeGesture(): ImeWindowSpec {
            state.value = EditorState.ACTIVE_RESIZE_GESTURE
            return activeWindowSpec.value
        }

        fun endResizeGesture(spec: ImeWindowSpec) = finishGesture(spec)

        private fun finishGesture(spec: ImeWindowSpec) {
            updateWindowConfig { config ->
                when (spec) {
                    is ImeWindowSpec.Fixed -> config.copy(
                        fixedProps = config.fixedProps + (spec.fixedMode to spec.props),
                    )
                    is ImeWindowSpec.Floating -> config.copy(
                        floatingProps = config.floatingProps + (spec.floatingMode to spec.props),
                    )
                }
            }
            state.value = EditorState.ACTIVE
        }

        fun onSpecUpdated(spec: ImeWindowSpec) {
            if (state.value.isEnabled) {
                activeWindowSpec.value = spec
            }
        }

        fun cancelGesture() = disable()
    }

    enum class EditorState(
        val isEnabled: Boolean = false,
        val isMoveGesture: Boolean = false,
        val isResizeGesture: Boolean = false,
    ) {
        INACTIVE,
        ACTIVE(isEnabled = true),
        ACTIVE_MOVE_GESTURE(isEnabled = true, isMoveGesture = true),
        ACTIVE_RESIZE_GESTURE(isEnabled = true, isResizeGesture = true);

        val isAnyGesture: Boolean
            get() = isMoveGesture || isResizeGesture
    }
}
