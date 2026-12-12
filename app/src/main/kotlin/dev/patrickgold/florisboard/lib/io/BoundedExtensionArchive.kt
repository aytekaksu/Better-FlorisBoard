/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.lib.io

import org.apache.commons.compress.archivers.zip.UnixStat
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.archivers.zip.ZipMethod
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.ClosedByInterruptException
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CancellationException
import java.util.zip.CRC32

/**
 * Fail-closed boundary for extension ZIPs.
 *
 * The public helpers intentionally collapse all failures to one content-free
 * exception. Archive names and filesystem paths must not escape through UI
 * error reporting.
 */
internal object BoundedExtensionArchive {
    private const val MEBIBYTE = 1_024 * 1_024

    internal class Limits(
        val maxArchiveBytes: Long,
        val maxEntries: Int,
        val maxExpandedBytes: Long,
        val maxEntryBytes: Long,
        val maxReadBytes: Long,
        val maxPathBytes: Int,
        val maxSegmentBytes: Int,
        val maxDepth: Int,
    ) {
        init {
            require(
                maxArchiveBytes >= 0L &&
                    maxEntries >= 0 &&
                    maxExpandedBytes >= 0L &&
                    maxEntryBytes >= 0L &&
                    maxReadBytes >= 0L &&
                    maxPathBytes >= 0 &&
                    maxSegmentBytes >= 0 &&
                    maxDepth >= 0,
            )
        }
    }

    internal val DefaultLimits = Limits(
        maxArchiveBytes = 64L * MEBIBYTE,
        maxEntries = 4_096,
        maxExpandedBytes = 128L * MEBIBYTE,
        maxEntryBytes = 64L * MEBIBYTE,
        maxReadBytes = 8L * MEBIBYTE,
        maxPathBytes = 512,
        maxSegmentBytes = 255,
        maxDepth = 16,
    )

    fun <T> protect(block: () -> T): T = failClosed(block)

    fun extract(source: Path, destination: Path, limits: Limits = DefaultLimits) = failClosed {
        withArchive(source, limits) { it.extractTo(destination) }
    }

    /**
     * Validates and reads one control file before publishing the extracted archive.
     *
     * The caller owns [admission]. Reserve the validated archive's budget before [inspect] runs.
     * If inspection rejects the control file, no archive entry is extracted or published.
     */
    fun <T> extractAfterInspectingText(
        source: Path,
        destination: Path,
        relativePath: String,
        maxTextBytes: Long,
        admission: ExtensionImportBudget.Admission,
        inspect: (String) -> T,
    ): T = failClosed {
        val limits = DefaultLimits
        rejectUnless(maxTextBytes in 0L..limits.maxReadBytes)
        val validatedPath = validatePath(relativePath, EntryKind.FILE, limits)
        withArchive(source, limits) { archive ->
            admission.reserveArchive(expandedBytes = archive.expandedBytes, entries = archive.entries.size)
            val inspected = inspect(archive.readText(validatedPath, maxTextBytes))
            ensureNotInterrupted()
            archive.extractTo(destination)
            inspected
        }
    }

    fun readText(source: Path, relativePath: String, limits: Limits = DefaultLimits): String = failClosed {
        val validatedPath = validatePath(relativePath, EntryKind.FILE, limits)
        withArchive(source, limits) { it.readText(validatedPath, limits.maxReadBytes) }
    }

    fun readTrustedText(relativePath: String, limits: Limits = DefaultLimits, open: (String) -> InputStream): String =
        failClosed {
            val validatedPath = validatePath(relativePath, EntryKind.FILE, limits)
            readUtf8(READ_BUFFER_BYTES) { output ->
                open(validatedPath).use { input -> copyBounded(input, output, limits.maxReadBytes) }
            }
        }

    /**
     * APK assets are trusted input, but they still use all-or-nothing
     * publication so callers never observe a half-copied extension.
     */
    fun publishTrustedDirectory(destination: Path, populate: (Path) -> Unit) = failClosed {
        publishDirectory(destination, populate)
    }

