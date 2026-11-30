/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.lib.ext

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.patrickgold.florisboard.ime.nlp.LanguagePackExtension
import dev.patrickgold.florisboard.ime.theme.ThemeExtension
import dev.patrickgold.florisboard.lib.cache.CacheManager
import dev.patrickgold.florisboard.lib.io.FlorisRef
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExtensionLifecycleAndroidTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun sameIdHanPacksOnlyRetireTheirOwnRuntime() {
        val extensionId = "test.runtime.${UUID.randomUUID().toString().replace("-", "")}"
        val assetPath = "ime/languagepack/org.florisboard.hanshapebasedbasicpack"
        val bundled = context.assets.open("$assetPath/extension.json").bufferedReader().use { manifest ->
            ExtensionJsonConfig.decodeFromString(LanguagePackExtension.serializer(), manifest.readText())
        }
        fun newPack() = LanguagePackExtension(
            meta = bundled.meta.copy(id = extensionId),
            items = bundled.items,
            hanShapeBasedSQLite = bundled.hanShapeBasedSQLite,
        ).apply { sourceRef = FlorisRef.assets(assetPath) }

        val first = newPack()
        val second = newPack()
        val cacheManager = CacheManager(context)
        val collidingDir = context.cacheDir.resolve(extensionId)
        val collidingMarker = collidingDir.resolve("sentinel")
        assertTrue(collidingDir.mkdir())

        try {
            cacheManager.importer.new().use { importer ->
                cacheManager.themeEditor.new().use { editor ->
                    val unownedMarkers = listOf(
                        collidingMarker,
                        importer.outputDir.resolve("sentinel"),
                        editor.extDir.resolve("sentinel"),
                    )
                    unownedMarkers.forEach { it.writeText("keep") }

                    first.loadForHanProvider(context).getOrThrow()
                    second.loadForHanProvider(context).getOrThrow()
                    val firstDb = requireNotNull(first.withHanDatabase { it })
                    val secondDb = requireNotNull(second.withHanDatabase { it })
                    assertTrue(firstDb.isReadOnly)
                    val firstDir = assertRuntimeDirectory(firstDb.path, extensionId)
                    val secondDir = assertRuntimeDirectory(secondDb.path, extensionId)
                    assertNotEquals(firstDir, secondDir)

                    first.unloadForHanProvider().getOrThrow()
                    assertFalse(firstDb.isOpen)
                    assertFalse(first.hasOpenHanDatabase())
                    assertFalse(firstDir.exists())
                    assertTrue(secondDb.isOpen)
                    assertNotNull(
                        second.withHanDatabase { database ->
                            assertTrue(database.isReadOnly)
                            database.rawQuery("SELECT text FROM boshiamy WHERE code = ?", arrayOf("a")).use { rows ->
                                assertTrue(rows.moveToFirst())
                                assertEquals("對", rows.getString(0))
                            }
                        },
                    )
                    assertTrue(secondDir.resolve("extension.json").isFile)

                    second.unloadForHanProvider().getOrThrow()
                    assertFalse(secondDb.isOpen)
                    assertFalse(second.hasOpenHanDatabase())
                    assertFalse(secondDir.exists())
                    unownedMarkers.forEach { assertEquals("keep", it.readText()) }
                }
            }
        } finally {
            try {
                first.unloadForHanProvider().getOrThrow()
            } finally {
                try {
                    second.unloadForHanProvider().getOrThrow()
                } finally {
                    collidingMarker.delete()
                    collidingDir.delete()
                }
            }
        }
    }

    @Test
    fun newInstallNeverReplacesAnExistingArchiveOrBundledId() = runBlocking {
        val extensionId = "local.themes.test_${UUID.randomUUID().toString().replace("-", "")}"
        val extension = testExtension(extensionId)
        val manager = ExtensionManager(context)
        val staging = File(context.cacheDir, "extension-install-${UUID.randomUUID()}")
        val archiveName = ExtensionDefaults.createFlexName(extensionId)
        val themeArchive = File(context.filesDir, "${ExtensionManager.IME_THEME_PATH}/$archiveName")
        val keyboardArchive = File(
            context.filesDir,
            "${ExtensionManager.IME_KEYBOARD_PATH}/$archiveName",
        )
        val sentinel = "existing extension".encodeToByteArray()

        try {
            assertTrue(staging.mkdirs())
            assertTrue(File(staging, ExtensionDefaults.MANIFEST_FILE_NAME).createNewFile())

            assertTrue(themeArchive.parentFile?.mkdirs() == true || themeArchive.parentFile?.isDirectory == true)
            themeArchive.writeBytes(sentinel)
            assertNotNull(runCatching { manager.installNew(extension, staging) }.exceptionOrNull())
            assertArrayEquals(sentinel, themeArchive.readBytes())
            assertTrue(themeArchive.delete())

            assertTrue(
                keyboardArchive.parentFile?.mkdirs() == true ||
                    keyboardArchive.parentFile?.isDirectory == true,
            )
            keyboardArchive.writeBytes(sentinel)
            assertNotNull(runCatching { manager.installNew(extension, staging) }.exceptionOrNull())
            assertArrayEquals(sentinel, keyboardArchive.readBytes())
            assertTrue(keyboardArchive.delete())

            manager.installNew(extension, staging)
            assertTrue(themeArchive.isFile)
            val installedBytes = themeArchive.readBytes()
            assertNotNull(runCatching { manager.installNew(extension, staging) }.exceptionOrNull())
            assertArrayEquals(installedBytes, themeArchive.readBytes())

            assertNotNull(
                runCatching {
                    manager.installNew(testExtension("org.florisboard.themes"), staging)
                }.exceptionOrNull(),
            )
        } finally {
            themeArchive.delete()
            keyboardArchive.delete()
            staging.deleteRecursively()
        }
    }

    @Test
    fun editorReplacementRejectsAnArchiveChangedSinceOpen() = runBlocking {
        val extensionId = "local.themes.edit_${UUID.randomUUID().toString().replace("-", "")}"
        val extension = testExtension(extensionId)
        val manager = ExtensionManager(context)
        val staging = File(context.cacheDir, "extension-edit-stage-${UUID.randomUUID()}")
        val materialized = File(context.cacheDir, "extension-edit-open-${UUID.randomUUID()}")
        val archiveName = ExtensionDefaults.createFlexName(extensionId)
        val archive = File(context.filesDir, "${ExtensionManager.IME_THEME_PATH}/$archiveName")
        val changedBytes = "newer installed extension".encodeToByteArray()

        try {
            assertTrue(staging.mkdirs())
            assertTrue(File(staging, ExtensionDefaults.MANIFEST_FILE_NAME).createNewFile())
            manager.installNew(extension, staging)
            extension.sourceRef = FlorisRef.internal(ExtensionManager.IME_THEME_PATH)
                .subRef(archiveName)

            val fingerprint = manager.materializeForEditor(extension, materialized)
            assertNotNull(fingerprint)
            archive.writeBytes(changedBytes)

            assertNotNull(
                runCatching {
                    manager.replace(extension, staging, requireNotNull(fingerprint))
                }.exceptionOrNull(),
            )
            assertArrayEquals(changedBytes, archive.readBytes())
        } finally {
            archive.delete()
            staging.deleteRecursively()
            materialized.deleteRecursively()
        }
    }

    @Test
    fun staleExtensionCannotOpenOrDeleteAChangedArchive() = runBlocking {
        val extensionId = "local.themes.stale_${UUID.randomUUID().toString().replace("-", "")}"
        val extension = testExtension(extensionId)
        val manager = ExtensionManager(context)
        val staging = File(context.cacheDir, "extension-stale-stage-${UUID.randomUUID()}")
        val materialized = File(context.cacheDir, "extension-stale-open-${UUID.randomUUID()}")
        val archiveName = ExtensionDefaults.createFlexName(extensionId)
        val archive = File(context.filesDir, "${ExtensionManager.IME_THEME_PATH}/$archiveName")
        val changedBytes = "newer installed extension".encodeToByteArray()

        try {
            assertTrue(staging.mkdirs())
            assertTrue(File(staging, ExtensionDefaults.MANIFEST_FILE_NAME).createNewFile())
            manager.installNew(extension, staging)
            archive.writeBytes(changedBytes)

            assertNotNull(
                runCatching {
                    manager.materializeForEditor(extension, materialized)
                }.exceptionOrNull(),
            )
            assertNotNull(runCatching { manager.delete(extension) }.exceptionOrNull())
            assertArrayEquals(changedBytes, archive.readBytes())
        } finally {
            archive.delete()
            staging.deleteRecursively()
            materialized.deleteRecursively()
        }
    }

    private fun assertRuntimeDirectory(databasePath: String, extensionId: String): File {
        val databaseFile = File(databasePath).canonicalFile
        val runtimeDir = requireNotNull(databaseFile.parentFile)
        assertEquals(context.cacheDir.resolve("extension-runtime").canonicalFile, runtimeDir.parentFile)
        assertNotEquals(extensionId, runtimeDir.name)
        assertTrue(databaseFile.isFile)
        assertTrue(runtimeDir.resolve("extension.json").isFile)
        return runtimeDir
    }

    private fun testExtension(id: String) = ThemeExtension(
        meta = ExtensionMeta(
            id = id,
            version = "1.0.0",
            title = "Lifecycle test",
            maintainers = listOf(ExtensionMaintainer("test")),
            license = "apache-2.0",
        ),
        themes = emptyList(),
    )
}
