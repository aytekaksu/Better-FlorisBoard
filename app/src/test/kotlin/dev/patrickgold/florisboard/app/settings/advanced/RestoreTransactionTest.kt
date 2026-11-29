/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings.advanced

import dev.patrickgold.florisboard.ime.smartbar.quickaction.PendingPreferenceSave
import dev.patrickgold.florisboard.lib.ext.ExtensionManager
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

class RestoreTransactionTest :
    FunSpec({
        val root = Files.createTempDirectory("restore-transaction-test")

        afterSpec {
            root.toFile().deleteRecursively()
        }

        test("a late final-commit failure restores preferences and every live tree") {
            val fixture = root.fixture("late-failure")
            val keyboardSource = fixture.source("keyboard").apply {
                write("replaced.flex", "new replacement")
                write("added.flex", "new addition")
                write("file-to-dir/new.flex", "new nested file")
                write("dir-to-file", "new plain file")
            }
            val themeSource = fixture.source("theme").apply {
                write("incoming.flex", "new theme")
            }
            val liveKeyboard = fixture.live("keyboard").apply {
                write("kept.flex", "old kept")
                write("replaced.flex", "old replacement")
                write("file-to-dir", "old plain file")
                write("dir-to-file/old.flex", "old nested file")
            }
            val liveTheme = fixture.live("theme").apply {
                write("old.flex", "old theme")
            }
            val stagedPreferences = fixture.stagePreferences()

            shouldThrow<LateCommitFailure> {
                fixture.execute(
                    eraseExisting = false,
                    preferences = stagedPreferences,
                    directories = listOf(
                        RestoreDirectoryTransaction(keyboardSource, liveKeyboard),
                        RestoreDirectoryTransaction(themeSource, liveTheme),
                    ),
                ) {
                    fixture.preferenceValue shouldBe "new preferences"
                    liveKeyboard.contents() shouldBe mapOf(
                        "added.flex" to "new addition",
                        "kept.flex" to "old kept",
                        "replaced.flex" to "new replacement",
                        "file-to-dir/new.flex" to "new nested file",
                        "dir-to-file" to "new plain file",
                    )
                    liveTheme.contents() shouldBe mapOf(
                        "incoming.flex" to "new theme",
                        "old.flex" to "old theme",
                    )
                    throw LateCommitFailure()
                }
            }

            fixture.preferenceValue shouldBe "old preferences"
            liveKeyboard.contents() shouldBe mapOf(
                "kept.flex" to "old kept",
                "replaced.flex" to "old replacement",
                "file-to-dir" to "old plain file",
                "dir-to-file/old.flex" to "old nested file",
            )
            liveTheme.contents() shouldBe mapOf("old.flex" to "old theme")
            fixture.hasScratchData() shouldBe false
        }

        test("a successful erase keeps only staged data and runs final commit last") {
            val fixture = root.fixture("erase-success")
            val source = fixture.source("keyboard").apply {
                write("new.flex", "new keyboard")
            }
            val live = fixture.live("keyboard").apply {
                write("stale.flex", "stale keyboard")
                write("nested/old.flex", "old nested keyboard")
            }
            val stagedPreferences = fixture.stagePreferences()
            var finalCommitCalled = false

            fixture.execute(
                eraseExisting = true,
                preferences = stagedPreferences,
                directories = listOf(RestoreDirectoryTransaction(source, live)),
            ) {
                fixture.preferenceValue shouldBe "new preferences"
                live.contents() shouldBe mapOf("new.flex" to "new keyboard")
                finalCommitCalled = true
            }

            finalCommitCalled shouldBe true
            fixture.preferenceValue shouldBe "new preferences"
            live.contents() shouldBe mapOf("new.flex" to "new keyboard")
            fixture.hasScratchData() shouldBe false
        }

        test("cancellation during the noncancellable restore commit invalidates an older editor draft") {
            val fixture = root.fixture("cancel-during-commit")
            val stagedPreferences = fixture.stagePreferences("restored preferences")
            val commitEntered = CompletableDeferred<Unit>()
            val releaseCommit = CompletableDeferred<Unit>()

            coroutineScope {
                val save = PendingPreferenceSave(
                    this,
                    { fixture.preferenceValue },
                    { fixture.preferenceValue = it },
                    { throw it },
                )
                val oldEdit = save.open()
                val restore = async {
                    save.withReplacement {
                        fixture.execute(
                            eraseExisting = true,
                            preferences = stagedPreferences,
                        ) {
                            commitEntered.complete(Unit)
                            releaseCommit.await()
                        }
                    }
                }
                commitEntered.await()
                restore.cancel()
                releaseCommit.complete(Unit)
                restore.join()

                fixture.preferenceValue shouldBe "restored preferences"
                save.saveAndAwait("stale draft", oldEdit.epoch) shouldBe false
                fixture.preferenceValue shouldBe "restored preferences"
            }
        }

        test("restore excludes competing extension storage mutations through final commit") {
            val fixture = root.fixture("storage-guard")
            val source = fixture.source("theme").apply {
                write("incoming.flex", "new theme")
            }
            val live = fixture.live("theme")
            val commitEntered = CompletableDeferred<Unit>()
            val releaseCommit = CompletableDeferred<Unit>()

            coroutineScope {
                val restore = async {
                    fixture.execute(
                        directories = listOf(RestoreDirectoryTransaction(source, live)),
                    ) {
                        commitEntered.complete(Unit)
                        releaseCommit.await()
                    }
                }
                commitEntered.await()
                val competingMutation = async(start = CoroutineStart.UNDISPATCHED) {
                    ExtensionManager.withStorageMutation { }
                }

                competingMutation.isCompleted shouldBe false
                releaseCommit.complete(Unit)
                restore.await()
                competingMutation.await()
            }

            live.contents() shouldBe mapOf("incoming.flex" to "new theme")
            fixture.hasScratchData() shouldBe false
        }

        test("a preference apply which mutates and then fails restores its snapshot") {
            val fixture = root.fixture("partial-preference-failure")
            val stagedPreferences = fixture.stagePreferences()
            var finalCommitCalled = false
            val plan = stagedPreferences.copy(
                apply = { staged ->
                    fixture.preferenceValue = staged.readContents()
                    throw PartialApplyFailure()
                },
            )

            shouldThrow<PartialApplyFailure> {
                fixture.execute(preferences = plan) {
                    finalCommitCalled = true
                }
            }

            fixture.preferenceValue shouldBe "old preferences"
            finalCommitCalled shouldBe false
            fixture.hasScratchData() shouldBe false
        }

        test("a malformed preference candidate fails before live apply") {
            val fixture = root.fixture("malformed-preference")
            val stagedPreferences = fixture.stagePreferences("malformed preferences")
            var applyCalls = 0
            var rollbackCalls = 0
            var finalCommitCalled = false
            val plan = stagedPreferences.copy(
                prepare = { staged, snapshot, canonical ->
                    staged.readContents() shouldBe "malformed preferences"
                    snapshot.readContents() shouldBe "old preferences"
                    canonical.writeContents("partial candidate")
                    throw MalformedPreferenceFailure()
                },
                apply = {
                    applyCalls += 1
                    fixture.preferenceValue = it.readContents()
                },
                rollback = {
                    rollbackCalls += 1
                    fixture.preferenceValue = it.readContents()
                },
            )

            shouldThrow<MalformedPreferenceFailure> {
                fixture.execute(preferences = plan) {
                    finalCommitCalled = true
                }
            }

            fixture.preferenceValue shouldBe "old preferences"
            applyCalls shouldBe 0
            rollbackCalls shouldBe 0
            finalCommitCalled shouldBe false
            fixture.hasScratchData() shouldBe false
        }

        test("rollback removes a live tree which did not exist before restore") {
            val fixture = root.fixture("missing-live-rollback")
            val source = fixture.source("keyboard").apply {
                write("new.flex", "new keyboard")
            }
            val live = fixture.missingLive("keyboard")

            shouldThrow<LateCommitFailure> {
                fixture.execute(
                    eraseExisting = true,
                    directories = listOf(RestoreDirectoryTransaction(source, live)),
                ) {
                    live.contents() shouldBe mapOf("new.flex" to "new keyboard")
                    throw LateCommitFailure()
                }
            }

            Files.notExists(live, LinkOption.NOFOLLOW_LINKS) shouldBe true
            fixture.hasScratchData() shouldBe false
        }

        test("rollback retries once before returning the original failure") {
            val fixture = root.fixture("rollback-retry")
            val stagedPreferences = fixture.stagePreferences()
            var rollbackAttempts = 0
            val plan = stagedPreferences.copy(
                rollback = { snapshot ->
                    rollbackAttempts += 1
                    if (rollbackAttempts == 1) {
                        throw SyntheticRollbackFailure()
                    }
                    fixture.preferenceValue = snapshot.readContents()
                },
            )

            shouldThrow<LateCommitFailure> {
                fixture.execute(preferences = plan) {
                    throw LateCommitFailure()
                }
            }

            rollbackAttempts shouldBe 2
            fixture.preferenceValue shouldBe "old preferences"
            fixture.hasScratchData() shouldBe false
        }

        test("rollback failures wrap the original late failure") {
            val fixture = root.fixture("rollback-failure")
            val stagedPreferences = fixture.stagePreferences()
            var rollbackAttempts = 0
            val plan = stagedPreferences.copy(
                rollback = {
                    rollbackAttempts += 1
                    throw SyntheticRollbackFailure()
                },
            )

            val failure = shouldThrow<RestoreTransactionRollbackException> {
                fixture.execute(preferences = plan) {
                    throw LateCommitFailure()
                }
            }

            (failure.cause is LateCommitFailure) shouldBe true
            failure.suppressed.single()::class shouldBe SyntheticRollbackFailure::class
            failure.suppressed.single().suppressed.single()::class shouldBe SyntheticRollbackFailure::class
            rollbackAttempts shouldBe 2
            fixture.preferenceValue shouldBe "new preferences"
            fixture.hasScratchData() shouldBe false
        }
    })

