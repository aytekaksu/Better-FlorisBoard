/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.theme

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import org.florisboard.lib.kotlin.io.FsDir
import java.nio.file.Files

class ThemeCompilationTest :
    FunSpec({
        themeCoroutineTest("old theme stays published until the new compilation finishes") {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            var published = "old"
            val compilation = async(start = CoroutineStart.UNDISPATCHED) {
                compileThemeForTest(
                    compile = {
                        started.complete(Unit)
                        finish.await()
                        "new"
                    },
                    publish = {
                        published = it
                        true
                    },
                )
            }

            started.await()
            published shouldBe "old"
            finish.complete(Unit)
            compilation.await() shouldBe true
            published shouldBe "new"
        }

        themeCoroutineTest("an obsolete preview cannot replace the newer result") {
            var generation = 1
            var published = "old"
            val started = CompletableDeferred<Unit>()
            val finishOld = CompletableDeferred<Unit>()
            val old = async(start = CoroutineStart.UNDISPATCHED) {
                compileThemeForTest(
                    isCurrent = { generation == 1 },
                    compile = {
                        started.complete(Unit)
                        finishOld.await()
                        "stale"
                    },
                    publish = {
                        published = it
                        true
                    },
                )
            }

            started.await()
            generation = 2
            compileThemeForTest(
                isCurrent = { generation == 2 },
                compile = { "current" },
                publish = {
                    published = it
                    true
                },
            ) shouldBe true
            finishOld.complete(Unit)
            old.await() shouldBe false
            published shouldBe "current"
        }

        themeCoroutineTest("a compile lease protects assets until the published theme takes its own lease") {
            val directory = Files.createTempDirectory("theme-compile-lease").toFile()
            val materialization = ThemeMaterialization(directory) { it.deleteRecursively() }
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            var publishedLease: ThemeMaterialization.Lease? = null
            val compilation = async(start = CoroutineStart.UNDISPATCHED) {
                compileThemeForTest(
                    materialization = materialization,
                    compile = { leasedDir ->
                        leasedDir shouldBe directory
                        started.complete(Unit)
                        finish.await()
                        "ready"
                    },
                    publish = {
                        directory.exists() shouldBe true
                        publishedLease = materialization.tryAcquire()
                        publishedLease != null
                    },
                )
            }

            started.await()
            finish.complete(Unit)
            compilation.await() shouldBe true
            materialization.retire()
            directory.exists() shouldBe true
            publishedLease?.close()
            directory.exists() shouldBe false
        }

        themeCoroutineTest("retirement during compilation keeps assets until the worker stops") {
            val directory = Files.createTempDirectory("theme-compile-retired").toFile()
            val materialization = ThemeMaterialization(directory) { it.deleteRecursively() }
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val compilation = async(start = CoroutineStart.UNDISPATCHED) {
                compileThemeForTest(
                    materialization = materialization,
                    compile = {
                        started.complete(Unit)
                        finish.await()
                    },
                    publish = {
                        materialization.tryAcquire()?.let { lease ->
                            lease.close()
                            true
                        } ?: false
                    },
                )
            }

            started.await()
            materialization.retire()
            directory.exists() shouldBe true
            finish.complete(Unit)
            compilation.await() shouldBe false
            directory.exists() shouldBe false
        }

        themeCoroutineTest("retired assets do not start compilation or publish") {
            val directory = Files.createTempDirectory("theme-compile-unavailable").toFile()
            val materialization = ThemeMaterialization(directory) { it.deleteRecursively() }
            materialization.retire()
            var compiled = false
            var published = false

            compileThemeForTest(
                materialization = materialization,
                fallbackDir = directory,
                compile = {
                    compiled = true
                    "unavailable"
                },
                publish = {
                    published = true
                    true
                },
            ) shouldBe false
            compiled shouldBe false
            published shouldBe false
            directory.exists() shouldBe false
        }

        themeCoroutineTest("cancellation releases the compile lease without publishing") {
            val directory = Files.createTempDirectory("theme-compile-cancel").toFile()
            val materialization = ThemeMaterialization(directory) { it.deleteRecursively() }
            val started = CompletableDeferred<Unit>()
            val neverFinish = CompletableDeferred<Unit>()
            var published = false
            val compilation = async(start = CoroutineStart.UNDISPATCHED) {
                compileThemeForTest(
                    materialization = materialization,
                    compile = {
                        started.complete(Unit)
                        neverFinish.await()
                    },
                    publish = {
                        published = true
                        true
                    },
                )
            }

            started.await()
            materialization.retire()
            compilation.cancelAndJoin()
            published shouldBe false
            directory.exists() shouldBe false
        }

        themeCoroutineTest("a failed compilation releases its lease without publishing") {
            val directory = Files.createTempDirectory("theme-compile-failure").toFile()
            val materialization = ThemeMaterialization(directory) { it.deleteRecursively() }
            var published = false

            var failed = false
            try {
                compileThemeForTest<String>(
                    materialization = materialization,
                    compile = { throw IllegalStateException("invalid theme") },
                    publish = {
                        published = true
                        true
                    },
                )
            } catch (_: IllegalStateException) {
                failed = true
            }
            materialization.retire()

            failed shouldBe true
            published shouldBe false
            directory.exists() shouldBe false
        }

        themeCoroutineTest("a failed publication releases the compile lease") {
            val directory = Files.createTempDirectory("theme-compile-publish-failure").toFile()
            val materialization = ThemeMaterialization(directory) { it.deleteRecursively() }
            var failed = false
            try {
                compileThemeForTest(
                    materialization = materialization,
                    compile = { "compiled" },
                    publish = { throw IllegalStateException("publish failed") },
                )
            } catch (_: IllegalStateException) {
                failed = true
            }
            materialization.retire()

            failed shouldBe true
            directory.exists() shouldBe false
        }
    })

private suspend fun <T> compileThemeForTest(
    materialization: ThemeMaterialization? = null,
    fallbackDir: FsDir? = null,
    isCurrent: () -> Boolean = { true },
    compile: suspend (FsDir?) -> T,
    publish: (T) -> Boolean,
): Boolean = compileCurrentTheme(materialization, fallbackDir, isCurrent, compile, publish)
