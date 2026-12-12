/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider

import android.content.ContentProvider
import android.content.ContentProviderClient
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import dev.patrickgold.florisboard.currentFlorisApplicationProcessName
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardExternalMediaImportWorkerContract as Wire

/**
 * Runs all calls into foreign content providers in a disposable process.
 *
 * The app accesses this provider only through an unstable provider client, so
 * the watchdog can terminate this process without terminating the app process.
 */
internal class ClipboardExternalMediaImportWorkerProvider : ContentProvider() {
    private val activeRequest = AtomicReference<ActiveRequest?>()
    private val hardKillExecutor = Executors.newSingleThreadScheduledExecutor { task ->
        clipboardImportThread(task, "clipboard-import-watchdog")
    }
    private val cancellationExecutor = Executors.newSingleThreadExecutor { task ->
        clipboardImportThread(task, "clipboard-import-cancel")
    }
    private val stageExecutor = Executors.newSingleThreadExecutor { task ->
        clipboardImportThread(task, "clipboard-import-stage")
    }

    @Volatile
    private var isExpectedProcess = false

    override fun onCreate(): Boolean {
        val providerContext = context ?: return false
        val expectedProcessName = providerContext.packageName + Wire.PROCESS_SUFFIX
        isExpectedProcess = currentFlorisApplicationProcessName(providerContext) == expectedProcessName
        return isExpectedProcess
    }

