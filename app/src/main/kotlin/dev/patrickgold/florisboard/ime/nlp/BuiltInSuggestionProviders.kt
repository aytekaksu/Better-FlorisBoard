/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.nlp

import dev.patrickgold.florisboard.ime.core.Subtype
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes built-in lookup and preload, and retries failed creation on the next preload. */
internal class BuiltInSuggestionProviders(providers: Map<String, SuggestionProvider>) {
    private val providers = providers.toMap()
    private val createdKeys = mutableSetOf<String>()
    private val gate = Mutex()

    suspend fun resolve(subtype: Subtype): SuggestionProvider = gate.withLock {
        providers[subtype.nlpProviders.suggestion] ?: FallbackNlpProvider
    }

    suspend fun preload(subtype: Subtype) = gate.withLock {
        val key = subtype.nlpProviders.suggestion
        val provider = providers[key] ?: return@withLock
        if (key !in createdKeys) {
            provider.create()
            createdKeys += key
        }
        provider.preload(subtype)
    }
}
