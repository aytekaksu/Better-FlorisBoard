/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings.advanced

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import dev.patrickgold.florisboard.lib.io.ReadOnlyFileProvider

/** Exact-URI, read-only access to active backup share leases. */
class BackupShareLeaseProvider : ReadOnlyFileProvider("Backup share is unavailable.") {
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        if (selection != null || selectionArgs != null || sortOrder != null) return null
        val columns = projection?.let { requested ->
            if (requested.size > DEFAULT_PROJECTION.size || requested.any { it !in ALLOWED_COLUMNS }) return null
            Array(requested.size) { index -> requested[index] }
        } ?: DEFAULT_PROJECTION
        if (!isReadAuthorized(uri)) return null
        val resolved = resolve(uri) ?: return null
        return MatrixCursor(columns, 1).apply {
            addRow(columns.map { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> resolved.displayName
                    OpenableColumns.SIZE -> resolved.size
                    else -> null
                }
            })
        }
    }

    override fun getType(uri: Uri): String? {
        // Before Android 14, a cold MIME query may be proxied without the caller UID.
        // A constant supports typed-open recipients without revealing lease existence.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return MIME_TYPE
        return if (isReadAuthorized(uri) && resolve(uri) != null) MIME_TYPE else null
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r" || !isReadAuthorized(uri)) throw unavailable()
        val resolved = resolve(uri) ?: throw unavailable()
        return openNoFollow(resolved.path.toString(), expectedSize = resolved.size)
    }

    private fun resolve(uri: Uri): BackupShareLeaseStore.Resolved? {
        val providerContext = context ?: return null
        return try {
            BackupShareLeaseStore(providerContext).resolve(uri)
        } catch (_: Exception) {
            null
        }
    }

    private fun isReadAuthorized(uri: Uri): Boolean = try {
        hasReadGrant(uri)
    } catch (_: RuntimeException) {
        false
    }

    companion object {
        private const val MIME_TYPE = "application/zip"
        private val DEFAULT_PROJECTION = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        private val ALLOWED_COLUMNS = DEFAULT_PROJECTION.toSet()
    }
}