    override fun call(
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle {
        enforcePrivateRemoteCaller()
        return try {
            when (method) {
                Wire.METHOD_BEGIN -> begin(arg, extras)
                Wire.METHOD_STAGE -> stage(arg, extras)
                Wire.METHOD_POLL -> poll(arg, extras)
                Wire.METHOD_CANCEL -> cancel(arg, extras)
                else -> rejected()
            }
        } catch (_: RuntimeException) {
            rejected()
        }
    }

    private fun begin(
        token: String?,
        extras: Bundle?,
    ): Bundle {
        val deadline = Wire.readBeginRequest(token, extras) ?: return rejected()
        val now = SystemClock.elapsedRealtime()
        val remainingMs = deadline - now
        if (remainingMs !in 1..Wire.MAX_TIMEOUT_MS) {
            return rejected()
        }
        val request = ActiveRequest(
            token = requireNotNull(token),
            generation = UUID.randomUUID().toString(),
            deadlineElapsedRealtimeMs = deadline,
        )
        if (!activeRequest.compareAndSet(null, request)) {
            return Wire.statusResponse(Wire.STATUS_BUSY)
        }
        return try {
            request.watchdog = hardKillExecutor.schedule(
                {
                    if (claimTermination(request)) {
                        Process.killProcess(Process.myPid())
                    }
                },
                remainingMs + Wire.WATCHDOG_GRACE_MS,
                TimeUnit.MILLISECONDS,
            )
            Wire.statusResponse(Wire.STATUS_ACCEPTED, request.generation)
        } catch (_: RuntimeException) {
            activeRequest.compareAndSet(request, null)
            rejected()
        }
    }

    private fun claimTermination(request: ActiveRequest): Boolean {
        if (activeRequest.get() !== request) return false
        while (true) {
            val phase = request.phase.get()
            if (phase == RequestPhase.CANCELLING || phase == RequestPhase.FINISHED) {
                return false
            }
            if (request.phase.compareAndSet(phase, RequestPhase.CANCELLING)) {
                return true
            }
        }
    }

    private fun stage(
        token: String?,
        extras: Bundle?,
    ): Bundle {
        val input = Wire.readStageRequest(token, extras) ?: run {
            Wire.readDestination(extras)?.closeQuietly()
            return rejected()
        }
        val request = activeRequest.get()
        if (request == null || request.token != token || request.generation != input.generation ||
            !request.phase.compareAndSet(RequestPhase.RESERVED, RequestPhase.STAGING)
        ) {
            input.destination.closeQuietly()
            return rejected()
        }
        val ownedDestination = try {
            ParcelFileDescriptor.dup(input.destination.fileDescriptor)
        } catch (_: Exception) {
            input.destination.closeQuietly()
            finishRejectedStart(request)
            return rejected()
        }
        input.destination.closeQuietly()
        val ownedInput = input.copy(destination = ownedDestination)
        return try {
            requireRegularEmptyFile(ownedDestination)
            stageExecutor.execute {
                completeStage(request, ownedInput)
            }
            Wire.statusResponse(Wire.STATUS_ACCEPTED, request.generation)
        } catch (_: Exception) {
            ownedDestination.closeQuietly()
            finishRejectedStart(request)
            rejected()
        }
    }

    private fun completeStage(
        request: ActiveRequest,
        input: Wire.StageRequest,
    ) {
        val completion = try {
            request.cancellationSignal.throwIfCanceled()
            copyForeignMedia(request, input)
        } catch (_: Exception) {
            null
        } finally {
            input.destination.closeQuietly()
        }
        request.completion.set(completion)
        request.phase.compareAndSet(RequestPhase.STAGING, RequestPhase.COMPLETED)
    }

    private fun matchingRequest(token: String?, extras: Bundle?): ActiveRequest? {
        val generation = Wire.readGenerationRequest(token, extras) ?: return null
        return activeRequest.get()?.takeIf { it.token == token && it.generation == generation }
    }

    private fun poll(
        token: String?,
        extras: Bundle?,
    ): Bundle {
        val request = matchingRequest(token, extras) ?: return rejected()
        return when (request.phase.get()) {
            RequestPhase.STAGING -> Wire.statusResponse(Wire.STATUS_BUSY, request.generation)
            RequestPhase.COMPLETED -> consumeCompletion(request)
            RequestPhase.RESERVED,
            RequestPhase.CANCELLING,
            RequestPhase.FINISHED,
            -> rejected()
        }
    }

    private fun consumeCompletion(request: ActiveRequest): Bundle {
        if (!request.phase.compareAndSet(RequestPhase.COMPLETED, RequestPhase.FINISHED)) {
            return rejected()
        }
        activeRequest.compareAndSet(request, null)
        request.watchdog?.cancel(false)
        val result = request.completion.getAndSet(null) ?: return rejected()
        return Wire.successResponse(result)
    }

    private fun finishRejectedStart(request: ActiveRequest) {
        request.phase.set(RequestPhase.FINISHED)
        activeRequest.compareAndSet(request, null)
        request.watchdog?.cancel(false)
    }

    // Provider metadata is optional, but cancellation and timeouts must still stop the copy.
    private inline fun <T> optionalMetadata(request: ActiveRequest, read: () -> T): T? = try {
        read()
    } catch (_: Exception) {
        ensureActive(request)
        null
    }

    private fun copyForeignMedia(
        request: ActiveRequest,
        input: Wire.StageRequest,
    ): Wire.ImportResult {
        ensureActive(request)
        requireRegularEmptyFile(input.destination)
        val client = context?.contentResolver?.acquireUnstableContentProviderClient(input.source)
            ?: throw IOException("Clipboard media is unavailable.")
        return client.use {
            val sourceMimeType = Wire.normalizeSourceMimeType(
                optionalMetadata(request) { client.getType(input.source) },
            )
            val displayName = queryDisplayName(client, request, input.source)
            ensureActive(request)
            val descriptor = client.openAssetFile(
                input.source,
                "r",
                request.cancellationSignal,
            ) ?: throw IOException("Clipboard media is unavailable.")
            val byteCount = descriptor.use { source ->
                source.createInputStream().use { sourceStream ->
                    ParcelFileDescriptor.AutoCloseOutputStream(input.destination).use { output ->
                        output.channel.truncate(0L).position(0L)
                        val buffer = ByteArray(BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            ensureActive(request)
                            val read = sourceStream.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            if (read.toLong() > input.maximumBytes - total) {
                                throw IOException("Clipboard media is too large.")
                            }
                            output.write(buffer, 0, read)
                            total += read
                        }
                        ensureActive(request)
                        output.channel.force(true)
                        total
                    }
                }
            }
            if (byteCount < input.minimumBytes) {
                throw IOException("Clipboard media is empty.")
            }
            Wire.ImportResult(
                byteCount = byteCount,
                displayName = displayName,
                sourceMimeType = sourceMimeType,
            )
        }
    }

    private fun cancel(
        token: String?,
        extras: Bundle?,
    ): Bundle {
        val request = matchingRequest(token, extras) ?: return rejected()
        if (!claimTermination(request)) return rejected()
        if (request.killScheduled.compareAndSet(false, true)) {
            try {
                cancellationExecutor.execute {
                    try {
                        request.cancellationSignal.cancel()
                    } catch (_: Exception) {
                        // The independent hard kill remains mandatory.
                    }
                }
            } catch (_: RuntimeException) {
                // The independent hard kill remains mandatory.
            }
            try {
                hardKillExecutor.schedule(
                    { Process.killProcess(Process.myPid()) },
                    Wire.CANCEL_GRACE_MS,
                    TimeUnit.MILLISECONDS,
                )
            } catch (_: RuntimeException) {
                Process.killProcess(Process.myPid())
            }
        }
        return Wire.statusResponse(Wire.STATUS_ACCEPTED, request.generation)
    }

    private fun queryDisplayName(
        client: ContentProviderClient,
        request: ActiveRequest,
        source: Uri,
    ): String? {
        val cursor = optionalMetadata(request) {
            client.query(
                source,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
                request.cancellationSignal,
            )
        } ?: return null
        return cursor.use {
            optionalMetadata(request) {
                ensureActive(request)
                if (!it.moveToFirst()) return null
                val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column < 0 || it.isNull(column)) return null
                normalizeClipboardMediaDisplayName(it.getString(column))
            }
        }
    }

