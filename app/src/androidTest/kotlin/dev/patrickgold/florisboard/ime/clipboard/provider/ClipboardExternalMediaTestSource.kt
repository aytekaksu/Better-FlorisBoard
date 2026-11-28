/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardExternalMediaTestControlProvider as Control

/**
 * Controls the external-UID Java provider through Binder. No provider state is
 * shared with the instrumentation classloader.
 */
internal object ClipboardExternalMediaTestSource {
    const val AUTHORITY = "dev.patrickgold.florisboard.test.clipboard-source"
    const val CONTROL_AUTHORITY = "dev.patrickgold.florisboard.test.clipboard-control"

    val healthyUri: Uri
        get() = sourceUri("healthy")
    val zipUri: Uri
        get() = sourceUri("zip")
    val emptyUri: Uri
        get() = sourceUri("empty")
    val svgUri: Uri
        get() = sourceUri("svg")
    val orientedJpegUri: Uri
        get() = sourceUri("oriented-jpeg")
    val blockingUri: Uri
        get() = sourceUri("blocking")
    val delayedUri: Uri
        get() = sourceUri("delayed")
    val cancellationAwareUri: Uri
        get() = sourceUri("cancellation-aware")
    val prefixThenBlockUri: Uri
        get() = sourceUri("prefix-then-block")
    val blockingMimeTypeUri: Uri
        get() = sourceUri("blocking-mime-type")
    val blockingDisplayNameUri: Uri
        get() = sourceUri("blocking-display-name")
    val cancellationAwareDisplayNameUri: Uri
        get() = sourceUri("cancellation-aware-display-name")

    val svgBytes: ByteArray =
        """<svg xmlns="http://www.w3.org/2000/svg" width="2" height="2"><rect width="2" height="2"/></svg>"""
            .encodeToByteArray()
    val orientedJpegBytes: ByteArray
        get() = ClipboardExternalMediaTestProvider.orientedJpegBytes()

    fun reset() {
        val nextGeneration = call(Control.METHOD_RESET).getLong(Control.KEY_FIXTURE_GENERATION)
        check(nextGeneration > 0L) { "Clipboard test generation was unavailable." }
        fixtureGeneration = nextGeneration
    }

    fun grantReadAccess(vararg requestedUris: Uri) {
        urisOrAll(requestedUris).forEach { uri ->
            call(Control.METHOD_GRANT, uri.toString())
        }
    }

    fun revokeReadAccess(vararg requestedUris: Uri) {
        urisOrAll(requestedUris).forEach { uri ->
            call(Control.METHOD_REVOKE, uri.toString())
        }
    }

    fun awaitBlockingOpen(timeoutMs: Long): Boolean = awaitStatus(timeoutMs, KEY_BLOCKING_ENTERED)

    fun awaitPrefixWritten(timeoutMs: Long): Boolean = awaitStatus(timeoutMs, KEY_PREFIX_WRITTEN)

    fun awaitPrefixCompleted(timeoutMs: Long): Boolean = awaitStatus(timeoutMs, KEY_PREFIX_COMPLETED)

    fun delayedOpenIsActive(): Boolean = status().getBoolean(KEY_DELAYED_ACTIVE)

    fun awaitCancellation(timeoutMs: Long): Boolean = awaitStatus(timeoutMs, KEY_CANCELLATION_OBSERVED)

    fun releaseBlockingOpen() {
        call(Control.METHOD_RELEASE)
    }

    fun openCount(): Int = status().getInt(KEY_OPEN_COUNT)

    fun mimeTypeQueryCount(): Int = status().getInt(KEY_MIME_TYPE_QUERY_COUNT)

    fun displayNameQueryCount(): Int = status().getInt(KEY_DISPLAY_NAME_QUERY_COUNT)

    fun callerProcesses(): CallerProcesses {
        val status = status()
        return CallerProcesses(
            blockingPid = status.getInt(KEY_BLOCKING_CALLER_PID, -1),
            blockingUid = status.getInt(KEY_BLOCKING_CALLER_UID, -1),
            healthyPid = status.getInt(KEY_HEALTHY_CALLER_PID, -1),
            healthyUid = status.getInt(KEY_HEALTHY_CALLER_UID, -1),
        )
    }

    fun externalProcessCanAcquireImportWorker(): Boolean = call(Control.METHOD_PROBE_TARGET_IMPORT_WORKER)
        .getBoolean(Control.KEY_IMPORT_WORKER_ACQUIRED)

    fun probeTargetMedia(uri: Uri): TargetMediaProbe {
        val result = call(Control.METHOD_PROBE_TARGET_MEDIA, uri.toString())
        return TargetMediaProbe(
            queryVisible = result.getBoolean(Control.KEY_QUERY_VISIBLE),
            typeVisible = result.getBoolean(Control.KEY_TYPE_VISIBLE),
            streamTypesVisible = result.getBoolean(Control.KEY_STREAM_TYPES_VISIBLE),
            openVisible = result.getBoolean(Control.KEY_OPEN_VISIBLE),
            typedOpenVisible = result.getBoolean(Control.KEY_TYPED_OPEN_VISIBLE),
            typedOpenReadable = result.getBoolean(Control.KEY_TYPED_OPEN_READABLE),
            typedMismatchRejected = result.getBoolean(Control.KEY_TYPED_MISMATCH_REJECTED),
            typedOptionsRejected = result.getBoolean(Control.KEY_TYPED_OPTIONS_REJECTED),
            typedCancellationObserved = result.getBoolean(Control.KEY_TYPED_CANCELLATION_OBSERVED),
        )
    }

