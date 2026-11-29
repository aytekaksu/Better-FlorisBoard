/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider;

import android.content.Context;
import android.os.Bundle;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Small file-backed state shared by the fixture's separate provider processes.
 */
final class ClipboardExternalMediaTestStateStore {
    private static final int RETAINED_GENERATION_COUNT = 4;
    private static final String BLOCKING_ENTERED = "blocking-entered";
    private static final String PREFIX_WRITTEN = "prefix-written";
    private static final String PREFIX_COMPLETED = "prefix-completed";
    private static final String DELAYED_COMPLETED = "delayed-completed";
    private static final String CANCELLATION_OBSERVED = "cancellation-observed";
    private static final String RELEASED = "released";
    private static final String OPEN_COUNT = "open-count";
    private static final String MIME_TYPE_QUERY_COUNT = "mime-type-query-count";
    private static final String DISPLAY_NAME_QUERY_COUNT = "display-name-query-count";
    private static final String BLOCKING_CALLER_PID = "blocking-caller-pid";
    private static final String BLOCKING_CALLER_UID = "blocking-caller-uid";
    private static final String HEALTHY_CALLER_PID = "healthy-caller-pid";
    private static final String HEALTHY_CALLER_UID = "healthy-caller-uid";
    private static final Object PROCESS_IO_LOCK = new Object();

    private final File root;
    private final File currentGenerationFile;

    ClipboardExternalMediaTestStateStore(Context context) {
        root = new File(context.getFilesDir(), "clipboard-external-media-test-state");
        currentGenerationFile = new File(root, "current-generation");
    }

    long currentGeneration() {
        return withStateFile(currentGenerationFile, this::readOrInitializeGeneration);
    }

    long reset() {
        return withStateFile(currentGenerationFile, (current, channel) -> {
            long previous = readOrInitializeGeneration(current, channel);
            long next = previous == Long.MAX_VALUE ? 1L : previous + 1L;
            ensureDirectory(generationDirectory(next));
            writeLong(current, channel, next);
            pruneOldGenerationDirectories(next);
            return next;
        });
    }

    void releaseCurrent() {
        withStateFile(currentGenerationFile, (current, channel) -> {
            createMarker(readOrInitializeGeneration(current, channel), RELEASED);
            return null;
        });
    }

    Bundle currentStatus() {
        return withStateFile(currentGenerationFile, (current, channel) -> {
            long generation = readOrInitializeGeneration(current, channel);
            Bundle status = new Bundle();
            putMarker(status, generation, BLOCKING_ENTERED);
            putMarker(status, generation, PREFIX_WRITTEN);
            putMarker(status, generation, PREFIX_COMPLETED);
            status.putBoolean(
                "delayed_active",
                markerFile(generation, BLOCKING_ENTERED).isFile()
                    && !markerFile(generation, DELAYED_COMPLETED).isFile()
            );
            putMarker(status, generation, CANCELLATION_OBSERVED);
            putReading(status, generation, OPEN_COUNT, 0);
            putReading(status, generation, MIME_TYPE_QUERY_COUNT, 0);
            putReading(status, generation, DISPLAY_NAME_QUERY_COUNT, 0);
            putReading(status, generation, BLOCKING_CALLER_PID, -1);
            putReading(status, generation, BLOCKING_CALLER_UID, -1);
            putReading(status, generation, HEALTHY_CALLER_PID, -1);
            putReading(status, generation, HEALTHY_CALLER_UID, -1);
            return status;
        });
    }

    private void putMarker(Bundle status, long generation, String name) {
        status.putBoolean(statusKey(name), markerFile(generation, name).isFile());
    }

    private void putReading(Bundle status, long generation, String name, int minimum) throws IOException {
        int reading = withLockedFile(counterFile(generation, name), (file, channel) -> {
            long value = readLong(file, minimum);
            if (value < minimum || value > Integer.MAX_VALUE) {
                throw new IOException();
            }
            return (int) value;
        });
        status.putInt(statusKey(name), reading);
    }

    private static String statusKey(String name) {
        return name.replace('-', '_');
    }

    void markBlockingEntered(long generation) {
        mark(generation, BLOCKING_ENTERED);
    }

    void markPrefixWritten(long generation) {
        mark(generation, PREFIX_WRITTEN);
    }

    void markPrefixCompleted(long generation) {
        mark(generation, PREFIX_COMPLETED);
    }

    void markCancellationObserved(long generation) {
        mark(generation, CANCELLATION_OBSERVED);
    }

    void markDelayedCompleted(long generation) {
        mark(generation, DELAYED_COMPLETED);
    }

    boolean shouldRelease(long generation) {
        return markerFile(generation, RELEASED).isFile()
            || currentGeneration() != generation;
    }

    void incrementOpenCount(long generation) {
        incrementCounter(generation, OPEN_COUNT);
    }

    void incrementMimeTypeQueryCount(long generation) {
        incrementCounter(generation, MIME_TYPE_QUERY_COUNT);
    }

    void incrementDisplayNameQueryCount(long generation) {
        incrementCounter(generation, DISPLAY_NAME_QUERY_COUNT);
    }

    void recordBlockingCaller(long generation, int pid, int uid) {
        synchronized (PROCESS_IO_LOCK) {
            recordObservation(generation, BLOCKING_CALLER_PID, pid, true);
            recordObservation(generation, BLOCKING_CALLER_UID, uid, true);
        }
    }

