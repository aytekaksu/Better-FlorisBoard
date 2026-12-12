/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard

import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardShareOperationToken
import java.security.MessageDigest

/**
 * Binds one opaque durable token to the share request which created it.
 *
 * Only the digest enters saved state. Provider URIs can contain private
 * identifiers, so neither the request nor its digest is exposed by toString.
 */
internal class ClipboardShareOperation private constructor(
    val token: ClipboardShareOperationToken,
    val requestFingerprint: ClipboardShareRequestFingerprint,
    val isRestored: Boolean,
) {
    fun matches(sourceUri: String, declaredMimeType: String?): Boolean =
        requestFingerprint == clipboardShareRequestFingerprint(sourceUri, declaredMimeType)

    override fun toString(): String =
        "ClipboardShareOperation(token=<redacted>, request=<redacted>)"

    companion object {
        fun resolve(
            sourceUri: String,
            declaredMimeType: String?,
            restoredToken: String? = null,
            restoredRequestFingerprint: String? = null,
        ): ClipboardShareOperation? {
            val fingerprint = clipboardShareRequestFingerprint(sourceUri, declaredMimeType) ?: return null
            val restoring = restoredToken != null || restoredRequestFingerprint != null
            val token = if (restoring) {
                if (ClipboardShareRequestFingerprint.parse(restoredRequestFingerprint) != fingerprint) return null
                ClipboardShareOperationToken.parse(restoredToken) ?: return null
            } else {
                ClipboardShareOperationToken.create()
            }
            return ClipboardShareOperation(token, fingerprint, isRestored = restoring)
        }
    }
}

@JvmInline
internal value class ClipboardShareRequestFingerprint private constructor(
    val value: String,
) {
    override fun toString(): String = "ClipboardShareRequestFingerprint(<redacted>)"

    companion object {
        private val FORMAT = Regex("""[0-9a-f]{64}""")

        fun parse(value: String?): ClipboardShareRequestFingerprint? =
            value?.takeIf(FORMAT::matches)?.let(::ClipboardShareRequestFingerprint)

        internal fun create(value: String): ClipboardShareRequestFingerprint =
            requireNotNull(parse(value))
    }
}

internal fun clipboardShareRequestFingerprint(
    sourceUri: String,
    declaredMimeType: String?,
): ClipboardShareRequestFingerprint? {
    if (sourceUri.length !in 1..MAX_SHARE_SOURCE_URI_LENGTH ||
        declaredMimeType != null &&
        declaredMimeType.length > MAX_SHARE_MIME_TYPE_LENGTH
    ) {
        return null
    }
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(declaredMimeType.orEmpty().toByteArray(Charsets.UTF_8))
    digest.update(0.toByte())
    digest.update(sourceUri.toByteArray(Charsets.UTF_8))
    return ClipboardShareRequestFingerprint.create(digest.digest().toHexString())
}

private const val MAX_SHARE_SOURCE_URI_LENGTH = 32 * 1024
