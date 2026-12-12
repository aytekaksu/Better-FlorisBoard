/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.lib.cache

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.patrickgold.florisboard.app.ext.ThemeEditorAction
import dev.patrickgold.florisboard.app.settings.advanced.BackupArchive
import dev.patrickgold.florisboard.app.settings.advanced.BackupArchiveSession
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.ime.clipboard.provider.DisposableExternalContentImporter
import dev.patrickgold.florisboard.ime.clipboard.provider.StagedExternalContent
import dev.patrickgold.florisboard.ime.theme.ThemeExtensionEditor
import dev.patrickgold.florisboard.ime.theme.ThemeMaterialization
import dev.patrickgold.florisboard.lib.devtools.flogError
import dev.patrickgold.florisboard.lib.ext.Extension
import dev.patrickgold.florisboard.lib.ext.ExtensionDefaults
import dev.patrickgold.florisboard.lib.ext.InstalledExtensionArchiveFingerprint
import dev.patrickgold.florisboard.lib.ext.decodeExtensionManifest
import dev.patrickgold.florisboard.lib.ext.validateForImport
import dev.patrickgold.florisboard.lib.io.BoundedExtensionArchive
import dev.patrickgold.florisboard.lib.io.ExtensionImportBudget
import dev.patrickgold.florisboard.lib.io.ExtensionImportLimitException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.florisboard.lib.android.conservativeUsableSpace
import org.florisboard.lib.kotlin.io.FsDir
import org.florisboard.lib.kotlin.io.FsFile
import org.florisboard.lib.kotlin.io.subDir
import org.florisboard.lib.kotlin.io.subFile
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal inline fun <T> StagedExternalContent?.useForExtensionImport(
    block: (StagedExternalContent) -> T,
): T = use { staged ->
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
    block(staged ?: throw ExtensionImportException())
}

class CacheManager(context: Context) {
    companion object {
        private const val InputDirName = "input"
        private const val OutputDirName = "output"

        private const val ImporterDirName = "importer"
        private const val EditorDirName = "editor"
        private const val BackupAndRestoreDirName = "backup-and-restore"

        private const val DefaultImportDisplayLabel = "Extension file"
        private const val ExtensionSourceStagingDirName = "extension-provider-imports"
        private const val ExtensionSourceTimeoutMs = 30_000L
        private const val ImportStorageHeadroom = 128L * 1_024L * 1_024L
        private const val MaxImportFiles = 64
        private const val MaxManifestSize = 1L * 1_024L * 1_024L
        internal const val MaxImportDisplayLabelLength = 128
        const val MaxImportSourceSize = 64L * 1024L * 1024L

        internal fun sanitizeImportDisplayLabel(rawLabel: String?): String {
            if (rawLabel == null) return DefaultImportDisplayLabel
            return buildString(minOf(rawLabel.length, MaxImportDisplayLabelLength)) {
                var pendingSpace = false
                for (char in rawLabel) {
                    val isUnsafe = char == '/' ||
                        char == '\\' ||
                        char.isISOControl() ||
                        Character.getType(char) == Character.FORMAT.toInt()
                    if (isUnsafe || char.isWhitespace()) {
                        pendingSpace = isNotEmpty()
                        continue
                    }
                    if (pendingSpace && length < MaxImportDisplayLabelLength) {
                        append(' ')
                    }
                    if (length >= MaxImportDisplayLabelLength) break
                    append(char)
                    pendingSpace = false
                }
            }.ifBlank { DefaultImportDisplayLabel }
        }
    }

    private val appContext by context.appContext()
    private val extensionSourceImporter = DisposableExternalContentImporter(
        context = context,
        timeoutMs = ExtensionSourceTimeoutMs,
        stageCapacity = { MaxImportSourceSize },
        stagingDirectory = ExtensionSourceStagingDirName,
    )
    private val workspaceCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val importer = WorkspacesContainer(
        ImporterDirName,
        onFailedClose = {
            flogError { "Import workspace creation cleanup failed." }
            queueFailedImporterCleanup(it)
        },
    ) { ImporterWorkspace(it) }
    val themeEditor = WorkspacesContainer(EditorDirName) { ThemeEditorWorkspace(it) }
    val backupAndRestore = WorkspacesContainer(BackupAndRestoreDirName) { BackupAndRestoreWorkspace(it) }
    private val importerJanitor = ImportWorkspaceJanitor(workspaceCleanupScope) { directory ->
        synchronized(importer) {
            if (importer.getWorkspaceByUuid(directory.name) != null || Files.isSymbolicLink(directory.toPath())) {
                false
            } else {
                !directory.exists() || directory.deleteRecursively()
            }
        }
    }