    void recordHealthyCaller(long generation, int pid, int uid) {
        synchronized (PROCESS_IO_LOCK) {
            recordObservation(generation, HEALTHY_CALLER_PID, pid, false);
            recordObservation(generation, HEALTHY_CALLER_UID, uid, false);
        }
    }

    private void mark(long generation, String name) {
        synchronized (PROCESS_IO_LOCK) {
            try {
                createMarker(generation, name);
            } catch (IOException error) {
                throw unavailable();
            }
        }
    }

    private void createMarker(long generation, String name) throws IOException {
        File marker = markerFile(generation, name);
        ensureDirectory(marker.getParentFile());
        if (!marker.createNewFile() && !marker.isFile()) {
            throw new IOException();
        }
    }

    private void incrementCounter(long generation, String name) {
        withStateFile(counterFile(generation, name), (file, channel) -> {
            long previous = readLong(file, 0L);
            if (previous >= Integer.MAX_VALUE) {
                throw unavailable();
            }
            writeLong(file, channel, previous + 1L);
            return null;
        });
    }

    private void recordObservation(
        long generation,
        String name,
        int observation,
        boolean keepFirst
    ) {
        if (observation <= 0) {
            throw unavailable();
        }
        withStateFile(counterFile(generation, name), (file, channel) -> {
            if (!keepFirst || readLong(file, 0L) <= 0L) {
                writeLong(file, channel, observation);
            }
            return null;
        });
    }

    private interface LockedFileAction<T> {
        T run(RandomAccessFile file, FileChannel channel) throws IOException;
    }

    private static <T> T withStateFile(File file, LockedFileAction<T> action) {
        synchronized (PROCESS_IO_LOCK) {
            try {
                return withLockedFile(file, action);
            } catch (IOException error) {
                throw unavailable();
            }
        }
    }

    private static <T> T withLockedFile(File file, LockedFileAction<T> action) throws IOException {
        ensureDirectory(file.getParentFile());
        try (
            RandomAccessFile value = new RandomAccessFile(file, "rw");
            FileChannel channel = value.getChannel();
            FileLock ignored = channel.lock()
        ) {
            return action.run(value, channel);
        }
    }

    private long readOrInitializeGeneration(
        RandomAccessFile current,
        FileChannel channel
    ) throws IOException {
        long generation = readLong(current, 0L);
        if (generation <= 0L) {
            generation = 1L;
            ensureDirectory(generationDirectory(generation));
            writeLong(current, channel, generation);
        } else {
            ensureDirectory(generationDirectory(generation));
        }
        return generation;
    }

    private static long readLong(RandomAccessFile file, long fallback) throws IOException {
        if (file.length() != Long.BYTES) {
            return fallback;
        }
        file.seek(0L);
        return file.readLong();
    }

    private static void writeLong(
        RandomAccessFile file,
        FileChannel channel,
        long value
    ) throws IOException {
        file.seek(0L);
        file.writeLong(value);
        file.setLength(Long.BYTES);
        channel.force(true);
    }

    private File markerFile(long generation, String name) {
        return new File(generationDirectory(generation), name + ".marker");
    }

    private File counterFile(long generation, String name) {
        return new File(generationDirectory(generation), name + ".counter");
    }

    private File generationDirectory(long generation) {
        return new File(root, "generation-" + generation);
    }

    private void pruneOldGenerationDirectories(long currentGeneration) {
        File[] entries;
        try {
            entries = root.listFiles();
        } catch (SecurityException ignored) {
            return;
        }
        if (entries == null) {
            return;
        }
        for (File entry : entries) {
            long generation = parseGenerationDirectory(entry.getName());
            if (
                generation <= 0L
                    || generationAge(generation, currentGeneration) < RETAINED_GENERATION_COUNT
            ) {
                continue;
            }
            deleteTreeBestEffort(entry.toPath());
        }
    }

    private static long parseGenerationDirectory(String name) {
        String prefix = "generation-";
        if (!name.startsWith(prefix)) {
            return -1L;
        }
        try {
            long generation = Long.parseLong(name.substring(prefix.length()));
            return generation > 0L && name.equals(prefix + generation) ? generation : -1L;
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static long generationAge(long generation, long currentGeneration) {
        return currentGeneration >= generation
            ? currentGeneration - generation
            : Long.MAX_VALUE - generation + currentGeneration;
    }

    private static void deleteTreeBestEffort(Path root) {
        try {
            Files.walkFileTree(
                root,
                new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(
                        Path file,
                        BasicFileAttributes attributes
                    ) {
                        deleteBestEffort(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException error) {
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(
                        Path directory,
                        IOException error
                    ) {
                        deleteBestEffort(directory);
                        return FileVisitResult.CONTINUE;
                    }
                }
            );
        } catch (IOException | SecurityException ignored) {
            // Fixture cleanup must not mask the behavior under test.
        }
    }

    private static void deleteBestEffort(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException | SecurityException ignored) {
            // A later reset can retry files still in use by another fixture process.
        }
    }

    private static void ensureDirectory(File directory) {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw unavailable();
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("Clipboard test state is unavailable.");
    }
}
