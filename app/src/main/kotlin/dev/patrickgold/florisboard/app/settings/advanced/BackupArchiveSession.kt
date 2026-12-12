/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings.advanced

import dev.patrickgold.florisboard.lib.io.ZipLocalHeader
import dev.patrickgold.florisboard.lib.io.ZipRecordReader
import dev.patrickgold.florisboard.lib.io.ZipRecordReader.Companion.LOCAL_HEADER_BYTES
import dev.patrickgold.florisboard.lib.io.zipCheckedAdd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import org.apache.commons.compress.archivers.zip.UnixStat
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.archivers.zip.ZipMethod
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.CRC32
import kotlin.concurrent.withLock
import kotlin.coroutines.coroutineContext

private object BackupArchiveSessionAuthority

internal sealed interface BackupArchiveSessionFailure {
    data object SnapshotUnavailable : BackupArchiveSessionFailure

    data object SnapshotSizeMismatch : BackupArchiveSessionFailure

    data class ZipGateRejected(val reason: BackupArchiveZipGateFailure) : BackupArchiveSessionFailure

    data object ZipReaderFailure : BackupArchiveSessionFailure

    data class ArchiveRejected(val reason: ArchiveFailure) : BackupArchiveSessionFailure
}

internal sealed interface BackupArchiveSessionResult {
    data class Valid(val session: BackupArchiveSession) : BackupArchiveSessionResult

    data class Invalid(val failure: BackupArchiveSessionFailure) : BackupArchiveSessionResult
}

/**
 * Keeps one validated archive bound to the exact ZIP entries that produced it.
 *
 * Entry operations and close are serialized because Commons Compress does not
 * promise that one [ZipFile] is safe for concurrent use.
 */
internal class BackupArchiveSession internal constructor(
    authority: Any,
    private val zipFile: ZipFile,
    private val boundEntries: IdentityHashMap<ValidatedArchiveEntry, ZipArchiveEntry>,
    val archive: ValidatedArchive,
) : Closeable {
    private val guard = ReentrantLock()
    private var closed = false

    init {
        check(authority === BackupArchiveSessionAuthority)
    }

    fun createPlan(selectedComponents: Set<BackupComponent>): RestorePlanResult =
        RestorePlanner.create(archive, selectedComponents)

    /**
     * Returns whether every staged entry in [plan] belongs to this exact
     * snapshot. Equal paths from another session are deliberately insufficient.
     */
    internal fun owns(plan: RestorePlan): Boolean = guard.withLock {
        !closed &&
            plan.componentsToStage.all { component ->
                component.entries.all(boundEntries::containsKey)
            } &&
            plan.clipboardMediaCandidatesToStage.all(boundEntries::containsKey)
    }

    /**
     * Runs [block] while the session is locked. The block must finish all ZIP
     * reads before returning and must not let [ZipFile] or [ZipArchiveEntry]
     * escape. Null means that the session is closed or the entry is foreign.
     */
    internal fun <T : Any> withEntry(entry: ValidatedArchiveEntry, block: (ZipFile, ZipArchiveEntry) -> T): T? =
        guard.withLock {
            if (closed) return@withLock null
            val zipEntry = boundEntries[entry] ?: return@withLock null
            block(zipFile, zipEntry)
        }

    override fun close() {
        guard.withLock {
            if (closed) return
            closed = true
            boundEntries.clear()
            zipFile.closeBackupResourceQuietly()
        }
    }

    override fun toString(): String = guard.withLock {
        "BackupArchiveSession(componentCount=${archive.components.size}, closed=$closed)"
    }

    companion object {
        suspend fun open(
            snapshot: ArchiveSnapshot,
            limits: ArchiveLimits = ArchiveLimits.Default,
        ): BackupArchiveSessionResult {
            val pendingSession = AtomicReference<BackupArchiveSession?>()
            return try {
                withContext(Dispatchers.IO) {
                    BackupArchiveSessionOpener(snapshot, limits).open().also { result ->
                        if (result is BackupArchiveSessionResult.Valid) {
                            pendingSession.set(result.session)
                        }
                    }
                }.also {
                    pendingSession.set(null)
                }
            } finally {
                pendingSession.getAndSet(null)?.let { session ->
                    withContext(NonCancellable + Dispatchers.IO) {
                        session.close()
                    }
                }
            }
        }
    }
}

