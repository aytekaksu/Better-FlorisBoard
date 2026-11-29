/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.editor

import android.text.InputType
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

class InputAttributesTest : FunSpec({
    context("Android input capabilities") {
        withData(
            Case(InputType.TYPE_NULL, rich = false),
            Case(
                InputType.TYPE_MASK_CLASS or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                rich = false,
            ),
            Case(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE),
            Case(InputType.TYPE_CLASS_PHONE or InputType.TYPE_TEXT_FLAG_MULTI_LINE),
            Case(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL),
            Case(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                multiline = true,
            ),
            Case(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI),
            Case(InputType.TYPE_CLASS_TEXT or InputType.TYPE_MASK_VARIATION),
            Case(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                password = true,
            ),
            Case(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                password = true,
            ),
            Case(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
                password = true,
            ),
            Case(
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
                password = true,
            ),
        ) { case ->
            val attributes = InputAttributes.wrap(case.raw)
            attributes.hasRichInputClass shouldBe case.rich
            attributes.isPassword shouldBe case.password
            attributes.flagTextMultiLine shouldBe case.multiline
        }
    }

    test("no-suggestions editors retain word composing while passwords do not") {
        InputAttributes.wrap(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
        ).allowsWordComposingRegion() shouldBe true
        InputAttributes.wrap(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        ).allowsWordComposingRegion() shouldBe false
    }

    test("a newer editor update prevents a suspended snapshot from publishing") {
        val revisions = EditorContentRevision()
        var content = "initial"
        val suspendedUpdate = revisions.next()

        revisions.next().also { currentUpdate ->
            revisions.publishIfCurrent(currentUpdate) {
                content = "current"
            } shouldBe true
        }
        revisions.publishIfCurrent(suspendedUpdate) {
            content = "stale"
        } shouldBe false
        content shouldBe "current"
    }
})

private data class Case(
    val raw: Int,
    val rich: Boolean = true,
    val password: Boolean = false,
    val multiline: Boolean = false,
)