    private fun <T> withArchive(source: Path, limits: Limits, block: (ValidatedArchive) -> T): T {
        val sourceAttributes = source.attributesNoFollow()
        rejectUnless(
            !sourceAttributes.isSymbolicLink &&
                sourceAttributes.isRegularFile &&
                sourceAttributes.size() in 1L..limits.maxArchiveBytes,
        )
        FileChannel.open(
            source,
            StandardOpenOption.READ,
            LinkOption.NOFOLLOW_LINKS,
        ).use { channel ->
            rejectUnless(channel.size() == sourceAttributes.size())
            rejectUnless(
                ExtensionZipContainerGate.accepts(
                    channel = channel,
                    archiveBytes = sourceAttributes.size(),
                    maxEntries = limits.maxEntries,
                    maxNameBytes = limits.maxPathBytes,
                ),
            )
            ZipFile.builder()
                .setSeekableByteChannel(channel)
                .setCharset(StandardCharsets.UTF_8)
                .setUseUnicodeExtraFields(false)
                .setIgnoreLocalFileHeader(true)
                .get()
                .use { zipFile -> return block(inspect(zipFile, sourceAttributes.size(), limits)) }
        }
    }

    private fun inspect(zipFile: ZipFile, archiveBytes: Long, limits: Limits): ValidatedArchive {
        val entries = LinkedHashMap<String, ValidatedEntry>()
        val requiredDirectories = HashSet<String>()
        var declaredCompressedBytes = 0L
        var declaredExpandedBytes = 0L
        val zipEntries = zipFile.entries
        while (zipEntries.hasMoreElements()) {
            ensureNotInterrupted()
            rejectUnless(entries.size < limits.maxEntries)
            val zipEntry = zipEntries.nextElement()
            val validated = validateEntry(zipFile, zipEntry, limits)
            rejectUnless(entries.put(validated.path, validated) == null)

            val segments = validated.path.split('/')
            var parent = ""
            for (index in 0 until segments.lastIndex) {
                parent = if (parent.isEmpty()) segments[index] else "$parent/${segments[index]}"
                rejectUnless(entries[parent]?.kind != EntryKind.FILE)
                requiredDirectories += parent
            }
            if (validated.kind == EntryKind.FILE) {
                rejectUnless(validated.path !in requiredDirectories)
            } else {
                requiredDirectories += validated.path
            }

            rejectUnless(validated.compressedSize <= archiveBytes - declaredCompressedBytes)
            rejectUnless(validated.size <= limits.maxExpandedBytes - declaredExpandedBytes)
            declaredCompressedBytes += validated.compressedSize
            declaredExpandedBytes += validated.size
        }
        return ValidatedArchive(zipFile, entries, declaredExpandedBytes, limits.maxExpandedBytes)
    }

    private fun validateEntry(zipFile: ZipFile, zipEntry: ZipArchiveEntry, limits: Limits): ValidatedEntry {
        val kind = zipEntry.entryKind()
        val rawPath = zipEntry.name
        val path = validatePath(rawPath, kind, limits)
        val rawName = zipEntry.rawName
        rejectUnless(rawName != null && rawName.contentEquals(rawPath.toByteArray(StandardCharsets.UTF_8)))
        rejectUnless(
            zipEntry.diskNumberStart == 0L &&
                !zipEntry.generalPurposeBit.usesEncryption() &&
                !zipEntry.generalPurposeBit.usesStrongEncryption() &&
                zipEntry.method != ZipMethod.AES_ENCRYPTED.code &&
                zipEntry.method in SUPPORTED_METHODS &&
                zipFile.canReadEntryData(zipEntry),
        )

        val size = zipEntry.size
        val compressedSize = zipEntry.compressedSize
        val crc = zipEntry.crc
        rejectUnless(
            size in 0L..limits.maxEntryBytes &&
                compressedSize in 0L..limits.maxArchiveBytes &&
                crc in 0L..MAX_CRC32,
        )
        if (kind == EntryKind.DIRECTORY) {
            rejectUnless(size == 0L && crc == 0L)
        } else if (zipEntry.method == ZipMethod.STORED.code) {
            rejectUnless(compressedSize == size)
        }
        return ValidatedEntry(zipEntry, path, kind, size, compressedSize, crc)
    }

    private fun ValidatedArchive.readText(path: String, maxReadBytes: Long): String {
        val entry = entries[path] ?: throw BoundaryFailure()
        rejectUnless(entry.kind == EntryKind.FILE && entry.size <= maxReadBytes)
        return readUtf8(minOf(entry.size, READ_BUFFER_BYTES.toLong()).toInt()) { output ->
            ArchiveReader(zipFile, maxReadBytes).copyAndVerify(entry, output)
        }
    }