private class BackupArchiveSessionOpener(private val snapshot: ArchiveSnapshot, private val limits: ArchiveLimits) {
    suspend fun open(): BackupArchiveSessionResult {
        coroutineContext.ensureActive()
        val channel = runOrNullPreservingCancellation {
            FileChannel.open(
                snapshot.path,
                StandardOpenOption.READ,
                LinkOption.NOFOLLOW_LINKS,
            )
        } ?: return invalid(BackupArchiveSessionFailure.SnapshotUnavailable)
        return inspectChannel(channel)
    }

    private suspend fun inspectChannel(channel: FileChannel): BackupArchiveSessionResult {
        var owned: Closeable? = channel
        return Closeable { owned.closeBackupResourceQuietly() }.use {
            if (channelSize(channel) != snapshot.size) {
                return invalid(BackupArchiveSessionFailure.SnapshotSizeMismatch)
            }

            val layout = when (
                val gate = BackupArchiveZipGate(
                    channel = channel,
                    archiveSize = snapshot.size,
                    maxEntries = limits.maxEntries,
                    maxCentralDirectoryBytes = MAX_CENTRAL_DIRECTORY_BYTES,
                    maxNameBytes = limits.maxPathBytes,
                    maxExtraBytes = MAX_CENTRAL_EXTRA_BYTES,
                    maxCommentBytes = MAX_CENTRAL_COMMENT_BYTES,
                ).inspect()
            ) {
                is BackupArchiveZipGateResult.Invalid ->
                    return invalid(BackupArchiveSessionFailure.ZipGateRejected(gate.failure))

                is BackupArchiveZipGateResult.Valid -> gate.layout
            }

            coroutineContext.ensureActive()
            val zipFile = runOrNullPreservingCancellation {
                ZipFile.builder()
                    .setSeekableByteChannel(channel)
                    .setCharset(StandardCharsets.UTF_8)
                    .setUseUnicodeExtraFields(false)
                    .setIgnoreLocalFileHeader(true)
                    .get()
            } ?: return invalid(BackupArchiveSessionFailure.ZipReaderFailure)
            owned = zipFile

            val result = runOrNullPreservingCancellation { inspect(channel, zipFile, layout) }
                ?: invalid(BackupArchiveSessionFailure.ZipReaderFailure)
            if (result is BackupArchiveSessionResult.Valid) owned = null
            result
        }
    }

    private suspend fun inspect(
        channel: FileChannel,
        zipFile: ZipFile,
        layout: BackupArchiveZipLayout,
    ): BackupArchiveSessionResult {
        val bindings = enumerateEntries(zipFile)
        if (bindings.size.toLong() != layout.entryCount) {
            return invalid(BackupArchiveSessionFailure.ZipReaderFailure)
        }
        coroutineContext.ensureActive()
        val scan = BackupArchive.preflight(bindings.asSequence().map { it.fact }, snapshot.size, limits)
        val preflight = when (scan) {
            is ArchiveValidation.Invalid -> return archiveRejected(scan.failure)
            is ArchiveValidation.Valid -> scan.value
        }

        // Preflight records positions in these bindings before filtering or sorting.
        val boundEntries = preflight.retainedEntries().associateWithTo(IdentityHashMap()) {
            bindings[it.sourceOrdinal].entry
        }
        if (!validateRetainedLocalHeaders(channel, zipFile, layout.centralDirectoryOffset, preflight, boundEntries)) {
            return archiveRejected(ArchiveFailure.INVALID_ENTRY)
        }

        val metadata = preflight.metadataEntry
        val descriptor = ArchiveDescriptor(
            metadata = decodeControlFile(zipFile, metadata, boundEntries.getValue(metadata), limits.maxMetadataBytes),
            manifest = preflight.manifestEntry?.let { entry ->
                decodeControlFile<BackupArchive.Manifest>(
                    zipFile,
                    entry,
                    boundEntries.getValue(entry),
                    limits.maxManifestBytes,
                )
            } ?: DecodedArchiveFile.Absent,
        )
        coroutineContext.ensureActive()
        return when (val result = BackupArchive.inspect(preflight, descriptor)) {
            is ArchiveValidation.Invalid -> archiveRejected(result.failure)

            is ArchiveValidation.Valid -> BackupArchiveSessionResult.Valid(
                BackupArchiveSession(BackupArchiveSessionAuthority, zipFile, boundEntries, result.value),
            )
        }
    }

