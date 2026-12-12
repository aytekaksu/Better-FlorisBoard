/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings.advanced

import dev.patrickgold.florisboard.lib.ext.ExtensionManager
import dev.patrickgold.florisboard.lib.io.ZipUtils
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class RestorePreferenceTransaction(
    val stagedSource: Path,
    val snapshot: suspend (Path) -> Unit,
    val prepare: suspend (
        stagedSource: Path,
        snapshot: Path,
        canonicalDestination: Path,
    ) -> Unit,
    val apply: suspend (Path) -> Unit,
    val rollback: suspend (Path) -> Unit,
)

internal data class RestoreDirectoryTransaction(
    val stagedSource: Path,
    val liveTarget: Path,
)

internal class RestoreTransactionRollbackException(
    cause: Throwable,
    rollbackFailures: List<Throwable>,
) : IOException("Restore failed and could not be rolled back completely.", cause) {
    init {
        rollbackFailures.forEach(::addSuppressed)
    }
}

/**
 * Coordinates one restore attempt with in-process rollback.
 *
 * Incoming data and current live state are copied into private scratch space
 * before the first mutation. Once mutation starts, the final commit and any
 * required rollback run without cancellation. Scratch is not a persistent
 * journal, so this does not recover from process or power loss.
 */
internal object RestoreTransaction {
    private const val SCRATCH_CONTAINER_NAME = ".restore-transactions"
    private const val SCRATCH_PREFIX = "restore-"
    private val transactionLock = Mutex()

