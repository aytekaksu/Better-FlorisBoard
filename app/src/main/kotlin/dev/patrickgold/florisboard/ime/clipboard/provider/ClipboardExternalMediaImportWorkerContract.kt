/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import dev.patrickgold.florisboard.BuildConfig
import java.io.IOException

/**
 * Small, versioned IPC surface between the app and its disposable import
 * process. Values crossing this boundary are validated again on both sides.
 */
internal object ClipboardExternalMediaImportWorkerContract {
    const val AUTHORITY =
        "${BuildConfig.APPLICATION_ID}.provider.clipboard-import-worker"
    const val PROCESS_SUFFIX = ":clipboard_import"

    const val METHOD_BEGIN = "begin"
    const val METHOD_STAGE = "stage"
    const val METHOD_POLL = "poll"
    const val METHOD_CANCEL = "cancel"

    private const val KEY_PROTOCOL_VERSION = "protocol_version"
    private const val KEY_STATUS = "status"
    private const val KEY_GENERATION = "generation"
    private const val KEY_DEADLINE_ELAPSED_REALTIME_MS = "deadline_elapsed_realtime_ms"
    private const val KEY_SOURCE_URI = "source_uri"
    private const val KEY_DESTINATION = "destination"
    private const val KEY_MINIMUM_BYTES = "minimum_bytes"
    private const val KEY_MAXIMUM_BYTES = "maximum_bytes"
    private const val KEY_BYTE_COUNT = "byte_count"
    private const val KEY_DISPLAY_NAME = "display_name"
    private const val KEY_SOURCE_MIME_TYPE = "source_mime_type"

    private const val PROTOCOL_VERSION = 2
    const val STATUS_ACCEPTED = 1
    const val STATUS_BUSY = 2
    private const val STATUS_SUCCESS = 3
    const val STATUS_REJECTED = 4

    private const val MAX_SOURCE_URI_LENGTH = 8_192
    const val MAX_TIMEOUT_MS = 30_000L
    const val CANCEL_GRACE_MS = 250L
    const val WATCHDOG_GRACE_MS = 1_000L

    private val tokenFormat = Regex(
        "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}",
    )
    private val mimeTypeFormat = Regex("""[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+""")

    private val beginKeys = setOf(KEY_PROTOCOL_VERSION, KEY_DEADLINE_ELAPSED_REALTIME_MS)
    private val generationKeys = setOf(KEY_PROTOCOL_VERSION, KEY_GENERATION)
    private val stageKeys = generationKeys + setOf(
        KEY_SOURCE_URI, KEY_DESTINATION, KEY_MINIMUM_BYTES, KEY_MAXIMUM_BYTES,
    )
    private val statusKeys = setOf(KEY_PROTOCOL_VERSION, KEY_STATUS)
    private val generationResponseKeys = statusKeys + KEY_GENERATION
    private val successRequiredKeys = statusKeys + KEY_BYTE_COUNT
    private val successKeys = successRequiredKeys + setOf(KEY_DISPLAY_NAME, KEY_SOURCE_MIME_TYPE)

    fun beginRequest(deadline: Long): Bundle = versionedBundle(beginKeys.size).apply {
        putLong(KEY_DEADLINE_ELAPSED_REALTIME_MS, deadline)
    }

    fun generationRequest(generation: String): Bundle = versionedBundle(generationKeys.size).apply {
        putString(KEY_GENERATION, generation)
    }

    fun stageRequest(
        generation: String,
        sourceUri: String,
        destination: ParcelFileDescriptor,
        minimumBytes: Long,
        maximumBytes: Long,
    ): Bundle = versionedBundle(stageKeys.size).apply {
        putString(KEY_GENERATION, generation)
        putString(KEY_SOURCE_URI, sourceUri)
        putParcelable(KEY_DESTINATION, destination)
        putLong(KEY_MINIMUM_BYTES, minimumBytes)
        putLong(KEY_MAXIMUM_BYTES, maximumBytes)
    }

    fun readBeginRequest(token: String?, extras: Bundle?): Long? =
        checkedRequest(token, extras, beginKeys)?.getLong(KEY_DEADLINE_ELAPSED_REALTIME_MS, Long.MIN_VALUE)

    fun readGenerationRequest(token: String?, extras: Bundle?): String? =
        checkedRequest(token, extras, generationKeys)?.generation()

    fun readStageRequest(token: String?, extras: Bundle?): StageRequest? {
        val input = checkedRequest(token, extras, stageKeys) ?: return null
        val generation = input.generation() ?: return null
        val rawSource = input.getString(KEY_SOURCE_URI)?.takeIf { it.length <= MAX_SOURCE_URI_LENGTH } ?: return null
        val source = try {
            rawSource.toUri()
        } catch (_: RuntimeException) {
            return null
        }
        if (!admitsExternalSource(source)) return null
        val minimumBytes = input.getLong(KEY_MINIMUM_BYTES, Long.MIN_VALUE)
        val maximumBytes = input.getLong(KEY_MAXIMUM_BYTES, Long.MIN_VALUE)
        if (maximumBytes !in 1..ClipboardFileStorage.MAX_MEDIA_BYTES || minimumBytes !in 0..maximumBytes) return null
        val destination = readDestination(input) ?: return null
        return StageRequest(generation, source, destination, minimumBytes, maximumBytes)
    }

