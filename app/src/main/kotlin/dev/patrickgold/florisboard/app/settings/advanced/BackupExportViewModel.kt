/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings.advanced

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.patrickgold.florisboard.lib.cache.CacheManager
import dev.patrickgold.florisboard.lib.devtools.flogError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.florisboard.lib.android.writeFromFile
import java.util.concurrent.atomic.AtomicReference

internal enum class BackupExportPhase(val isBusy: Boolean = false, val requiresCurrentRoute: Boolean = false) {
    IDLE,
    PREPARING(isBusy = true),
    DOCUMENT_PICKER_PENDING(isBusy = true, requiresCurrentRoute = true),
    AWAITING_DOCUMENT(isBusy = true),
    WRITING(isBusy = true),
    SHARE_PENDING(isBusy = true, requiresCurrentRoute = true),
    SHARING(isBusy = true),
    SUCCEEDED(requiresCurrentRoute = true),
    FAILED(requiresCurrentRoute = true),
}

private class PendingShare(val store: BackupShareLeaseStore, val lease: BackupShareLeaseStore.Lease)

/** Owns one prepared archive across configuration changes and picker callbacks. */
internal class BackupExportViewModel : ViewModel() {
    val filesSelector = Backup.FilesSelector()

    var destination by mutableStateOf(Backup.Destination.FILE_SYS)

    var phase by mutableStateOf(BackupExportPhase.IDLE)
        private set

    var failureClass by mutableStateOf<String?>(null)
        private set

    private var workspace: CacheManager.BackupAndRestoreWorkspace? = null
    private var pendingShare: PendingShare? = null

    fun submit(context: Context, cacheManager: CacheManager) {
        if (phase != BackupExportPhase.IDLE || !filesSelector.atLeastOneSelected()) return
        val selection = filesSelector.snapshot()
        val selectedDestination = destination
        val appContext = context.applicationContext
        retireWorkspace()
        retirePendingShare()
        failureClass = null
        phase = BackupExportPhase.PREPARING
        viewModelScope.launch {
            try {
                val prepared = prepareBackupWorkspace(appContext, cacheManager, selection)
                when (selectedDestination) {
                    Backup.Destination.FILE_SYS -> {
                        workspace = prepared
                        phase = BackupExportPhase.DOCUMENT_PICKER_PENDING
                    }
                    Backup.Destination.SHARE_INTENT -> {
                        val store = BackupShareLeaseStore(appContext)
                        val unclaimed = AtomicReference<BackupShareLeaseStore.Lease?>()
                        try {
                            val lease = withContext(Dispatchers.IO) {
                                store.publish(prepared.zipFile).also(unclaimed::set)
                            }
                            withContext(NonCancellable + Dispatchers.IO) { closeWorkspace(prepared) }
                            currentCoroutineContext().ensureActive()
                            pendingShare = PendingShare(store, lease)
                            unclaimed.set(null)
                            phase = BackupExportPhase.SHARE_PENDING
                        } finally {
                            withContext(NonCancellable + Dispatchers.IO) {
                                if (!prepared.isClosed()) closeWorkspace(prepared)
                                unclaimed.getAndSet(null)?.let(store::release)
                            }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val name = error.javaClass.simpleName
                flogError { "Backup failed: destination=$selectedDestination, failureClass=$name" }
                fail(name)
            }
        }
    }

    fun claimDocumentPicker(): String? {
        if (phase != BackupExportPhase.DOCUMENT_PICKER_PENDING) return null
        val name = sourceOrFail(workspace)?.zipFile?.name ?: return null
        phase = BackupExportPhase.AWAITING_DOCUMENT
        return name
    }

    fun onDocumentPickerLaunchFailed(error: Exception) {
        if (phase != BackupExportPhase.AWAITING_DOCUMENT) return
        val name = error.javaClass.simpleName
        flogError { "Backup document picker failed: failureClass=$name" }
        retireWorkspace()
        fail(name)
    }

    fun onDocumentResult(context: Context, uri: Uri?) {
        if (phase != BackupExportPhase.AWAITING_DOCUMENT) return
        if (uri == null) {
            retireWorkspace()
            phase = BackupExportPhase.IDLE
            return
        }
        val source = sourceOrFail(workspace) ?: return
        val appContext = context.applicationContext
        phase = BackupExportPhase.WRITING
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var writeFailure: String? = null
            try {
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.writeFromFile(uri, source.zipFile)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                writeFailure = error.javaClass.simpleName
                flogError { "Failed to save backup: failureClass=${error.javaClass.simpleName}" }
            } finally {
                workspace = null
                withContext(NonCancellable + Dispatchers.IO) { closeWorkspace(source) }
            }
            if (writeFailure == null) {
                phase = BackupExportPhase.SUCCEEDED
            } else {
                fail(writeFailure)
            }
        }
    }

    suspend fun claimShareUri(): Uri? {
        if (phase != BackupExportPhase.SHARE_PENDING) return null
        val share = sourceOrFail(pendingShare) ?: return null
        // A recreated route can retry this if cancellation happens during the IO handoff.
        val uri = withContext(Dispatchers.IO) { share.store.renewPending(share.lease) }
        currentCoroutineContext().ensureActive()
        if (phase != BackupExportPhase.SHARE_PENDING || pendingShare !== share) return null
        phase = BackupExportPhase.SHARING
        return uri
    }

    fun onShareLaunched() {
        if (phase != BackupExportPhase.SHARING) return
        // The launched lease is independent of this route until its fixed expiry.
        pendingShare = null
        phase = BackupExportPhase.IDLE
    }

    fun onShareLaunchFailed(error: Exception) {
        if (phase != BackupExportPhase.SHARING && phase != BackupExportPhase.SHARE_PENDING) return
        val name = error.javaClass.simpleName
        flogError { "Backup failed: destination=${Backup.Destination.SHARE_INTENT}, failureClass=$name" }
        retirePendingShare()
        fail(name)
    }

    fun acknowledgeFailure() {
        if (phase != BackupExportPhase.FAILED) return
        failureClass = null
        phase = BackupExportPhase.IDLE
    }

    fun discard() {
        if (phase.isBusy) return
        retireWorkspace()
        retirePendingShare()
    }

    private fun retireWorkspace() {
        workspace?.requestClose()
        workspace = null
    }

    private fun retirePendingShare() {
        pendingShare?.let { it.store.requestRelease(it.lease) }
        pendingShare = null
    }

    private fun closeWorkspace(source: CacheManager.BackupAndRestoreWorkspace) {
        try {
            source.close()
        } catch (error: Exception) {
            flogError { "Backup workspace cleanup failed: failureClass=${error.javaClass.simpleName}" }
        } finally {
            if (!source.isClosed()) source.requestClose()
        }
    }

    private fun <T : Any> sourceOrFail(source: T?): T? {
        if (source == null) fail("SOURCE_UNAVAILABLE")
        return source
    }

    private fun fail(name: String) {
        failureClass = name
        phase = BackupExportPhase.FAILED
    }

    override fun onCleared() {
        // WRITING's non-cancellable finally owns its source; do not delete it mid-copy.
        if (phase != BackupExportPhase.WRITING) retireWorkspace()
        retirePendingShare()
        super.onCleared()
    }
}
