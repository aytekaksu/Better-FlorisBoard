/*
 * Copyright (C) 2022-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: shared read-only file access.
 */

package dev.patrickgold.florisboard.lib.io

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import java.io.FileNotFoundException

/** Each provider authorizes the URI and resolves its live file before opening it. */
abstract class ReadOnlyFileProvider(private val unavailableMessage: String) : ContentProvider() {
    override fun onCreate(): Boolean = context != null

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    final override fun getTypeAnonymous(uri: Uri): String? = null

    final override fun insert(uri: Uri, values: ContentValues?): Uri = readOnly()

    final override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = readOnly()

    final override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = readOnly()

    private fun readOnly(): Nothing = throw UnsupportedOperationException("This provider is read-only.")

    protected fun hasReadGrant(uri: Uri): Boolean {
        val callerUid = Binder.getCallingUid()
        if (callerUid == Process.myUid()) return true
        return context?.checkUriPermission(
            uri,
            Binder.getCallingPid(),
            callerUid,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    protected fun unavailable() = FileNotFoundException(unavailableMessage)

    protected fun openNoFollow(path: String, expectedSize: Long? = null): ParcelFileDescriptor {
        val closeOnExec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) OsConstants.O_CLOEXEC else 0
        val descriptor = try {
            Os.open(path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or closeOnExec, 0)
        } catch (_: Exception) {
            throw unavailable()
        }
        return try {
            val status = Os.fstat(descriptor)
            check(OsConstants.S_ISREG(status.st_mode) && (expectedSize == null || status.st_size == expectedSize))
            ParcelFileDescriptor.dup(descriptor)
        } catch (_: Exception) {
            throw unavailable()
        } finally {
            runCatching { Os.close(descriptor) }
        }
    }
}
