/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.nlp

import dev.patrickgold.florisboard.ime.core.Subtype
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class BuiltInSuggestionProvidersTest :
    FunSpec({
        test("lookup never creates and successful creation is remembered per key") {
            val events = mutableListOf<String>()
            val provider = testProvider(
                onCreate = {
                    events += "create"
                    if (events.size == 1) error("create failed")
                },
                onPreload = {
                    events += it.nlpProviders.suggestion
                    if (events.size == 3) error("preload failed")
                },
            )
            val catalog = BuiltInSuggestionProviders(mapOf("first" to provider, "second" to provider))
            val first = subtype("first")

            catalog.resolve(first) shouldBe provider
            catalog.resolve(subtype("missing")) shouldBe FallbackNlpProvider
            events shouldBe emptyList()
            shouldThrow<IllegalStateException> { catalog.preload(first) }.message shouldBe "create failed"
            shouldThrow<IllegalStateException> { catalog.preload(first) }.message shouldBe "preload failed"
            repeat(2) { catalog.preload(first) }
            catalog.preload(subtype("second"))
            events shouldBe listOf("create", "create", "first", "first", "first", "create", "second")
        }

        test("lookup for another key waits for a running preload") {
            runTest {
                val release = CompletableDeferred<Unit>()
                var entered = false
                val first = testProvider(onPreload = {
                    entered = true
                    release.await()
                })
                val second = testProvider()
                val catalog = BuiltInSuggestionProviders(mapOf("first" to first, "second" to second))
                val preloading = async(start = CoroutineStart.UNDISPATCHED) { catalog.preload(subtype("first")) }
                entered shouldBe true
                val lookup = async(start = CoroutineStart.UNDISPATCHED) { catalog.resolve(subtype("second")) }
                lookup.isCompleted shouldBe false
                release.complete(Unit)
                preloading.await()
                lookup.await() shouldBe second
            }
        }
    })

private fun subtype(key: String) = Subtype.DEFAULT.run { copy(nlpProviders = nlpProviders.copy(suggestion = key)) }

private fun testProvider(onCreate: suspend () -> Unit = {}, onPreload: suspend (Subtype) -> Unit = {}) =
    object : SuggestionProvider by FallbackNlpProvider {
        override suspend fun create() = onCreate()
        override suspend fun preload(subtype: Subtype) = onPreload(subtype)
    }
