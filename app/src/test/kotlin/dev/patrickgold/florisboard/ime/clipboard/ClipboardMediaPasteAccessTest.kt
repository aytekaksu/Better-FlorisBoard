/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard

import dev.patrickgold.florisboard.ime.editor.dispatchMediaPasteContent
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ClipboardMediaPasteAccessTest :
    FunSpec({
        fun ClipboardMediaPasteAccessRegistry.admit(
            acceptAction: () -> Unit = {},
            rejectAction: () -> Unit,
        ) = checkNotNull(register(listOf("image/png"), acceptAction, rejectAction))

        test("access resolution honors only the first decision") {
            for ((acceptFirst, expectedAccepted, expectedRejected) in listOf(Triple(true, 1, 0), Triple(false, 0, 1))) {
                var accepted = 0
                var rejected = 0
                val access = ClipboardMediaPasteAccessRegistry().admit(
                    acceptAction = { accepted += 1 },
                    rejectAction = { rejected += 1 },
                )
                val first = if (acceptFirst) access::commitSucceededOrMayHaveSucceeded else access::commitRejected
                val opposite = if (acceptFirst) access::commitRejected else access::commitSucceededOrMayHaveSucceeded

                first()
                first()
                opposite()

                withClue(if (acceptFirst) "accept-first" else "reject-first") {
                    accepted shouldBe expectedAccepted
                    rejected shouldBe expectedRejected
                }
            }
        }

        test("a completed false editor invocation retains capability access") {
            var accepted = 0
            var rejected = 0
            val access = ClipboardMediaPasteAccessRegistry().admit(
                acceptAction = { accepted += 1 },
                rejectAction = { rejected += 1 },
            )

            dispatchMediaPasteContent(access) { false } shouldBe false
            access.commitRejected()

            accepted shouldBe 1
            rejected shouldBe 0
        }

        test("closing the access registry rejects each unresolved admission once") {
            val registry = ClipboardMediaPasteAccessRegistry()
            val rejected = mutableListOf<Int>()
            val first = registry.admit { rejected += 1 }
            registry.admit { rejected += 2 }.commitSucceededOrMayHaveSucceeded()
            val last = registry.admit { rejected += 3 }

            registry.close()
            rejected shouldBe listOf(1, 3)
            registry.close()
            first.commitRejected()
            last.commitSucceededOrMayHaveSucceeded()

            rejected shouldBe listOf(1, 3)
        }

        test("a closed access registry refuses new registrations") {
            val registry = ClipboardMediaPasteAccessRegistry()
            registry.close()
            registry.register(
                mimeTypes = listOf("image/png"),
                acceptAction = { error("Closed registry accepted an admission") },
                rejectAction = { error("The caller owns rollback after close") },
            ) shouldBe null
        }
    })
