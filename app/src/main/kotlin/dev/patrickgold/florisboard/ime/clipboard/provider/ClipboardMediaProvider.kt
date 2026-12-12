/*
 * Copyright (C) 2022-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.BaseColumns
import android.provider.MediaStore
import android.provider.OpenableColumns
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.lib.io.ReadOnlyFileProvider
import java.io.FileNotFoundException

private val CLIPBOARD_MEDIA_COLUMNS = listOf(
    BaseColumns._ID,
    OpenableColumns.DISPLAY_NAME,
    OpenableColumns.SIZE,
    MediaStore.Images.Media.ORIENTATION,
)

internal fun clipboardMediaProjectionIsAllowed(
    projection: Array<out String>?,
): Boolean = projection == null ||
    (projection.size <= CLIPBOARD_MEDIA_COLUMNS.size && projection.all { it in CLIPBOARD_MEDIA_COLUMNS })

internal fun clipboardMediaStreamTypeFilterIsAllowed(filter: String): Boolean =
    filter.length <= ClipboardFileStorage.MAX_MEDIA_MIME_TYPE_LENGTH

/**
 * Shared exact-URI, read-only surface for clipboard media providers.
 */
abstract class ExactClipboardMediaProvider : ReadOnlyFileProvider("Clipboard media is unavailable.") {
    protected abstract val mediaAuthority: String
    protected abstract val currentSystemRootsOnly: Boolean

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val ownedUri = OwnedClipboardMediaUri.parseProviderUri(uri, mediaAuthority) ?: return null
        if (!clipboardMediaProjectionIsAllowed(projection)) return null
        if (!isReadAuthorized(uri)) return null
        val requested = projection?.let { source ->
            Array(source.size) { index -> source[index] }
        } ?: CLIPBOARD_MEDIA_COLUMNS.toTypedArray()
        val info = resolveFileInfo(ownedUri) ?: return null
        return MatrixCursor(requested, 1).apply {
            addRow(
                requested.map { column ->
                    when (column) {
                        BaseColumns._ID -> info.id
                        OpenableColumns.DISPLAY_NAME -> info.displayName
                        OpenableColumns.SIZE -> info.size
                        MediaStore.Images.Media.ORIENTATION -> info.orientation
                        else -> null
                    }
                },
            )
        }
    }

    private fun authorizedMedia(uri: Uri): OwnedClipboardMediaUri? =
        OwnedClipboardMediaUri.parseProviderUri(uri, mediaAuthority)?.takeIf { isReadAuthorized(uri) }

    override fun getType(uri: Uri): String? {
        val ownedUri = authorizedMedia(uri) ?: return null
        val prefix = when (ownedUri.type) {
            ItemType.IMAGE -> "image/"
            ItemType.VIDEO -> "video/"
            ItemType.TEXT -> return null
        }
        return resolveFileInfo(ownedUri)
            ?.mimeTypes
            ?.firstOrNull { it.startsWith(prefix, ignoreCase = true) }
            ?.lowercase()
    }

    override fun getStreamTypes(uri: Uri, mimeTypeFilter: String): Array<String>? {
        if (!clipboardMediaStreamTypeFilterIsAllowed(mimeTypeFilter)) return null
        val ownedUri = authorizedMedia(uri) ?: return null
        val matching = try {
            resolveFileInfo(ownedUri)
                ?.mimeTypes
                ?.filter { ClipDescription.compareMimeTypes(it, mimeTypeFilter) }
                .orEmpty()
        } catch (_: RuntimeException) {
            return null
        }
        return matching.takeIf(List<String>::isNotEmpty)?.toTypedArray()
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Clipboard media is read-only.")
        val ownedUri = authorizedMedia(uri) ?: throw unavailable()
        val file = try {
            if (currentSystemRootsOnly) {
                ClipboardFileStorage.ownedCurrentSystemRootFile(providerContext(), ownedUri)
            } else {
                ClipboardFileStorage.ownedFile(providerContext(), ownedUri)
            }
        } catch (_: ClipboardMediaStorageException) {
            null
        } ?: throw unavailable()
        return openNoFollow(file.path)
    }

    override fun openTypedAssetFile(
        uri: Uri,
        mimeTypeFilter: String,
        opts: Bundle?,
    ): AssetFileDescriptor = openTypedAssetFile(uri, mimeTypeFilter, opts, null)

    override fun openTypedAssetFile(
        uri: Uri,
        mimeTypeFilter: String,
        opts: Bundle?,
        signal: CancellationSignal?,
    ): AssetFileDescriptor {
        signal?.throwIfCanceled()
        if (opts?.isEmpty == false ||
            getStreamTypes(uri, mimeTypeFilter).isNullOrEmpty()
        ) {
            throw unavailable()
        }
        signal?.throwIfCanceled()
        val descriptor = openFile(uri, "r")
        return try {
            signal?.throwIfCanceled()
            AssetFileDescriptor(
                descriptor,
                0L,
                AssetFileDescriptor.UNKNOWN_LENGTH,
            )
        } catch (error: Exception) {
            runCatching { descriptor.close() }
            throw error
        }
    }

    protected abstract fun isReadAuthorized(providerUri: Uri): Boolean

    private fun providerContext() = context ?: throw IllegalStateException("Clipboard media provider is unavailable.")

    private fun resolveFileInfo(ownedUri: OwnedClipboardMediaUri): ClipboardFileInfo? {
        return try {
            if (currentSystemRootsOnly) {
                ClipboardFileStorage.currentSystemRootFileInfo(providerContext(), ownedUri)
            } else {
                ClipboardFileStorage.fileInfo(providerContext(), ownedUri)
            }
        } catch (_: ClipboardMediaStorageException) {
            null
        }
    }
}