    private fun ensureActive(request: ActiveRequest) {
        if (activeRequest.get() !== request ||
            request.phase.get() != RequestPhase.STAGING ||
            request.cancellationSignal.isCanceled ||
            SystemClock.elapsedRealtime() >= request.deadlineElapsedRealtimeMs ||
            Thread.currentThread().isInterrupted
        ) {
            throw IOException("Clipboard import was abandoned.")
        }
    }

    private fun requireRegularEmptyFile(destination: ParcelFileDescriptor) {
        val stat = Os.fstat(destination.fileDescriptor)
        if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_size != 0L) {
            throw IOException("Clipboard import destination is unavailable.")
        }
    }

    private fun enforcePrivateRemoteCaller() {
        if (!isExpectedProcess ||
            Binder.getCallingUid() != Process.myUid() ||
            Binder.getCallingPid() == Process.myPid()
        ) {
            throw SecurityException("Clipboard import worker access denied.")
        }
    }

    private fun rejected(): Bundle = Wire.statusResponse(Wire.STATUS_REJECTED)

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = throw UnsupportedOperationException("Clipboard import queries are unsupported.")

    override fun getType(uri: Uri): String? =
        throw UnsupportedOperationException("Clipboard import types are unsupported.")

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = throw UnsupportedOperationException("Clipboard import inserts are unsupported.")

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Clipboard import deletes are unsupported.")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Clipboard import updates are unsupported.")

    private class ActiveRequest(
        val token: String,
        val generation: String,
        val deadlineElapsedRealtimeMs: Long,
        val cancellationSignal: CancellationSignal = CancellationSignal(),
        val phase: AtomicReference<RequestPhase> =
            AtomicReference(RequestPhase.RESERVED),
        // Read only after COMPLETED. A null result then means staging failed.
        val completion: AtomicReference<Wire.ImportResult?> = AtomicReference(),
        val killScheduled: AtomicBoolean = AtomicBoolean(false),
    ) {
        @Volatile
        var watchdog: ScheduledFuture<*>? = null
    }

    private enum class RequestPhase {
        RESERVED,
        STAGING,
        COMPLETED,
        CANCELLING,
        FINISHED,
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024
    }
}

private fun ParcelFileDescriptor.closeQuietly() {
    try {
        close()
    } catch (_: Exception) {
        // Process death is the final descriptor cleanup boundary.
    }
}
