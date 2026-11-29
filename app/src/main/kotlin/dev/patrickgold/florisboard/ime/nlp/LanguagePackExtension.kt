/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.nlp

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import dev.patrickgold.florisboard.lib.FlorisLocale
import dev.patrickgold.florisboard.lib.devtools.flogError
import dev.patrickgold.florisboard.lib.ext.Extension
import dev.patrickgold.florisboard.lib.ext.ExtensionComponent
import dev.patrickgold.florisboard.lib.ext.ExtensionMeta
import dev.patrickgold.florisboard.lib.ext.SafeRelativePath
import dev.patrickgold.florisboard.lib.io.BoundedExtensionArchive
import dev.patrickgold.florisboard.lib.io.ZipUtils
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.florisboard.lib.android.conservativeUsableSpace
import org.florisboard.lib.kotlin.io.FsDir
import org.florisboard.lib.kotlin.io.subDir
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

@Serializable
class LanguagePackComponent(
    override val id: String,
    override val label: String,
    override val authors: List<String>,
    val locale: FlorisLocale = FlorisLocale.fromTag(id),
    val hanShapeBasedKeyCode: String = "abcdefghijklmnopqrstuvwxyz",
) : ExtensionComponent {
    @SerialName("hanShapeBasedTable")
    private val _hanShapeBasedTable: String? = null

    val hanShapeBasedTable
        get() = _hanShapeBasedTable ?: locale.variant
}

@SerialName(LanguagePackExtension.SERIAL_TYPE)
@Serializable
class LanguagePackExtension(
    override val meta: ExtensionMeta,
    override val dependencies: List<String>? = null,
    val items: List<LanguagePackComponent> = emptyList(),
    val hanShapeBasedSQLite: String = "han.sqlite3",
) : Extension() {

    override fun components(): List<ExtensionComponent> = items

    companion object {
        const val SERIAL_TYPE = "ime.extension.languagepack"
        private const val RuntimeRootDirName = "extension-runtime"
        private const val MinFreeSpaceBytes = 128L * 1_024 * 1_024
        private const val DatabaseUnavailable = "Language database is unavailable."
        private val RuntimeRootGuard = Any()
        private val PreparedRuntimeRoots = mutableSetOf<String>()

        private fun prepareRuntimeRoot(context: Context): FsDir = synchronized(RuntimeRootGuard) {
            val root = FsDir(context.cacheDir, RuntimeRootDirName)
            if (PreparedRuntimeRoots.add(root.absolutePath)) {
                check(!root.exists() || root.deleteRecursively()) {
                    "Unable to clean stale extension runtime data."
                }
            }
            check(root.isDirectory || root.mkdirs()) {
                "Unable to create extension runtime directory."
            }
            root
        }
    }

    override fun serialType() = SERIAL_TYPE

    @Transient private val lifecycleGuard = Any()
    @Transient private var runtimeDir: FsDir? = null
    @Transient private val hanDatabaseLock = Any()
    @Transient private var hanShapeBasedSQLiteDatabase: SQLiteDatabase? = null

    internal fun loadForHanProvider(context: Context): Result<Unit> = synchronized(lifecycleGuard) {
        if (runtimeDir != null && hasOpenHanDatabase()) {
            return@synchronized Result.success(Unit)
        }
        unloadRuntimeLocked()
        val source = sourceRef ?: return@synchronized Result.failure(IllegalStateException(DatabaseUnavailable))
        val root = try {
            prepareRuntimeRoot(context)
        } catch (error: Exception) {
            return@synchronized Result.failure(error)
        }
        val directory = root.subDir(UUID.randomUUID().toString())
        try {
            check(
                root.conservativeUsableSpace() >=
                    BoundedExtensionArchive.DefaultLimits.maxExpandedBytes + MinFreeSpaceBytes,
            ) {
                "Not enough space to load extension data."
            }
            check(directory.mkdirs()) { "Unable to create extension runtime directory." }
            ZipUtils.unzip(context, source, directory).getOrThrow()
            runtimeDir = directory
            synchronized(hanDatabaseLock) {
                hanShapeBasedSQLiteDatabase = openHanDatabase(directory)
            }
        } catch (error: Throwable) {
            runCatching { synchronized(hanDatabaseLock) { closeHanDatabaseLocked() } }
            directory.deleteRecursively()
            runtimeDir = null
            return@synchronized when (error) {
                is InterruptedException, is CancellationException -> throw error
                is Exception -> Result.failure(error)
                else -> throw error
            }
        }
        if (hasOpenHanDatabase()) return@synchronized Result.success(Unit)
        runCatching { unloadRuntimeLocked() }
        Result.failure(IllegalStateException(DatabaseUnavailable))
    }

    internal fun unloadForHanProvider(): Result<Unit> = runCatching {
        synchronized(lifecycleGuard) { unloadRuntimeLocked() }
    }

    private fun unloadRuntimeLocked() {
        val directory = runtimeDir ?: return
        try {
            synchronized(hanDatabaseLock) { closeHanDatabaseLocked() }
        } finally {
            directory.deleteRecursively()
            runtimeDir = null
        }
    }

    private fun openHanDatabase(directory: FsDir): SQLiteDatabase {
        val databasePath = SafeRelativePath.parse(hanShapeBasedSQLite)
            .mapCatching { it.resolveWithin(directory.toPath()).getOrThrow() }
            .getOrNull()
        if (databasePath == null || !Files.isRegularFile(databasePath, LinkOption.NOFOLLOW_LINKS)) {
            flogError { "Han shape database is unavailable" }
            throw IllegalStateException(DatabaseUnavailable)
        }
        return try {
            SQLiteDatabase.openDatabase(databasePath.toFile().path, null, SQLiteDatabase.OPEN_READONLY)
        } catch (error: SQLiteException) {
            flogError { "Failed to open Han shape database: error=${error.javaClass.simpleName}" }
            throw error
        }
    }

    internal fun hasOpenHanDatabase(): Boolean =
        synchronized(hanDatabaseLock) {
            openHanDatabaseLocked() != null
        }

    internal fun <T> withHanDatabase(block: (SQLiteDatabase) -> T): T? =
        synchronized(hanDatabaseLock) {
            val database = openHanDatabaseLocked() ?: return@synchronized null
            block(database)
        }

    private fun openHanDatabaseLocked(): SQLiteDatabase? {
        val database = hanShapeBasedSQLiteDatabase ?: return null
        if (!runCatching { database.isOpen }.getOrDefault(false)) {
            hanShapeBasedSQLiteDatabase = null
            return null
        }
        return database
    }

    private fun closeHanDatabaseLocked() {
        val database = hanShapeBasedSQLiteDatabase
        hanShapeBasedSQLiteDatabase = null
        if (database != null) {
            runCatching {
                if (database.isOpen) {
                    database.close()
                }
            }.onFailure {
                flogError { "Failed to close Han shape database" }
            }
        }
    }
}