/**
 * Private provider used by history, previews, backup, and per-editor grants.
 */
class ClipboardMediaProvider : ExactClipboardMediaProvider() {
    override val mediaAuthority = AUTHORITY
    override val currentSystemRootsOnly = false

    override fun getType(uri: Uri): String? {
        // Before Android 14, a cold MIME lookup may be proxied by the system
        // without preserving the requesting UID. Returning no optional MIME
        // metadata is the only reliable way to keep ungranted URIs private.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return super.getType(uri)
    }

    override fun isReadAuthorized(providerUri: Uri): Boolean = hasReadGrant(providerUri)

    companion object {
        const val AUTHORITY = "${BuildConfig.APPLICATION_ID}.provider.clipboard"
    }
}

/**
 * Android 8's ClipboardService cannot delegate a private-provider URI grant.
 * This separate authority is exported only on API 26-27 and serves exact,
 * current-boot system roots which are still present in the live clipboard.
 * The regular provider stays private so targeted history and commitContent
 * grants keep their normal semantics.
 */
class OreoSystemClipboardMediaProvider : ExactClipboardMediaProvider() {
    override val mediaAuthority = AUTHORITY
    override val currentSystemRootsOnly = true

    private var platformClipboard: ClipboardManager? = null

    override fun onCreate(): Boolean {
        if (!super.onCreate()) return false
        platformClipboard = try {
            context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        } catch (_: RuntimeException) {
            null
        }
        return true
    }

    override fun isReadAuthorized(providerUri: Uri): Boolean {
        val clipboard = platformClipboard ?: return false
        return try {
            val clip = clipboard.primaryClip ?: return false
            val itemCount = clip.itemCount.coerceAtMost(MAX_LIVE_CLIP_ITEMS)
            (0 until itemCount).any { index ->
                val item = clip.getItemAt(index)
                item.uri == providerUri || item.intent?.data == providerUri
            }
        } catch (_: RuntimeException) {
            false
        }
    }

    companion object {
        const val AUTHORITY =
            "${BuildConfig.APPLICATION_ID}.provider.clipboard.oreo-system"

        private const val MAX_LIVE_CLIP_ITEMS = 32
    }
}