    private inline fun readUtf8(initialSize: Int, write: (OutputStream) -> Unit): String {
        val bytes = ByteArrayOutputStream(initialSize).use { output ->
            write(output)
            output.toByteArray()
        }
        ensureNotInterrupted()
        return decodeStrictUtf8(bytes)
    }

    private fun validatePath(rawPath: String, kind: EntryKind, limits: Limits): String {
        parsePortablePathSegments(
            rawPath = rawPath,
            maxPathBytes = limits.maxPathBytes,
            maxSegmentBytes = limits.maxSegmentBytes,
            directory = kind == EntryKind.DIRECTORY,
            maxDepth = limits.maxDepth,
        ) ?: throw BoundaryFailure()
        return if (kind == EntryKind.DIRECTORY) rawPath.removeSuffix("/") else rawPath
    }

    private fun ValidatedArchive.extractTo(destination: Path) = publishDirectory(destination) { staging ->
        val reader = ArchiveReader(zipFile, maxExpandedBytes)
        for (entry in entries.values) {
            ensureNotInterrupted()
            when (entry.kind) {
                EntryKind.DIRECTORY -> {
                    ensureDirectory(staging, entry.path)
                    reader.copyAndVerify(entry, DISCARDING_OUTPUT)
                }

                EntryKind.FILE -> {
                    val parentPath = entry.path.substringBeforeLast('/', missingDelimiterValue = "")
                    val parent = if (parentPath.isEmpty()) staging else ensureDirectory(staging, parentPath)
                    Files.newOutputStream(
                        parent.resolve(entry.path.substringAfterLast('/')),
                        StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE,
                        LinkOption.NOFOLLOW_LINKS,
                    ).use { output ->
                        reader.copyAndVerify(entry, output)
                    }
                }
            }
        }
    }

    /** A single text read or extraction owns its buffer and remaining expanded-byte budget. */
    private class ArchiveReader(private val zipFile: ZipFile, private var remainingBytes: Long) {
        private val buffer = ByteArray(READ_BUFFER_BYTES)

        fun copyAndVerify(entry: ValidatedEntry, output: OutputStream) {
            zipFile.getInputStream(entry.zipEntry).use { input ->
                val crc = CRC32()
                val actualBytes = consumeBounded(input, entry.size, buffer) { readBytes ->
                    rejectUnless(readBytes.toLong() <= remainingBytes)
                    remainingBytes -= readBytes
                    output.write(buffer, 0, readBytes)
                    crc.update(buffer, 0, readBytes)
                }
                rejectUnless(actualBytes == entry.size && crc.value == entry.crc)
            }
        }
    }

