/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider

import android.content.ContentProvider
import android.content.ContentProviderClient
import android.content.ContentResolver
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
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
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
        Thread(task, "clipboard-import-watchdog").apply {
            isDaemon = true
        }
    }
    private val cancellationExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "clipboard-import-cancel").apply {
            isDaemon = true
        }
    }
    private val stageExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "clipboard-import-stage").apply {
            isDaemon = true
        }
    }
    private val random = SecureRandom()

    @Volatile
    private var isExpectedProcess = false

    override fun onCreate(): Boolean {
        val providerContext = context ?: return false
        val expectedProcessName =
            providerContext.packageName +
            Wire.PROCESS_SUFFIX
        isExpectedProcess =
            currentFlorisApplicationProcessName(providerContext) == expectedProcessName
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
            generation = freshGeneration(),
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
            ?.takeIf { it.token == token && it.generation == input.generation }
            ?: run {
                input.destination.closeQuietly()
                return rejected()
            }
        if (!request.phase.compareAndSet(RequestPhase.RESERVED, RequestPhase.STAGING)) {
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
        } catch (_: RejectedExecutionException) {
            ownedDestination.closeQuietly()
            finishRejectedStart(request)
            rejected()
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
            StageCompletion.Success(copyForeignMedia(request, input))
        } catch (_: Exception) {
            StageCompletion.Failure
        } finally {
            input.destination.closeQuietly()
        }
        request.completion.set(completion)
        request.phase.compareAndSet(RequestPhase.STAGING, RequestPhase.COMPLETED)
    }

    private fun poll(
        token: String?,
        extras: Bundle?,
    ): Bundle {
        val generation = Wire.readGenerationRequest(token, extras) ?: return rejected()
        val request = activeRequest.get()
            ?.takeIf { it.token == token && it.generation == generation }
            ?: return rejected()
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
        return when (val completion = request.completion.getAndSet(null)) {
            is StageCompletion.Success -> Wire.successResponse(completion.result)
            StageCompletion.Failure,
            null,
            -> rejected()
        }
    }

    private fun finishRejectedStart(request: ActiveRequest) {
        request.phase.set(RequestPhase.FINISHED)
        activeRequest.compareAndSet(request, null)
        request.watchdog?.cancel(false)
    }

    private fun acquireSourceClient(
        resolver: ContentResolver,
        source: Uri,
    ): ContentProviderClient {
        return resolver.acquireUnstableContentProviderClient(source)
            ?: throw IOException("Clipboard media is unavailable.")
    }

    private fun sourceMimeType(
        client: ContentProviderClient,
        request: ActiveRequest,
        source: Uri,
    ): String? {
        val mimeType = try {
            client.getType(source)
        } catch (_: Exception) {
            ensureActive(request)
            null
        }
        return Wire.normalizeSourceMimeType(mimeType)
    }

    private fun copyForeignMedia(
        request: ActiveRequest,
        input: Wire.StageRequest,
    ): Wire.ImportResult {
        ensureActive(request)
        requireRegularEmptyFile(input.destination)
        val providerContext = context
            ?: throw IOException("Clipboard import worker is unavailable.")
        val client = acquireSourceClient(providerContext.contentResolver, input.source)
        return try {
            val sourceMimeType = sourceMimeType(client, request, input.source)
            val displayName = queryDisplayName(client, request, input.source)
            ensureActive(request)
            val descriptor = client.openAssetFile(
                input.source,
                "r",
                request.cancellationSignal,
            ) ?: throw IOException("Clipboard media is unavailable.")
            val byteCount = descriptor.use { source ->
                source.createInputStream().use { sourceStream ->
                    ParcelFileDescriptor.AutoCloseOutputStream(input.destination).channel.use {
                            output ->
                        output.truncate(0L)
                        output.position(0L)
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
                            writeFully(output, ByteBuffer.wrap(buffer, 0, read))
                            total += read
                        }
                        ensureActive(request)
                        output.force(true)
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
        } finally {
            client.close()
        }
    }

    private fun cancel(
        token: String?,
        extras: Bundle?,
    ): Bundle {
        val generation = Wire.readGenerationRequest(token, extras) ?: return rejected()
        val request = activeRequest.get()
            ?.takeIf { it.token == token && it.generation == generation }
            ?: return rejected()
        while (true) {
            val phase = request.phase.get()
            if (phase == RequestPhase.CANCELLING || phase == RequestPhase.FINISHED) {
                return rejected()
            }
            if (request.phase.compareAndSet(phase, RequestPhase.CANCELLING)) break
        }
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
        val cursor = try {
            client.query(
                source,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
                request.cancellationSignal,
            )
        } catch (_: Exception) {
            ensureActive(request)
            return null
        } ?: return null
        return cursor.use {
            try {
                ensureActive(request)
                if (!it.moveToFirst()) return null
                val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column < 0 || it.isNull(column)) return null
                normalizeClipboardMediaDisplayName(it.getString(column))
            } catch (_: Exception) {
                ensureActive(request)
                null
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

    private fun writeFully(
        channel: FileChannel,
        buffer: ByteBuffer,
    ) {
        while (buffer.hasRemaining()) {
            if (channel.write(buffer) <= 0) {
                throw IOException("Clipboard media staging failed.")
            }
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

    private fun freshGeneration(): String = UUID(random.nextLong(), random.nextLong()).let { uuid ->
        val value = uuid.toString().toCharArray()
        value[14] = '4'
        value[19] = "89ab"[random.nextInt(4)]
        String(value)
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
        val completion: AtomicReference<StageCompletion?> = AtomicReference(),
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

    private sealed class StageCompletion {
        data class Success(val result: Wire.ImportResult) : StageCompletion()

        data object Failure : StageCompletion()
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
