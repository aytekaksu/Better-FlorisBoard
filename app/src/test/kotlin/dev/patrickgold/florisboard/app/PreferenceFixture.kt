/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.patrickgold.florisboard.app

import dev.patrickgold.jetpref.datastore.jetprefDataStoreOf
import dev.patrickgold.jetpref.datastore.runtime.DataStoreReader
import dev.patrickgold.jetpref.datastore.runtime.DataStoreWriter
import dev.patrickgold.jetpref.datastore.runtime.ImportStrategy
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

internal fun FunSpec.preferenceTest(name: String, body: suspend TestScope.() -> Unit) {
    test(name) { runTest(testBody = body) }
}

internal class PreferenceFixture {
    private val dataStore = jetprefDataStoreOf(FlorisPreferenceModel::class)
    val prefs by dataStore

    suspend fun loadDirect(raw: String, strategy: ImportStrategy = ImportStrategy.Erase) {
        dataStore.import(
            strategy = strategy,
            reader = DataStoreReader { raw },
        ).getOrThrow()
    }

    suspend fun importLegacy(strategy: ImportStrategy, raw: String, sourceVersionCode: Int?) {
        dataStore.importWithLegacyMigrations(
            strategy = strategy,
            reader = DataStoreReader { raw },
            sourceVersionCode = sourceVersionCode,
        ).getOrThrow()
    }

    suspend fun importLegacyWithBrokenReader(): Result<Unit> = dataStore.importWithLegacyMigrations(
        strategy = ImportStrategy.Erase,
        reader = DataStoreReader { error("synthetic") },
    )

    suspend fun exportRaw(): String {
        var raw = ""
        dataStore.export(DataStoreWriter { raw = it }).getOrThrow()
        return raw
    }

    suspend fun exportedKeys(): Set<String> = exportRaw()
        .lineSequence()
        .filterNot(String::isBlank)
        .map { it.substringAfter(';').substringBefore(';') }
        .toSet()
}

internal fun preferencePayload(vararg lines: String): String = lines.joinToString(separator = "\n", postfix = "\n")

internal fun preferenceString(key: String, value: String): String = "s;$key;${Json.encodeToString(value)}"