private class LateCommitFailure : IOException("synthetic late commit failure")

private class PartialApplyFailure : IOException("synthetic preference apply failure")

private class MalformedPreferenceFailure : IOException("synthetic malformed preference failure")

private class SyntheticRollbackFailure : IOException("synthetic rollback failure")

private class RestoreTransactionFixture(private val root: Path) {
    private val scratchParent: Path = Files.createDirectory(root.resolve("private"))
    var preferenceValue = "old preferences"

    fun stagePreferences(incoming: String = "new preferences") = RestorePreferenceTransaction(
        stagedSource = root.write("source/preferences.jetpref", incoming),
        snapshot = { it.writeContents(preferenceValue) },
        prepare = { staged, _, canonical -> Files.copy(staged, canonical) },
        apply = { preferenceValue = it.readContents() },
        rollback = { preferenceValue = it.readContents() },
    )

    suspend fun execute(
        eraseExisting: Boolean = false,
        preferences: RestorePreferenceTransaction? = null,
        directories: List<RestoreDirectoryTransaction> = emptyList(),
        finalCommit: suspend () -> Unit,
    ) = RestoreTransaction.execute(scratchParent, eraseExisting, preferences, directories, finalCommit)

    fun source(name: String): Path = directory("source/$name")

    fun live(name: String): Path = directory("live/$name")

    fun missingLive(name: String): Path = root.resolve("live/$name").also { path ->
        Files.createDirectories(path.parent)
        Files.deleteIfExists(path)
    }

    fun hasScratchData(): Boolean =
        Files.exists(scratchParent.resolve(".restore-transactions"), LinkOption.NOFOLLOW_LINKS)

    private fun directory(relativePath: String): Path = root.resolve(relativePath).also { Files.createDirectories(it) }
}

private fun Path.write(relativePath: String, contents: String): Path {
    val file = resolve(relativePath)
    Files.createDirectories(file.parent)
    file.writeContents(contents)
    return file
}

private fun Path.contents(): Map<String, String> {
    val contents = sortedMapOf<String, String>()
    Files.walk(this).use { paths ->
        paths.filter { path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) }
            .forEach { path ->
                contents[relativize(path).joinToString("/")] = path.readContents()
            }
    }
    return contents
}

private fun Path.writeContents(contents: String) {
    Files.write(this, contents.toByteArray())
}

private fun Path.readContents(): String = String(Files.readAllBytes(this))

private fun Path.fixture(name: String): RestoreTransactionFixture =
    RestoreTransactionFixture(Files.createDirectories(resolve(name)))