    /**
     * Commons can resolve data offsets without checking the local-header
     * signature. Validate the retained entries explicitly, then ask Commons to
     * pin the same checked offset before the session becomes observable.
     */
    private suspend fun validateRetainedLocalHeaders(
        channel: FileChannel,
        zipFile: ZipFile,
        centralDirectoryOffset: Long,
        preflight: ArchivePreflight,
        boundEntries: IdentityHashMap<ValidatedArchiveEntry, ZipArchiveEntry>,
    ): Boolean {
        val reader = ZipRecordReader(channel)
        return runOrNullPreservingCancellation {
            for (validatedEntry in preflight.retainedEntries()) {
                coroutineContext.ensureActive()
                val entry = boundEntries[validatedEntry] ?: return false
                val offset = reader.validatedDataOffset(entry, centralDirectoryOffset) ?: return false
                if (zipFile.getRawInputStream(entry)?.use { entry.dataOffset == offset } != true) return false
            }
            true
        } ?: false
    }

    private fun ZipRecordReader.validatedDataOffset(entry: ZipArchiveEntry, centralOffset: Long): Long? {
        val header = localHeader(entry.localHeaderOffset, centralOffset) ?: return null
        val name = entry.rawName ?: return null
        if (!header.matches(entry) || header.nameBytes != name.size) return null
        return header.dataOffset(entry.localHeaderOffset)?.takeIf { offset ->
            val dataEnd = offset.zipCheckedAdd(entry.compressedSize)
            dataEnd != null && dataEnd <= centralOffset &&
                readExact(entry.localHeaderOffset + LOCAL_HEADER_BYTES, header.nameBytes, offset)
                    ?.contentEquals(name) == true
        }
    }

    private fun ZipLocalHeader.matches(zipEntry: ZipArchiveEntry): Boolean {
        val centralFlags = zipEntry.rawFlag
        val centralMethod = zipEntry.method
        val allowedFlags = when (centralMethod) {
            ZipMethod.STORED.code -> STORED_ALLOWED_FLAGS
            ZipMethod.DEFLATED.code -> DEFLATED_ALLOWED_FLAGS
            else -> return false
        }
        return method == centralMethod && flags == centralFlags && centralFlags and allowedFlags.inv() == 0
    }

    private suspend fun enumerateEntries(zipFile: ZipFile): List<BoundZipEntry> = buildList {
        val entries = zipFile.entries
        while (entries.hasMoreElements()) {
            coroutineContext.ensureActive()
            val entry = entries.nextElement()
            check(entry.diskNumberStart == 0L)
            add(BoundZipEntry(entry, entry.toFact(zipFile)))
        }
    }

    private suspend inline fun <reified T> decodeControlFile(
        zipFile: ZipFile,
        validatedEntry: ValidatedArchiveEntry,
        zipEntry: ZipArchiveEntry,
        maxBytes: Long,
    ): DecodedArchiveFile<T> {
        if (!validatedEntry.isWithinControlLimits(maxBytes)) return DecodedArchiveFile.Invalid
        return runOrNullPreservingCancellation {
            val bytes = readExactControlFile(zipFile, validatedEntry, zipEntry) ?: return DecodedArchiveFile.Invalid
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            DecodedArchiveFile.Parsed(BackupArchive.controlFileJson.decodeFromString<T>(text))
        } ?: DecodedArchiveFile.Invalid
    }