    private fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long) {
        val buffer = ByteArray(READ_BUFFER_BYTES)
        consumeBounded(input, maxBytes, buffer) { readBytes -> output.write(buffer, 0, readBytes) }
    }

    private inline fun consumeBounded(
        input: InputStream,
        maxBytes: Long,
        buffer: ByteArray,
        onChunk: (Int) -> Unit,
    ): Long {
        var copiedBytes = 0L
        while (true) {
            ensureNotInterrupted()
            val readBytes = input.read(buffer)
            if (readBytes < 0) break
            rejectUnless(readBytes > 0 && readBytes.toLong() <= maxBytes - copiedBytes)
            onChunk(readBytes)
            copiedBytes += readBytes
        }
        return copiedBytes
    }

    private fun publishDirectory(destination: Path, populate: (Path) -> Unit) {
        ensureNotInterrupted()
        val target = destination.toAbsolutePath().normalize()
        val parent = target.parent ?: throw BoundaryFailure()
        val parentAttributes = parent.attributesNoFollow()
        rejectUnless(!parentAttributes.isSymbolicLink && parentAttributes.isDirectory)
        val destinationWasEmpty = inspectDestination(target)
        val staging = createPrivateStaging(parent)
        var published = false
        try {
            populate(staging)
            ensureNotInterrupted()
            if (destinationWasEmpty) {
                rejectUnless(inspectDestination(target))
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else {
                rejectUnless(Files.notExists(target, LinkOption.NOFOLLOW_LINKS))
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE)
            }
            published = true
        } finally {
            if (!published) {
                deleteTree(staging)
            }
        }
    }

    /**
     * Returns true for an existing empty destination and false when absent.
     * Existing files, links, or populated directories are never replaced.
     */
    private fun inspectDestination(destination: Path): Boolean {
        if (Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) return false
        val attributes = destination.attributesNoFollow()
        rejectUnless(!attributes.isSymbolicLink && attributes.isDirectory)
        Files.newDirectoryStream(destination).use { children ->
            rejectUnless(!children.iterator().hasNext())
        }
        return true
    }

    private fun createPrivateStaging(parent: Path): Path {
        val attributes = PosixFilePermissions.asFileAttribute(
            PosixFilePermissions.fromString("rwx------"),
        )
        return try {
            Files.createTempDirectory(parent, STAGING_PREFIX, attributes)
        } catch (_: UnsupportedOperationException) {
            Files.createTempDirectory(parent, STAGING_PREFIX)
        }
    }

    private fun ensureDirectory(root: Path, relativePath: String): Path {
        var current = root
        for (segment in relativePath.split('/')) {
            current = current.resolve(segment)
            if (Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(current)
            } else {
                val attributes = current.attributesNoFollow()
                rejectUnless(!attributes.isSymbolicLink && attributes.isDirectory)
            }
        }
        return current
    }

    private fun deleteTree(root: Path) {
        repeat(CLEANUP_ATTEMPTS) {
            if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return
            runCatching {
                Files.walkFileTree(
                    root,
                    object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            Files.deleteIfExists(file)
                            return FileVisitResult.CONTINUE
                        }

                        override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                            Files.deleteIfExists(dir)
                            return FileVisitResult.CONTINUE
                        }
                    },
                )
            }
        }
        rejectUnless(Files.notExists(root, LinkOption.NOFOLLOW_LINKS))
    }

    private inline fun <T> failClosed(block: () -> T): T = try {
        block()
    } catch (error: InterruptedException) {
        throw error
    } catch (_: ClosedByInterruptException) {
        throw InterruptedException()
    } catch (error: ExtensionImportLimitException) {
        throw error
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        throw BoundaryFailure()
    }

    private fun rejectUnless(condition: Boolean) {
        if (!condition) throw BoundaryFailure()
    }

    private fun ensureNotInterrupted() {
        if (Thread.interrupted()) throw InterruptedException()
    }

    private class BoundaryFailure : IllegalStateException(FAILURE_MESSAGE)

    private class ValidatedArchive(
        val zipFile: ZipFile,
        val entries: Map<String, ValidatedEntry>,
        val expandedBytes: Long,
        val maxExpandedBytes: Long,
    )

    private class ValidatedEntry(
        val zipEntry: ZipArchiveEntry,
        val path: String,
        val kind: EntryKind,
        val size: Long,
        val compressedSize: Long,
        val crc: Long,
    ) {
        override fun toString(): String = "ValidatedEntry(kind=$kind, size=$size)"
    }

    private enum class EntryKind {
        DIRECTORY,
        FILE,
    }

    private fun ZipArchiveEntry.entryKind(): EntryKind {
        if (platform != ZipArchiveEntry.PLATFORM_UNIX) {
            return if (isDirectory) EntryKind.DIRECTORY else EntryKind.FILE
        }
        return when (unixMode and UnixStat.FILE_TYPE_FLAG) {
            UnixStat.FILE_FLAG -> EntryKind.FILE
            UnixStat.DIR_FLAG -> EntryKind.DIRECTORY
            0 -> if (isDirectory) EntryKind.DIRECTORY else EntryKind.FILE
            else -> throw BoundaryFailure()
        }
    }

    private fun Path.attributesNoFollow(): BasicFileAttributes =
        Files.readAttributes(this, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)

    private const val READ_BUFFER_BYTES = 16 * 1_024
    private const val CLEANUP_ATTEMPTS = 2
    private const val MAX_CRC32 = 0xffff_ffffL
    private const val FAILURE_MESSAGE = "Extension data is invalid or exceeds safety limits."
    private const val STAGING_PREFIX = ".extension-stage-"
    private val SUPPORTED_METHODS = setOf(ZipMethod.STORED.code, ZipMethod.DEFLATED.code)
    private val DISCARDING_OUTPUT = object : OutputStream() {
        override fun write(byte: Int) = Unit

        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
    }
}

private fun decodeStrictUtf8(bytes: ByteArray): String = StandardCharsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT)
    .onUnmappableCharacter(CodingErrorAction.REPORT)
    .decode(ByteBuffer.wrap(bytes))
    .toString()