    internal fun queueFailedImporterCleanup(workspace: ImporterWorkspace) {
        val directory = workspace.dir
        if (directory.parentFile == importer.dir &&
            runCatching { UUID.fromString(directory.name).toString() == directory.name }.getOrDefault(false)
        ) {
            importerJanitor.enqueue(directory)
        }
    }

    private fun createWorkspaceDirectory(directory: FsDir) {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Unable to create private workspace.")
        }
    }

    private fun requireImportStorage(directory: FsDir, maximumWriteBytes: Long) {
        val requiredBytes = maximumWriteBytes + ImportStorageHeadroom
        if (maximumWriteBytes < 0L ||
            requiredBytes < maximumWriteBytes ||
            directory.conservativeUsableSpace() < requiredBytes
        ) {
            throw ExtensionImportException()
        }
    }

    private fun removeRejectedImport(file: FsFile, extractedDir: FsDir) {
        val extractedRemoved = !extractedDir.exists() || extractedDir.deleteRecursively()
        val sourceRemoved = !file.exists() || file.delete()
        if (!extractedRemoved || !sourceRemoved) {
            throw IOException("Unable to clean private import data.")
        }
    }

    private fun ensureImportThreadActive() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
    }

    suspend fun readFromUriIntoCache(uri: Uri) = readFromUriIntoCache(listOf(uri))

    suspend fun readFromUriIntoCache(uriList: List<Uri>): ImporterWorkspace {
        var completedWorkspace: ImporterWorkspace? = null
        try {
            return runInterruptible(Dispatchers.IO) {
                readFromUriIntoCacheBlocking(uriList).also { completedWorkspace = it }
            }
        } catch (error: CancellationException) {
            try {
                completedWorkspace?.retire()
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    private fun readFromUriIntoCacheBlocking(uriList: List<Uri>): ImporterWorkspace {
        if (uriList.size !in 1..MaxImportFiles) {
            throw ExtensionImportException()
        }
        var pending: ImporterWorkspace? = null
        try {
            val workspace = importer.new().also { pending = it }
            val budget = ExtensionImportBudget()
            workspace.inputFileInfos = buildList(uriList.size) {
                for (uri in uriList) add(budget.beginInput().use { stageImportInput(workspace, uri, it) })
            }
            pending = null
            return workspace
        } catch (error: Exception) {
            if (error is CancellationException || error is InterruptedException) throw error
            throw ExtensionImportException()
        } finally {
            pending?.let { workspace ->
                if (runCatching { workspace.close() }.isFailure) {
                    flogError { "Partial import workspace cleanup failed." }
                    queueFailedImporterCleanup(workspace)
                }
            }
        }
    }

    private fun stageImportInput(
        workspace: ImporterWorkspace,
        uri: Uri,
        admission: ExtensionImportBudget.Admission,
    ): FileInfo {
        requireImportStorage(workspace.dir, MaxImportSourceSize)
        val sourceLimit = minOf(MaxImportSourceSize, admission.remainingSourceBytes())
        if (sourceLimit <= 0L) throw ExtensionImportLimitException()
        return extensionSourceImporter.stage(uri, maximumBytes = sourceLimit, minimumBytes = 0L)
            .useForExtensionImport { staged ->
                val file = workspace.inputDir.subFile("${UUID.randomUUID()}.flex")
                val displayLabel = sanitizeImportDisplayLabel(staged.displayName)
                val mimeType = when (val fromProvider = staged.sourceMimeType) {
                    "application/zip", "application/octet-stream" -> "application/vnd.florisboard.extension+zip"
                    else -> fromProvider
                }
                Files.move(staged.path, file.toPath())
                admission.addSourceBytes(staged.byteCount.toInt())
                requireImportStorage(workspace.dir, BoundedExtensionArchive.DefaultLimits.maxExpandedBytes)
                val stagingDir = workspace.outputDir.subDir(file.nameWithoutExtension)
                val stagedExtension = try {
                    val extension = BoundedExtensionArchive.extractAfterInspectingText(
                        source = file.toPath(),
                        destination = stagingDir.toPath(),
                        relativePath = ExtensionDefaults.MANIFEST_FILE_NAME,
                        maxTextBytes = MaxManifestSize,
                        admission = admission,
                    ) { json ->
                        decodeExtensionManifest(json).getOrThrow().also {
                            check(it.validateForImport().isValid) { "Extension manifest is invalid." }
                        }
                    }
                    ensureImportThreadActive()
                    StagedExtension(extension, stagingDir)
                } catch (error: Exception) {
                    when (error) {
                        is CancellationException, is InterruptedException, is ExtensionImportLimitException -> throw error
                        else -> null
                    }
                }
                ensureImportThreadActive()
                if (stagedExtension == null) {
                    removeRejectedImport(file, stagingDir)
                    admission.commitAttempt()
                } else {
                    admission.commit()
                }
                FileInfo(file, displayLabel, mimeType, staged.byteCount, stagedExtension)
            }
    }

    open inner class WorkspacesContainer<T : Workspace> internal constructor(
        val dirName: String,
        private val onFailedClose: (T) -> Unit = {},
        val factory: (uuid: String) -> T,
    ) {
        private val workspaces = ConcurrentHashMap<String, T>()

        val dir: FsDir = appContext.cacheDir.subDir(dirName)

        fun new(uuid: String = UUID.randomUUID().toString()): T = synchronized(this) {
            val workspace = factory(uuid)
            add(workspace)
            try {
                workspace.mkdirs()
                workspace
            } catch (error: Throwable) {
                if (runCatching { workspace.close() }.isFailure) {
                    runCatching { onFailedClose(workspace) }
                }
                throw error
            }
        }

        internal fun add(workspace: T) {
            workspaces[workspace.uuid] = workspace
        }

        internal fun remove(workspace: Workspace) {
            val registered = workspaces[workspace.uuid]
            if (registered === workspace) {
                workspaces.remove(workspace.uuid, registered)
            }
        }

        fun getWorkspaceByUuid(uuid: String): T? = workspaces[uuid]
    }

    abstract inner class Workspace(val uuid: String, private val container: WorkspacesContainer<*>) : Closeable {
        val dir: FsDir = container.dir.subDir(uuid)
        protected abstract val directoriesToCreate: List<FsDir>
        private var cleanupComplete = false

        fun mkdirs() {
            createWorkspaceDirectory(dir)
            directoriesToCreate.forEach(::createWorkspaceDirectory)
        }

        fun isOpen() = dir.exists()

        fun isClosed() = !dir.exists()

        /** Only the current owner may use its files; serialize with creation and close. Call off Main. */
        internal fun <R> withOpenFileOperation(block: () -> R): R? = synchronized(container) {
            if (!cleanupComplete && container.getWorkspaceByUuid(uuid) === this && dir.exists()) block() else null
        }

        override fun close() {
            synchronized(container) {
                if (cleanupComplete) return
                try {
                    val registered = container.getWorkspaceByUuid(uuid)
                    if (registered == null || registered === this) {
                        repeat(2) {
                            if (dir.exists()) {
                                dir.deleteRecursively()
                            }
                        }
                        if (dir.exists()) {
                            throw IOException("Unable to delete private workspace.")
                        }
                    }
                    cleanupComplete = true
                } finally {
                    container.remove(this)
                }
            }
        }
    }

    inner class ImporterWorkspace(uuid: String) : Workspace(uuid, importer) {
        private val retirement = ImportWorkspaceRetirement(
            workspaceCleanupScope,
            onTerminalFailure = { error ->
                flogError { "Import workspace retirement failed: failureClass=${error.javaClass.simpleName}" }
                queueFailedImporterCleanup(this)
            },
        ) { close() }

        val inputDir: FsDir = dir.subDir(InputDirName)
        val outputDir: FsDir = dir.subDir(OutputDirName)
        override val directoriesToCreate get() = listOf(inputDir, outputDir)

        internal var inputFileInfos = emptyList<FileInfo>()

        /** Keep extracted files available until the current install attempt ends. */
        fun retainForImport(): Closeable = retirement.retainForImport()

        fun requestRetirement() = retirement.request()

        suspend fun retire() = retirement.retire()

    }

    inner class ThemeEditorWorkspace(uuid: String) : Workspace(uuid, themeEditor) {
        val extDir: FsDir = dir.subDir("ext")
        val saverDir: FsDir = dir.subDir("saver")
        override val directoriesToCreate get() = listOf(extDir, saverDir)
        val previewMaterialization = ThemeMaterialization(extDir) { }

        var currentAction by mutableStateOf<ThemeEditorAction?>(null)
        lateinit var editor: ThemeExtensionEditor
            private set
        internal var originalArchiveFingerprint: InstalledExtensionArchiveFingerprint? = null
        var saveInProgress by mutableStateOf(false)
        var archiveSaved by mutableStateOf(false)
        var version by mutableIntStateOf(0)

        val isModified get() = version > 0
        val hasEditor get() = this::editor.isInitialized

        fun setEditor(editor: ThemeExtensionEditor) {
            check(!hasEditor) { "Theme editor is already initialized." }
            this.editor = editor
        }

        inline fun <R> update(block: ThemeExtensionEditor.() -> R): R {
            return editor.block().also { version++ }
        }
    }

    inner class BackupAndRestoreWorkspace(uuid: String) : Workspace(uuid, backupAndRestore) {
        val inputDir: FsDir = dir.subDir(InputDirName)
        val outputDir: FsDir = dir.subDir(OutputDirName)
        override val directoriesToCreate get() = listOf(inputDir, outputDir)

        lateinit var zipFile: FsFile
        internal lateinit var metadata: BackupArchive.Metadata
        var restoreWarningId: Int? = null
        private val restoreSessionGuard = Any()
        private var restoreLifecycleClosed = false
        private var currentRestoreSession: BackupArchiveSession? = null

        internal val restoreSession: BackupArchiveSession?
            get() = synchronized(restoreSessionGuard) { currentRestoreSession }

        internal fun replaceRestoreSession(session: BackupArchiveSession?) {
            synchronized(restoreSessionGuard) {
                if (restoreLifecycleClosed) {
                    session?.close()
                    return
                }
                if (currentRestoreSession === session) return
                val previousSession = currentRestoreSession
                currentRestoreSession = session
                previousSession?.close()
            }
        }

        internal fun requestClose(child: Closeable? = null): Job = workspaceCleanupScope.launch {
            fun closeFailure(resource: Closeable?): Exception? = try {
                resource?.close()
                null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                error
            }

            var childFailure: Exception? = null
            var workspaceFailure: Exception? = null
            repeat(2) {
                try {
                    childFailure = closeFailure(child)
                } finally {
                    workspaceFailure = closeFailure(this@BackupAndRestoreWorkspace)
                }
            }
            childFailure?.let { error ->
                flogError { "Backup child cleanup failed: failureClass=${error.javaClass.simpleName}" }
            }
            workspaceFailure?.let { error ->
                flogError { "Backup workspace cleanup failed: failureClass=${error.javaClass.simpleName}" }
            }
        }

        override fun close() {
            synchronized(backupAndRestore) {
                val sessionToClose = synchronized(restoreSessionGuard) {
                    if (restoreLifecycleClosed) {
                        null
                    } else {
                        restoreLifecycleClosed = true
                        currentRestoreSession.also { currentRestoreSession = null }
                    }
                }
                try {
                    sessionToClose?.close()
                } finally {
                    super.close()
                }
            }
        }
    }

    internal class StagedExtension(val extension: Extension, val directory: FsDir)

    internal data class FileInfo(
        val file: FsFile,
        val displayLabel: String,
        val mediaType: String?,
        val size: Long,
        val stagedExtension: StagedExtension?,
        var skipReason: Int? = null,
    )
}

class ExtensionImportException internal constructor() :
    IOException("Unable to import selected extension data.")