    suspend fun execute(
        scratchParent: Path,
        eraseExisting: Boolean,
        preferences: RestorePreferenceTransaction?,
        directories: List<RestoreDirectoryTransaction>,
        finalCommit: suspend () -> Unit,
    ) {
        require(preferences != null || directories.isNotEmpty()) {
            "A restore transaction must contain a non-clipboard component."
        }
        validatePlans(scratchParent, preferences, directories)
        transactionLock.withLock {
            ExtensionManager.withStorageMutation {
                val scratch = RestoreScratch.create(scratchParent)
                val result = runCatching {
                    val prepared = scratch.prepare(preferences, directories)
                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable) {
                        scratch.commitOrRollback(eraseExisting, preferences, prepared, finalCommit)
                    }
                }
                withContext(NonCancellable) { scratch.close(result.exceptionOrNull()) }
                result.getOrThrow()
            }
        }
    }

    private suspend fun RestoreScratch.prepare(
        preferences: RestorePreferenceTransaction?,
        directories: List<RestoreDirectoryTransaction>,
    ): List<PreparedDirectory> {
        // Finish copying every incoming component before taking live snapshots.
        if (preferences != null) {
            ZipUtils.copyFileNoFollow(preferences.stagedSource.toFile(), stagedPreference.toFile())
        }
        val staged = directories.mapIndexed { index, plan ->
            val destination = incoming.resolve("tree-$index")
            ZipUtils.copyDirectoryNoFollow(plan.stagedSource.toFile(), destination.toFile())
            plan.copy(stagedSource = destination)
        }

        if (preferences != null) {
            preferences.snapshot(preferenceSnapshot)
            requireRegularFileNoFollow(preferenceSnapshot)
        }
        val prepared = staged.mapIndexed { index, plan ->
            val existed = Files.exists(plan.liveTarget, LinkOption.NOFOLLOW_LINKS)
            val snapshot = snapshots.resolve("tree-$index")
            ZipUtils.copyDirectoryNoFollow(plan.liveTarget.toFile(), snapshot.toFile(), allowMissing = true)
            PreparedDirectory(plan.stagedSource, plan.liveTarget, snapshot, existed)
        }
        if (preferences != null) {
            preferences.prepare(stagedPreference, preferenceSnapshot, canonicalPreference)
            requireRegularFileNoFollow(canonicalPreference)
        }
        return prepared
    }

    private suspend fun RestoreScratch.commitOrRollback(
        eraseExisting: Boolean,
        preference: RestorePreferenceTransaction?,
        directories: List<PreparedDirectory>,
        finalCommit: suspend () -> Unit,
    ) {
        // Register each undo before applying: even a failed write may have changed live data.
        val undo = mutableListOf<suspend () -> Unit>()
        try {
            preference?.let { plan ->
                undo.add { plan.rollback(preferenceSnapshot) }
                plan.apply(canonicalPreference)
            }
            directories.forEach { directory ->
                undo.add { restoreDirectory(directory) }
                applyDirectory(directory, eraseExisting)
            }
            finalCommit()
        } catch (failure: Throwable) {
            val rollbackFailures = undo.asReversed().mapNotNull { rollbackWithRetry(it) }
            if (rollbackFailures.isNotEmpty()) {
                throw RestoreTransactionRollbackException(failure, rollbackFailures)
            }
            throw failure
        }
    }

    private fun applyDirectory(directory: PreparedDirectory, eraseExisting: Boolean) {
        val source = directory.stagedSource
        val target = directory.liveTarget
        ensureTargetDirectory(target)
        if (eraseExisting) {
            deleteTreeNoFollow(target, preserveRoot = true)
        } else {
            clearMergeCollisions(source, target)
        }
        ZipUtils.copyDirectoryNoFollow(source.toFile(), target.toFile())
    }

    private fun restoreDirectory(directory: PreparedDirectory) {
        val target = directory.liveTarget
        val targetAttributes = readAttributesOrNull(target)
        when {
            targetAttributes == null -> Unit
            targetAttributes.isSymbolicLink || !targetAttributes.isDirectory ->
                throw IOException("Restore destination changed during rollback.")
            else -> deleteTreeNoFollow(target, preserveRoot = true)
        }
        if (directory.originallyExisted) {
            ensureTargetDirectory(target)
            ZipUtils.copyDirectoryNoFollow(directory.snapshot.toFile(), target.toFile())
        } else if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            deleteTreeNoFollow(target, preserveRoot = false)
        }
    }

    private fun clearMergeCollisions(
        sourceRoot: Path,
        targetRoot: Path,
    ) {
        collectTreeEntries(sourceRoot).forEach { source ->
            val destination = targetRoot.resolve(source.relativePath).normalize()
            if (!destination.startsWith(targetRoot)) {
                throw IOException("Restore path escapes its destination.")
            }
            val destinationAttributes = readAttributesOrNull(destination) ?: return@forEach
            if (destinationAttributes.isSymbolicLink) {
                throw IOException("Restore destination contains a symbolic link.")
            }
            when {
                source.isDirectory && destinationAttributes.isDirectory -> Unit
                destinationAttributes.isRegularFile -> Files.delete(destination)
                !source.isDirectory && destinationAttributes.isDirectory ->
                    deleteTreeNoFollow(destination, preserveRoot = false)
                else -> throw IOException("Restore destination contains an unsupported entry.")
            }
        }
    }

    private fun collectTreeEntries(root: Path): List<TreeEntry> = buildList {
        walkRestoreTreeNoFollow(
            root = root,
            deleting = false,
            beforeDirectory = { if (it != root) add(TreeEntry(root.relativize(it), isDirectory = true)) },
            onFile = { add(TreeEntry(root.relativize(it), isDirectory = false)) },
        )
    }

    private fun deleteTreeNoFollow(root: Path, preserveRoot: Boolean) = walkRestoreTreeNoFollow(
        root = root,
        deleting = true,
        onFile = { Files.deleteIfExists(it) },
        afterDirectory = { if (!preserveRoot || it != root) Files.deleteIfExists(it) },
    )

    private fun walkRestoreTreeNoFollow(
        root: Path,
        deleting: Boolean,
        beforeDirectory: (Path) -> Unit = {},
        onFile: (Path) -> Unit,
        afterDirectory: (Path) -> Unit = {},
    ) {
        val role = if (deleting) "destination" else "source"
        val attributes = if (deleting) readAttributesOrNull(root) ?: return else readAttributesNoFollow(root)
        if (attributes.isSymbolicLink || !attributes.isDirectory) {
            throw IOException("Restore $role is not a regular directory.")
        }
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink || !attrs.isDirectory) {
                        throw IOException("Restore $role contains an unsupported directory.")
                    }
                    beforeDirectory(dir)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink || !attrs.isRegularFile) {
                        throw IOException("Restore $role contains an unsupported file.")
                    }
                    onFile(file)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, error: IOException): FileVisitResult {
                    if (deleting && Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                        return FileVisitResult.CONTINUE
                    }
                    throw IOException("Cannot inspect restore $role.", error)
                }

                override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                    if (error != null) throw error
                    afterDirectory(dir)
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }

    private fun ensureTargetDirectory(path: Path) {
        val attributes = readAttributesOrNull(path)
        if (attributes != null) {
            if (attributes.isSymbolicLink || !attributes.isDirectory) {
                throw IOException("Restore destination is not a regular directory.")
            }
            return
        }
        val parent = path.parent ?: throw IOException("Restore destination has no parent.")
        val parentAttributes = readAttributesNoFollow(parent)
        if (parentAttributes.isSymbolicLink || !parentAttributes.isDirectory) {
            throw IOException("Restore destination parent is unavailable.")
        }
        Files.createDirectory(path)
    }

    private fun validatePlans(
        scratchParent: Path,
        preferences: RestorePreferenceTransaction?,
        directories: List<RestoreDirectoryTransaction>,
    ) {
        val normalizedScratchParent = scratchParent.toAbsolutePath().normalize()
        val normalizedScratchContainer =
            normalizedScratchParent.resolve(SCRATCH_CONTAINER_NAME)
        val normalizedTargets = directories.map { it.liveTarget.toAbsolutePath().normalize() }
        require(normalizedTargets.toSet().size == normalizedTargets.size) {
            "Restore directory targets must be unique."
        }
        normalizedTargets.forEachIndexed { index, target ->
            require(!pathsOverlap(target, normalizedScratchContainer)) {
                "Restore scratch space overlaps a live destination."
            }
            for (otherIndex in index + 1 until normalizedTargets.size) {
                require(!pathsOverlap(target, normalizedTargets[otherIndex])) {
                    "Restore directory targets must not overlap."
                }
            }
        }
        preferences?.let {
            val source = it.stagedSource.toAbsolutePath().normalize()
            require(normalizedTargets.none { target -> pathsOverlap(source, target) }) {
                "Preference source overlaps a live destination."
            }
        }
        directories.forEach { plan ->
            val source = plan.stagedSource.toAbsolutePath().normalize()
            require(!pathsOverlap(source, normalizedScratchContainer)) {
                "Restore source overlaps its scratch space."
            }
            require(normalizedTargets.none { target -> pathsOverlap(source, target) }) {
                "Restore source overlaps a live destination."
            }
        }
    }

    private fun pathsOverlap(
        first: Path,
        second: Path,
    ): Boolean = first.startsWith(second) || second.startsWith(first)

    private fun requireRegularFileNoFollow(path: Path) {
        val attributes = readAttributesNoFollow(path)
        if (attributes.isSymbolicLink || !attributes.isRegularFile) {
            throw IOException("Preference snapshot is unavailable.")
        }
    }

    private fun readAttributesOrNull(path: Path): BasicFileAttributes? = try {
        readAttributesNoFollow(path)
    } catch (_: java.nio.file.NoSuchFileException) {
        null
    }

    private fun readAttributesNoFollow(path: Path): BasicFileAttributes =
        Files.readAttributes(
            path,
            BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS,
        )

    private suspend fun rollbackWithRetry(block: suspend () -> Unit): Throwable? {
        val firstFailure = runCatching { block() }.exceptionOrNull() ?: return null
        return runCatching { block() }.exceptionOrNull()?.apply { addSuppressed(firstFailure) }
    }

    private class PreparedDirectory(
        val stagedSource: Path,
        val liveTarget: Path,
        val snapshot: Path,
        val originallyExisted: Boolean,
    )

    private data class TreeEntry(
        val relativePath: Path,
        val isDirectory: Boolean,
    )

    private class RestoreScratch private constructor(
        val container: Path,
        val root: Path,
        val incoming: Path,
        val snapshots: Path,
    ) {
        val stagedPreference = incoming.resolve("preferences.jetpref")
        val preferenceSnapshot = snapshots.resolve("preferences.jetpref")
        val canonicalPreference = incoming.resolve("canonical-preferences.jetpref")

        fun close(operationFailure: Throwable?) {
            val rootFailure = runCatching { deleteTreeNoFollow(root, preserveRoot = false) }.exceptionOrNull()
            val containerFailure = runCatching { Files.deleteIfExists(container) }.exceptionOrNull()
            if (rootFailure != null && containerFailure != null) rootFailure.addSuppressed(containerFailure)
            // Cleanup cannot undo a successful commit. StagedRestore also removes the enclosing container.
            (rootFailure ?: containerFailure)?.let { operationFailure?.addSuppressed(it) }
        }

        companion object {
            fun create(parent: Path): RestoreScratch {
                val parentAttributes = readAttributesNoFollow(parent)
                if (parentAttributes.isSymbolicLink || !parentAttributes.isDirectory) {
                    throw IOException("Restore scratch parent is unavailable.")
                }
                val container = parent.resolve(SCRATCH_CONTAINER_NAME)
                val containerAttributes = readAttributesOrNull(container)
                if (containerAttributes == null) {
                    Files.createDirectory(container)
                } else if (containerAttributes.isSymbolicLink || !containerAttributes.isDirectory) {
                    throw IOException("Restore scratch space is unavailable.")
                }
                Files.newDirectoryStream(container).use { entries ->
                    entries.forEach { entry ->
                        if (entry.fileName.toString().startsWith(SCRATCH_PREFIX)) {
                            deleteTreeNoFollow(entry, preserveRoot = false)
                        }
                    }
                }
                val root = Files.createTempDirectory(container, SCRATCH_PREFIX)
                val incoming = Files.createDirectory(root.resolve("incoming"))
                val snapshots = Files.createDirectory(root.resolve("snapshots"))
                return RestoreScratch(container, root, incoming, snapshots)
            }
        }
    }
}