    private suspend fun readExactControlFile(
        zipFile: ZipFile,
        validatedEntry: ValidatedArchiveEntry,
        zipEntry: ZipArchiveEntry,
    ): ByteArray? {
        // The declared size already fits the control-file limit. Enforce it on every read.
        var remaining = validatedEntry.uncompressedSize
        val output = ByteArrayOutputStream(minOf(remaining, CONTROL_READ_BUFFER_BYTES.toLong()).toInt())
        val checksum = CRC32()
        zipFile.getInputStream(zipEntry).use { input ->
            val buffer = ByteArray(CONTROL_READ_BUFFER_BYTES)
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0 || count.toLong() > remaining) return null
                output.write(buffer, 0, count)
                checksum.update(buffer, 0, count)
                remaining -= count
            }
        }
        if (remaining != 0L || checksum.value != validatedEntry.crc32) return null
        return output.toByteArray()
    }

    private fun ValidatedArchiveEntry.isWithinControlLimits(maxBytes: Long): Boolean {
        if (maxBytes < 0L || uncompressedSize > maxBytes) return false
        return compressedSize <= maxBytes ||
            compressedSize - maxBytes <= MAX_CONTROL_COMPRESSED_OVERHEAD_BYTES
    }

    private fun archiveRejected(reason: ArchiveFailure) = invalid(BackupArchiveSessionFailure.ArchiveRejected(reason))

    private fun channelSize(channel: FileChannel): Long? = try {
        channel.size()
    } catch (_: Exception) {
        null
    }

    private fun invalid(failure: BackupArchiveSessionFailure): BackupArchiveSessionResult.Invalid =
        BackupArchiveSessionResult.Invalid(failure)

    companion object {
        private const val MAX_CENTRAL_DIRECTORY_BYTES = 16L shl 20
        private const val MAX_CENTRAL_EXTRA_BYTES = 4 shl 10
        private const val MAX_CENTRAL_COMMENT_BYTES = 1 shl 10
        private const val MAX_CONTROL_COMPRESSED_OVERHEAD_BYTES = 1L shl 10
        private const val CONTROL_READ_BUFFER_BYTES = 8 * 1024

        private const val DATA_DESCRIPTOR_FLAG = 1 shl 3
        private const val UTF8_NAMES_FLAG = 1 shl 11
        private const val DEFLATE_OPTION_FLAGS = (1 shl 1) or (1 shl 2)
        private const val STORED_ALLOWED_FLAGS = DATA_DESCRIPTOR_FLAG or UTF8_NAMES_FLAG
        private const val DEFLATED_ALLOWED_FLAGS = STORED_ALLOWED_FLAGS or DEFLATE_OPTION_FLAGS
    }
}

private data class BoundZipEntry(val entry: ZipArchiveEntry, val fact: ArchiveEntryFact)

private fun ZipArchiveEntry.toFact(zipFile: ZipFile): ArchiveEntryFact {
    val isEncrypted = generalPurposeBit.usesEncryption() || method == ZipMethod.AES_ENCRYPTED.code
    val declaredCompression = when (method) {
        ZipMethod.STORED.code -> ArchiveCompression.STORED
        ZipMethod.DEFLATED.code -> ArchiveCompression.DEFLATED
        else -> ArchiveCompression.UNSUPPORTED
    }
    return ArchiveEntryFact(
        path = name,
        kind = archiveEntryKind(),
        compressedSize = compressedSize,
        uncompressedSize = size,
        crc32 = crc,
        compression = declaredCompression.takeIf { zipFile.canReadEntryData(this) }
            ?: ArchiveCompression.UNSUPPORTED,
        encrypted = isEncrypted,
    )
}

private fun ZipArchiveEntry.archiveEntryKind(): ArchiveEntryKind {
    if (platform != ZipArchiveEntry.PLATFORM_UNIX) {
        return if (isDirectory) ArchiveEntryKind.DIRECTORY else ArchiveEntryKind.FILE
    }
    return when (unixMode and UnixStat.FILE_TYPE_FLAG) {
        UnixStat.FILE_FLAG -> ArchiveEntryKind.FILE
        UnixStat.DIR_FLAG -> ArchiveEntryKind.DIRECTORY
        UnixStat.LINK_FLAG -> ArchiveEntryKind.SYMBOLIC_LINK
        0 -> if (isDirectory) ArchiveEntryKind.DIRECTORY else ArchiveEntryKind.FILE
        else -> ArchiveEntryKind.SPECIAL
    }
}

private fun ArchivePreflight.retainedEntries(): Sequence<ValidatedArchiveEntry> = sequence {
    yield(metadataEntry)
    manifestEntry?.let { yield(it) }
    components.forEach { component -> yieldAll(component.entries) }
    yieldAll(clipboardMediaEntries)
}

internal fun Closeable?.closeBackupResourceQuietly() {
    try {
        this?.close()
    } catch (_: Exception) {
        // Keep the original typed failure or cancellation.
    }
}

private inline fun <T> runOrNullPreservingCancellation(block: () -> T): T? = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    null
}
