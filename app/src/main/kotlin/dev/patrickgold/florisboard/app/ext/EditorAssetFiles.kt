/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.ext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.patrickgold.florisboard.lib.cache.CacheManager
import dev.patrickgold.florisboard.lib.ext.SafeRelativePath
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

const val FONTS = "fonts"
const val IMAGES = "images"

internal enum class EditorAssetKind(val directory: String) {
    FONT(FONTS),
    IMAGE(IMAGES),
}

internal data class EditorAssetIdentity(
    val fileKey: Any?,
    val size: Long,
    val modified: FileTime,
    val created: FileTime,
) {
    companion object {
        fun of(attributes: BasicFileAttributes) = EditorAssetIdentity(
            fileKey = attributes.fileKey(),
            size = attributes.size(),
            modified = attributes.lastModifiedTime(),
            created = attributes.creationTime(),
        )
    }
}

internal data class EditorAssetFile(
    val kind: EditorAssetKind,
    val name: String,
    val identity: EditorAssetIdentity,
) {
    val relativePath get() = "/${kind.directory}/$name"
}

internal data class EditorAssetFiles(
    val fonts: List<EditorAssetFile> = emptyList(),
    val images: List<EditorAssetFile> = emptyList(),
)

internal enum class EditorAssetMutationResult {
    SUCCESS,
    INVALID_NAME,
    ALREADY_EXISTS,
    FAILURE,
}

/** Editor asset listing and mutations. Call on IO under the workspace's file-operation guard. */
internal class EditorAssetStore(private val workspaceRoot: Path) {
    private val extensionRoot = workspaceRoot.resolve("ext")

    fun list(): EditorAssetFiles {
        if (!isOpen()) return EditorAssetFiles()
        val files = EditorAssetFiles(
            fonts = list(EditorAssetKind.FONT),
            images = list(EditorAssetKind.IMAGE),
        )
        return files.takeIf { isOpen() } ?: EditorAssetFiles()
    }

    fun delete(file: EditorAssetFile): EditorAssetMutationResult {
        return try {
            val source = currentFile(file) ?: return EditorAssetMutationResult.FAILURE
            Files.delete(source)
            EditorAssetMutationResult.SUCCESS
        } catch (_: Exception) {
            EditorAssetMutationResult.FAILURE
        }
    }

    fun rename(file: EditorAssetFile, newName: String) = moveTo(newName) { name ->
        val source = currentFile(file) ?: return@moveTo EditorAssetMutationResult.FAILURE
        val target = source.parent.resolve(name.value)
        // Rename reports any occupied name as a collision. Install rejects links as invalid names.
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return@moveTo EditorAssetMutationResult.ALREADY_EXISTS
        if (name.resolveWithin(source.parent).getOrNull() != target) {
            return@moveTo EditorAssetMutationResult.INVALID_NAME
        }
        Files.move(source, target)
        EditorAssetMutationResult.SUCCESS
    }

    fun install(kind: EditorAssetKind, fileName: String, staged: Path, byteCount: Long) = moveTo(fileName) { name ->
        val directory = Files.createDirectories(extensionRoot.resolve(kind.directory))
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(directory)) {
            return@moveTo EditorAssetMutationResult.FAILURE
        }
        val root = directory.toRealPath()
        val target = name.resolveWithin(root).getOrNull()?.takeIf { it.parent == root }
            ?: return@moveTo EditorAssetMutationResult.INVALID_NAME
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return@moveTo EditorAssetMutationResult.ALREADY_EXISTS
        if (
            !Files.isRegularFile(staged, LinkOption.NOFOLLOW_LINKS) ||
            Files.isSymbolicLink(staged) ||
            Files.size(staged) != byteCount
        ) {
            return@moveTo EditorAssetMutationResult.FAILURE
        }
        Files.move(staged, target)
        EditorAssetMutationResult.SUCCESS
    }

    private inline fun moveTo(
        fileName: String,
        move: (SafeRelativePath) -> EditorAssetMutationResult,
    ): EditorAssetMutationResult {
        val name = safeName(fileName) ?: return EditorAssetMutationResult.INVALID_NAME
        return try {
            move(name)
        } catch (_: FileAlreadyExistsException) {
            EditorAssetMutationResult.ALREADY_EXISTS
        } catch (_: Exception) {
            EditorAssetMutationResult.FAILURE
        }
    }

    private fun list(kind: EditorAssetKind): List<EditorAssetFile> {
        return try {
            val directory = safeDirectory(kind) ?: return emptyList()
            Files.newDirectoryStream(directory).use { entries ->
                entries.mapNotNull { entry ->
                    try {
                        val attributes = Files.readAttributes(
                            entry, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS,
                        )
                        if (attributes.isRegularFile) {
                            EditorAssetFile(kind, entry.fileName.toString(), EditorAssetIdentity.of(attributes))
                        } else null
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isOpen() =
        Files.isDirectory(workspaceRoot, LinkOption.NOFOLLOW_LINKS) &&
            Files.isDirectory(extensionRoot, LinkOption.NOFOLLOW_LINKS)

    private fun safeDirectory(kind: EditorAssetKind): Path? {
        val directory = extensionRoot.resolve(kind.directory)
        if (!isOpen() || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return null
        return directory.toRealPath()
    }

    private fun currentFile(file: EditorAssetFile): Path? {
        val directory = safeDirectory(file.kind) ?: return null
        val path = safeName(file.name)?.resolveWithin(directory)?.getOrNull() ?: return null
        val attributes = Files.readAttributes(
            path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS,
        )
        return path.takeIf { attributes.isRegularFile && EditorAssetIdentity.of(attributes) == file.identity }
    }

    private fun safeName(name: String): SafeRelativePath? =
        SafeRelativePath.parse(name).getOrNull()?.takeIf { '/' !in it.value }
}

@Composable
internal fun rememberEditorAssetFiles(workspace: CacheManager.ThemeEditorWorkspace): EditorAssetFiles? {
    val store = remember(workspace) { EditorAssetStore(workspace.dir.toPath()) }
    var files by remember(workspace) { mutableStateOf<EditorAssetFiles?>(null) }
    val requestedVersion = workspace.version
    val requestedAction = workspace.currentAction
    LaunchedEffect(store, requestedVersion, requestedAction) {
        files = null
        if (requestedAction == null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            workspace.withOpenFileOperation { store.list() } ?: EditorAssetFiles()
        }
        currentCoroutineContext().ensureActive()
        if (workspace.version == requestedVersion && workspace.currentAction === requestedAction) {
            files = loaded
        }
    }
    return files
}