    /** Unpacks the descriptor even on rejected stage requests; the worker owns closing it. */
    fun readDestination(extras: Bundle?): ParcelFileDescriptor? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras?.getParcelable(KEY_DESTINATION, ParcelFileDescriptor::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras?.getParcelable(KEY_DESTINATION)
        }
    } catch (_: RuntimeException) {
        null
    }

    fun statusResponse(status: Int, generation: String? = null): Bundle = versionedBundle(statusKeys.size).apply {
        putInt(KEY_STATUS, status)
        generation?.let { putString(KEY_GENERATION, it) }
    }

    fun successResponse(result: ImportResult): Bundle = statusResponse(STATUS_SUCCESS).apply {
        putLong(KEY_BYTE_COUNT, result.byteCount)
        result.displayName?.let { putString(KEY_DISPLAY_NAME, it) }
        result.sourceMimeType?.let { putString(KEY_SOURCE_MIME_TYPE, it) }
    }

    fun readBeginResponse(bundle: Bundle): BeginResult {
        requireProtocol(bundle)
        val status = bundle.getInt(KEY_STATUS)
        return if (status == STATUS_ACCEPTED) {
            requireExactKeys(bundle, generationResponseKeys)
            BeginResult(generation = bundle.generation() ?: invalidWorkerResponse(), busy = false)
        } else {
            requireExactKeys(bundle, statusKeys)
            BeginResult(generation = null, busy = status == STATUS_BUSY)
        }
    }

    fun readStageResponse(bundle: Bundle, expectedGeneration: String) {
        requireProtocol(bundle)
        requireExactKeys(bundle, generationResponseKeys)
        if (bundle.getInt(KEY_STATUS) != STATUS_ACCEPTED || bundle.getString(KEY_GENERATION) != expectedGeneration) {
            invalidWorkerResponse()
        }
    }

    fun readPollResponse(
        bundle: Bundle,
        expectedGeneration: String,
        minimumBytes: Long,
        maximumBytes: Long,
    ): ImportResult? {
        requireProtocol(bundle)
        return when (bundle.getInt(KEY_STATUS)) {
            STATUS_BUSY -> {
                requireExactKeys(bundle, generationResponseKeys)
                if (bundle.getString(KEY_GENERATION) != expectedGeneration) invalidWorkerResponse()
                null
            }

            STATUS_SUCCESS -> readSuccess(bundle, minimumBytes, maximumBytes)

            else -> {
                requireExactKeys(bundle, statusKeys)
                workerRejectedSource()
            }
        }
    }

    private fun readSuccess(bundle: Bundle, minimumBytes: Long, maximumBytes: Long): ImportResult {
        val keys = bundle.keySet()
        if (!successKeys.containsAll(keys) || !keys.containsAll(successRequiredKeys)) {
            workerRejectedSource()
        }
        val byteCount = bundle.getLong(KEY_BYTE_COUNT, -1L)
        if (byteCount !in minimumBytes..maximumBytes) invalidWorkerResponse()
        return ImportResult(
            byteCount = byteCount,
            displayName = bundle.getString(KEY_DISPLAY_NAME)?.let(::normalizeClipboardMediaDisplayName),
            sourceMimeType = normalizeSourceMimeType(bundle.getString(KEY_SOURCE_MIME_TYPE)),
        )
    }

    private fun versionedBundle(capacity: Int): Bundle = Bundle(capacity).apply {
        putInt(KEY_PROTOCOL_VERSION, PROTOCOL_VERSION)
    }

    private fun Bundle.generation(): String? = getString(KEY_GENERATION)?.takeIf(tokenFormat::matches)

    private fun Bundle.hasProtocol(): Boolean = getInt(KEY_PROTOCOL_VERSION, Int.MIN_VALUE) == PROTOCOL_VERSION

    private fun checkedRequest(token: String?, extras: Bundle?, expected: Set<String>): Bundle? {
        if (extras == null || token == null || !tokenFormat.matches(token)) return null
        val keysMatch = try {
            extras.keySet() == expected
        } catch (_: RuntimeException) {
            false
        }
        return extras.takeIf { keysMatch && it.hasProtocol() }
    }

    private fun requireProtocol(bundle: Bundle) {
        if (!bundle.hasProtocol()) invalidWorkerResponse()
    }

    private fun requireExactKeys(bundle: Bundle, expected: Set<String>) {
        if (bundle.keySet() != expected) invalidWorkerResponse()
    }

    private fun workerRejectedSource(): Nothing = throw IOException("Clipboard import worker rejected the source.")

    private fun invalidWorkerResponse(): Nothing = throw IOException("Clipboard import worker response is invalid.")

    fun normalizeSourceMimeType(value: String?): String? = value?.trim()?.lowercase()?.takeIf {
        it.length <= ClipboardFileStorage.MAX_MEDIA_MIME_TYPE_LENGTH && '*' !in it && mimeTypeFormat.matches(it)
    }

    class BeginResult(val generation: String?, val busy: Boolean)

    data class StageRequest(
        val generation: String,
        val source: Uri,
        val destination: ParcelFileDescriptor,
        val minimumBytes: Long,
        val maximumBytes: Long,
    ) {
        override fun toString() = "StageRequest(<redacted>)"
    }

    class ImportResult(val byteCount: Long, val displayName: String?, val sourceMimeType: String?)

    /**
     * Accepts only an unambiguous external content URI. The caller and remote
     * worker both apply this check so malformed or app-owned authorities never
     * reach a provider.
     */
    fun admitsExternalSource(source: Uri): Boolean {
        val authority = source.authority ?: return false
        val encodedSource = source.toString()
        return encodedSource.length in 1..MAX_SOURCE_URI_LENGTH &&
            source.scheme == ContentResolver.SCHEME_CONTENT &&
            source.isHierarchical &&
            authority.isNotEmpty() &&
            source.encodedAuthority == authority &&
            source.host == authority &&
            source.userInfo == null &&
            source.port == -1 &&
            source.fragment == null &&
            authority != BuildConfig.APPLICATION_ID &&
            !authority.startsWith("${BuildConfig.APPLICATION_ID}.")
    }
}