    fun probeColdTargetTypeBeforeGrant(uri: Uri): String? = probeColdTargetType(COLD_TYPE_BEFORE_URI, uri)

    fun probeColdTargetTypeWhileGranted(uri: Uri): String? = probeColdTargetType(COLD_TYPE_GRANTED_URI, uri)

    fun probeColdTargetTypeAfterRevoke(uri: Uri): String? = probeColdTargetType(COLD_TYPE_REVOKED_URI, uri)

    private fun awaitStatus(timeoutMs: Long, key: String): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        do {
            if (status().getBoolean(key)) return true
            if (SystemClock.elapsedRealtime() >= deadline) return false
            Thread.sleep(POLL_MS)
        } while (true)
    }

    private fun status(): Bundle = call(Control.METHOD_STATUS)

    private fun call(method: String, arg: String? = null): Bundle = call(CONTROL_URI, method, arg)

    private fun call(controlUri: Uri, method: String, arg: String? = null): Bundle {
        val resolver = InstrumentationRegistry.getInstrumentation().context.contentResolver
        return checkNotNull(resolver.call(controlUri, method, arg, null)) {
            "Clipboard test provider control was unavailable."
        }
    }

    private fun probeColdTargetType(controlUri: Uri, uri: Uri): String? =
        call(controlUri, Control.METHOD_PROBE_COLD_TARGET_TYPE, uri.toString())
            .getString(Control.KEY_COLD_TYPE_VALUE)

    private fun urisOrAll(requestedUris: Array<out Uri>): Collection<Uri> = if (requestedUris.isEmpty()) {
        sourceUris()
    } else {
        requestedUris.asList().also { uris ->
            val currentUris = sourceUris()
            require(uris.all(currentUris::contains)) {
                "Only fixture-owned URIs may be granted."
            }
        }
    }

    private fun sourceUri(path: String): Uri {
        val generation = fixtureGeneration
        check(generation > 0L) { "Reset the clipboard test source before using it." }
        return Uri.Builder()
            .scheme("content")
            .authority(AUTHORITY)
            .appendPath(path)
            .appendQueryParameter(Control.GENERATION_PARAMETER, generation.toString())
            .build()
    }

    private fun sourceUris(): List<Uri> = listOf(
        healthyUri,
        zipUri,
        emptyUri,
        svgUri,
        orientedJpegUri,
        blockingUri,
        delayedUri,
        cancellationAwareUri,
        prefixThenBlockUri,
        blockingMimeTypeUri,
        blockingDisplayNameUri,
        cancellationAwareDisplayNameUri,
    )

    private const val KEY_BLOCKING_ENTERED = "blocking_entered"
    private const val KEY_PREFIX_WRITTEN = "prefix_written"
    private const val KEY_PREFIX_COMPLETED = "prefix_completed"
    private const val KEY_DELAYED_ACTIVE = "delayed_active"
    private const val KEY_CANCELLATION_OBSERVED = "cancellation_observed"
    private const val KEY_OPEN_COUNT = "open_count"
    private const val KEY_MIME_TYPE_QUERY_COUNT = "mime_type_query_count"
    private const val KEY_DISPLAY_NAME_QUERY_COUNT = "display_name_query_count"
    private const val KEY_BLOCKING_CALLER_PID = "blocking_caller_pid"
    private const val KEY_BLOCKING_CALLER_UID = "blocking_caller_uid"
    private const val KEY_HEALTHY_CALLER_PID = "healthy_caller_pid"
    private const val KEY_HEALTHY_CALLER_UID = "healthy_caller_uid"
    private const val POLL_MS = 10L
    private val CONTROL_URI = Uri.parse("content://$CONTROL_AUTHORITY")
    private val COLD_TYPE_BEFORE_URI =
        Uri.parse("content://dev.patrickgold.florisboard.test.clipboard-type-before")
    private val COLD_TYPE_GRANTED_URI =
        Uri.parse("content://dev.patrickgold.florisboard.test.clipboard-type-granted")
    private val COLD_TYPE_REVOKED_URI =
        Uri.parse("content://dev.patrickgold.florisboard.test.clipboard-type-revoked")

    @Volatile
    private var fixtureGeneration = 0L
}

internal data class CallerProcesses(
    val blockingPid: Int,
    val blockingUid: Int,
    val healthyPid: Int,
    val healthyUid: Int,
)

internal data class TargetMediaProbe(
    val queryVisible: Boolean,
    val typeVisible: Boolean,
    val streamTypesVisible: Boolean,
    val openVisible: Boolean,
    val typedOpenVisible: Boolean,
    val typedOpenReadable: Boolean,
    val typedMismatchRejected: Boolean,
    val typedOptionsRejected: Boolean,
    val typedCancellationObserved: Boolean,
) {
    val nothingVisible: Boolean
        get() =
            !queryVisible &&
                !typeVisible &&
                !streamTypesVisible &&
                !openVisible &&
                !typedOpenVisible &&
                !typedOpenReadable
}
