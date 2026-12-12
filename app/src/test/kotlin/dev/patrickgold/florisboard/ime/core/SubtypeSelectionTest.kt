/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.core

import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import dev.patrickgold.florisboard.ime.keyboard.extCoreLayout
import dev.patrickgold.jetpref.datastore.jetprefDataStoreOf
import dev.patrickgold.jetpref.datastore.runtime.DataStoreWriter
import dev.patrickgold.jetpref.datastore.runtime.LoadStrategy
import dev.patrickgold.jetpref.datastore.runtime.PersistStrategy
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SubtypeSelectionTest :
    FunSpec({
        val first = Subtype.DEFAULT.copy(id = 1L)
        val second = Subtype.DEFAULT.copy(id = 2L)
        val third = Subtype.DEFAULT.copy(id = 3L)

        test("subtype duplicate comparison ignores only the ID") {
            first.equalsExcludingId(second) shouldBe true
            first.equalsExcludingId(second.copy(composer = second.currencySet)) shouldBe false
        }

        test("empty or missing active subtype falls back to default") {
            adjacentSubtypeInOrder(emptyList(), first) shouldBe Subtype.DEFAULT
            adjacentSubtypeInOrder(listOf(first, second), third) shouldBe Subtype.DEFAULT
        }

        test("a single subtype selects itself in either direction") {
            adjacentSubtypeInOrder(listOf(first), first) shouldBe first
            adjacentSubtypeInOrder(listOf(first).asReversed(), first) shouldBe first
        }

        test("next and previous selection wrap in list order") {
            val order = listOf(first, second, third)
            val previousOrder = order.asReversed()

            adjacentSubtypeInOrder(order, first) shouldBe second
            adjacentSubtypeInOrder(order, second) shouldBe third
            adjacentSubtypeInOrder(order, third) shouldBe first
            adjacentSubtypeInOrder(previousOrder, first) shouldBe third
            adjacentSubtypeInOrder(previousOrder, second) shouldBe first
            adjacentSubtypeInOrder(previousOrder, third) shouldBe second
        }

        test("separated duplicate matches can replace an earlier selection") {
            val order = listOf(first, second, first, third)
            adjacentSubtypeInOrder(order, first) shouldBe third
            adjacentSubtypeInOrder(order.asReversed(), first) shouldBe third
            adjacentSubtypeInOrder(listOf(first, second, first), first) shouldBe first
        }

        test("adjacent equal entries can consume a pending selection") {
            adjacentSubtypeInOrder(listOf(first, first, second), first) shouldBe first
            adjacentSubtypeInOrder(listOf(first, first, second).asReversed(), first) shouldBe first
        }

        test("edits use the first matching ID but removal uses the first matching configuration") {
            runTest {
                val store = jetprefDataStoreOf(FlorisPreferenceModel::class)
                store.init(LoadStrategy.Disabled, PersistStrategy.Disabled).getOrThrow()
                val model by store
                val prefs = model.localization
                val imported = listOf(first, second, first, third, first)
                prefs.subtypes.set(SubtypeJsonConfig.encodeToString(imported)).getOrThrow()
                val manager = SubtypeManager(prefs, backgroundScope)
                testScheduler.runCurrent()

                val edited = first.copy(layoutMap = SubtypeLayoutMap(characters = extCoreLayout("custom")))
                manager.modifySubtypeWithSameId(edited)
                testScheduler.runCurrent()
                manager.removeSubtype(first)
                testScheduler.runCurrent()

                SubtypeJsonConfig.decodeFromString<List<Subtype>>(prefs.subtypes.get()) shouldBe
                    listOf(edited, second, third, first)
            }
        }

        test("a language switch survives a pending fallback save") {
            runTest(timeout = 10.seconds) {
                val store = jetprefDataStoreOf(FlorisPreferenceModel::class)
                val model by store
                val prefs = model.localization
                val fallbackWriteEntered = CompletableDeferred<Unit>()
                val releaseFallbackWrite = CompletableDeferred<Unit>()
                val saved = AtomicReference("")
                val activeIdPrefix = "l;localization__active_subtype_id;"
                store.init(
                    loadStrategy = LoadStrategy.Disabled,
                    persistStrategy = PersistStrategy.UseWriter(DataStoreWriter { snapshot ->
                        if (activeIdPrefix + second.id in snapshot.lineSequence()) {
                            fallbackWriteEntered.complete(Unit)
                            releaseFallbackWrite.await()
                        }
                        saved.set(snapshot)
                    }),
                ).getOrThrow()
                prefs.activeSubtypeId.set(first.id).getOrThrow()
                prefs.subtypes.set(SubtypeJsonConfig.encodeToString(listOf(first, second, third))).getOrThrow()
                val manager = SubtypeManager(prefs, backgroundScope)
                testScheduler.runCurrent()
                manager.activeSubtype.id shouldBe first.id

                val switch = try {
                    prefs.subtypes.set(SubtypeJsonConfig.encodeToString(listOf(second, third))).getOrThrow()
                    fallbackWriteEntered.await()
                    manager.switchToSubtypeById(third.id).also { testScheduler.runCurrent() }
                } finally {
                    releaseFallbackWrite.complete(Unit)
                }
                switch.join()

                withClue("The latest selection reached the preference writer") {
                    (activeIdPrefix + third.id in saved.get().lineSequence()) shouldBe true
                }
                withClue("The visible selection agrees with the saved selection") {
                    manager.activeSubtype.id shouldBe third.id
                }
            }
        }

        test("layout defaults keep their eight-field JSON shape") {
            val defaults = SubtypeLayoutMap()
            val encoded = SubtypeJsonConfig.encodeToString(defaults)
            val components = SubtypeJsonConfig.parseToJsonElement(encoded).jsonObject
                .mapValues { (_, value) -> value.jsonPrimitive.content }

            components shouldBe mapOf(
                "characters" to "org.florisboard.layouts:qwerty",
                "symbols" to "org.florisboard.layouts:western",
                "symbols2" to "org.florisboard.layouts:western",
                "numeric" to "org.florisboard.layouts:western_arabic",
                "numericAdvanced" to "org.florisboard.layouts:western_arabic",
                "numericRow" to "org.florisboard.layouts:western_arabic",
                "phone" to "org.florisboard.layouts:telpad",
                "phone2" to "org.florisboard.layouts:telpad",
            )
            SubtypeJsonConfig.decodeFromString<SubtypeLayoutMap>(encoded) shouldBe defaults
            SubtypeJsonConfig.decodeFromString<SubtypeLayoutMap>("{}") shouldBe defaults
        }

        test("custom layout components survive a JSON round trip") {
            val layout = SubtypeLayoutMap(symbols = extCoreLayout("custom-symbols"))
            val encoded = SubtypeJsonConfig.encodeToString(layout)
            SubtypeJsonConfig.decodeFromString<SubtypeLayoutMap>(encoded) shouldBe layout
        }
    })
