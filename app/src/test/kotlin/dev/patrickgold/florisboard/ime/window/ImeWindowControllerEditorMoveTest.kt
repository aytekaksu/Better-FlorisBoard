/*
 * Copyright (C) 2025-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.window

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.ime.window.ExpectedDpChange.NOT_GREATER
import dev.patrickgold.florisboard.ime.window.ExpectedDpChange.NOT_LESS
import dev.patrickgold.florisboard.ime.window.ExpectedDpChange.SAME
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.engine.coroutines.backgroundScope
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.enum
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent

@OptIn(ExperimentalCoroutinesApi::class)
class ImeWindowControllerEditorMoveTest :
    FunSpec({
        val tolerance = 1e-3f.dp

        coroutineTestScope = true

        test("floating move docks at and below the threshold before config saving runs") {
            for (atThreshold in listOf(false, true)) {
                val fixture = floatingEditorFixture()
                try {
                    val offsetBottom = if (atThreshold) fixture.spec.constraints.dockToFixedHeight else 0.dp
                    val docked = fixture.spec.copy(props = fixture.spec.props.copy(offsetBottom = offsetBottom))

                    fixture.controller.editor.beginMoveGesture()
                    fixture.controller.editor.onSpecUpdated(docked)
                    fixture.controller.editor.endMoveGesture(docked)

                    fixture.controller.editor.state.value shouldBe ImeWindowController.EditorState.INACTIVE
                    fixture.controller.activeWindowConfig.value.mode shouldBe ImeWindowMode.FLOATING
                    fixture.scheduler.runCurrent()
                    fixture.controller.activeWindowConfig.value.mode shouldBe ImeWindowMode.FIXED
                    fixture.prefs.keyboard.windowConfig.get()[fixture.rootInsets.formFactor.typeGuess]?.mode shouldBe
                        ImeWindowMode.FIXED
                } finally {
                    fixture.scope.cancel()
                }
            }
        }

        test("moving above the dock threshold keeps editing active and saves floating props") {
            val fixture = floatingEditorFixture()
            try {
                val moved = fixture.spec.copy(
                    props = fixture.spec.props.copy(
                        offsetBottom = fixture.spec.constraints.dockToFixedHeight + 20.dp,
                    ),
                )

                fixture.controller.editor.beginMoveGesture()
                fixture.controller.editor.onSpecUpdated(moved)
                fixture.controller.editor.endMoveGesture(moved)

                fixture.controller.editor.state.value shouldBe ImeWindowController.EditorState.ACTIVE
                fixture.scheduler.runCurrent()
                fixture.controller.activeWindowConfig.value.mode shouldBe ImeWindowMode.FLOATING
                fixture.prefs.keyboard.windowConfig.get()[fixture.rootInsets.formFactor.typeGuess]
                    ?.floatingProps?.get(moved.floatingMode) shouldBe moved.props
            } finally {
                fixture.scope.cancel()
            }
        }

        context("for all root insets and fixed modes") {
            for (case in moveCases) {
                test("for all ${case.direction} moves") {
                    checkAll(case.offsets(), Arb.enum<ImeWindowMode.Fixed>()) { (rootInsets, offset), fixedMode ->
                        runEditorGesture(
                            rootInsets,
                            ImeWindowConfig(ImeWindowMode.FIXED, fixedMode = fixedMode),
                            backgroundScope,
                        ) { it.movedBy(offset, 4, 0) }
                            .assertAppliedGesture<ImeWindowSpec.Fixed> { before, after ->
                                case.assertFixedMove(before, after, tolerance)
                            }
                    }
                }
            }
        }

        context("for all root insets and floating modes") {
            for (case in moveCases) {
                test("for all ${case.direction} moves") {
                    checkAll(case.offsets(), Arb.enum<ImeWindowMode.Floating>()) { (rootInsets, offset), floatingMode ->
                        runEditorGesture(
                            rootInsets,
                            ImeWindowConfig(ImeWindowMode.FLOATING, floatingMode = floatingMode),
                            backgroundScope,
                        ) { it.movedBy(offset, 4, 0) }
                            .assertAppliedGesture<ImeWindowSpec.Floating> { before, after ->
                                case.assertFloatingMove(before, after, tolerance)
                            }
                    }
                }
            }
        }
    })

private data class MoveCase(
    val direction: String,
    val offsets: () -> Arb<Pair<ImeInsets.Root, DpOffset>>,
    val left: ExpectedDpChange,
    val right: ExpectedDpChange,
    val bottom: ExpectedDpChange,
)

private val moveCases = listOf(
    MoveCase("upward", { Arb.rootInsetsWithUpwardOffset() }, left = SAME, right = SAME, bottom = NOT_LESS),
    MoveCase("downward", { Arb.rootInsetsWithDownwardOffset() }, left = SAME, right = SAME, bottom = NOT_GREATER),
    MoveCase("leftward", { Arb.rootInsetsWithLeftwardOffset() }, left = NOT_GREATER, right = NOT_LESS, bottom = SAME),
    MoveCase("rightward", { Arb.rootInsetsWithRightwardOffset() }, left = NOT_LESS, right = NOT_GREATER, bottom = SAME),
)

private fun MoveCase.assertFixedMove(beforeSpec: ImeWindowSpec.Fixed, afterSpec: ImeWindowSpec.Fixed, tolerance: Dp) {
    val before = beforeSpec.props
    val after = afterSpec.props
    after.keyboardHeight.shouldMatch(before.keyboardHeight, SAME, tolerance, "keyboard height")
    after.paddingLeft.shouldMatch(before.paddingLeft, left, tolerance, "padding left")
    after.paddingRight.shouldMatch(before.paddingRight, right, tolerance, "padding right")
    after.paddingBottom.shouldMatch(before.paddingBottom, bottom, tolerance, "padding bottom")
    withClue("move operations $direction must not push window out of root bounds") {
        after.shouldBeConstrainedTo(afterSpec.constraints, tolerance)
    }
}

private fun MoveCase.assertFloatingMove(
    beforeSpec: ImeWindowSpec.Floating,
    afterSpec: ImeWindowSpec.Floating,
    tolerance: Dp,
) {
    val before = beforeSpec.props
    val after = afterSpec.props
    after.keyboardHeight.shouldMatch(before.keyboardHeight, SAME, tolerance, "keyboard height")
    after.keyboardWidth.shouldMatch(before.keyboardWidth, SAME, tolerance, "keyboard width")
    after.offsetLeft.shouldMatch(before.offsetLeft, left, tolerance, "offset left")
    after.offsetBottom.shouldMatch(before.offsetBottom, bottom, tolerance, "offset bottom")
    withClue("move operations $direction must not push window out of root bounds") {
        after.shouldBeConstrainedTo(afterSpec.constraints, tolerance)
    }
}
