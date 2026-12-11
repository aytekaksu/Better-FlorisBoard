/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider;

import android.content.Context;
import android.os.Bundle;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

/** Current-generation observations shared by the two fixture processes. */
final class ClipboardExternalMediaTestStateStore {
    private enum Kind {
        FLAG, COUNT, CALLER
    }

    private enum Field {
        BLOCKING_ENTERED("blocking_entered", Kind.FLAG),
        PREFIX_WRITTEN("prefix_written", Kind.FLAG),
        PREFIX_COMPLETED("prefix_completed", Kind.FLAG),
        DELAYED_COMPLETED(null, Kind.FLAG),
        CANCELLATION_OBSERVED("cancellation_observed", Kind.FLAG),
        RELEASED(null, Kind.FLAG),
        OPEN_COUNT("open_count", Kind.COUNT),
        MIME_TYPE_QUERY_COUNT("mime_type_query_count", Kind.COUNT),
        DISPLAY_NAME_QUERY_COUNT("display_name_query_count", Kind.COUNT),
        BLOCKING_CALLER_PID("blocking_caller_pid", Kind.CALLER),
        BLOCKING_CALLER_UID("blocking_caller_uid", Kind.CALLER),
        HEALTHY_CALLER_PID("healthy_caller_pid", Kind.CALLER),
        HEALTHY_CALLER_UID("healthy_caller_uid", Kind.CALLER);

        private final String key;
        private final Kind kind;

        Field(String key, Kind kind) {
            this.key = key;
            this.kind = kind;
        }

        private boolean isValid(int value) {
            if (kind == Kind.FLAG) return value == 0 || value == 1;
            return kind == Kind.CALLER ? value == -1 || value > 0 : value >= 0;
        }
    }

    private static final Field[] FIELDS = Field.values();
    private static final Object PROCESS_IO_LOCK = new Object();

    private final File currentGenerationFile;
    private final File observations;
    private final File pendingObservations;

    ClipboardExternalMediaTestStateStore(Context context) {
        File root = new File(context.getFilesDir(), "clipboard-external-media-test-state");
        currentGenerationFile = new File(root, "current-generation");
        observations = new File(root, "current-observations");
        pendingObservations = new File(root, "current-observations.new");
    }

    long currentGeneration() {
        return locked(this::generation);
    }

    long reset() {
        return locked(file -> {
            long previous = generation(file);
            long next = previous == Long.MAX_VALUE ? 1L : previous + 1L;
            // A reused generation must not match a surviving observation record.
            if (next == 1L) Files.deleteIfExists(observations.toPath());
            return writeGeneration(file, next);
        });
    }

    void releaseCurrent() {
        update(null, values -> values[Field.RELEASED.ordinal()] = 1);
    }

    Bundle currentStatus() {
        return locked(file -> {
            int[] values = readObservations(generation(file));
            Bundle status = new Bundle();
            for (Field field : FIELDS) {
                if (field.key == null) continue;
                int value = values[field.ordinal()];
                if (field.kind == Kind.FLAG) status.putBoolean(field.key, value != 0);
                else status.putInt(field.key, value);
            }
            status.putBoolean("delayed_active",
                values[Field.BLOCKING_ENTERED.ordinal()] != 0 && values[Field.DELAYED_COMPLETED.ordinal()] == 0);
            return status;
        });
    }

    boolean shouldRelease(long expected) {
        return locked(file -> {
            long current = generation(file);
            return expected != current || readObservations(current)[Field.RELEASED.ordinal()] != 0;
        });
    }

    void markBlockingEntered(long generation) {
        mark(generation, Field.BLOCKING_ENTERED);
    }

    void markPrefixWritten(long generation) {
        mark(generation, Field.PREFIX_WRITTEN);
    }

    void markPrefixCompleted(long generation) {
        mark(generation, Field.PREFIX_COMPLETED);
    }

    void markCancellationObserved(long generation) {
        mark(generation, Field.CANCELLATION_OBSERVED);
    }

    void markDelayedCompleted(long generation) {
        mark(generation, Field.DELAYED_COMPLETED);
    }

    void incrementOpenCount(long generation) {
        increment(generation, Field.OPEN_COUNT);
    }

    void incrementMimeTypeQueryCount(long generation) {
        increment(generation, Field.MIME_TYPE_QUERY_COUNT);
    }

    void incrementDisplayNameQueryCount(long generation) {
        increment(generation, Field.DISPLAY_NAME_QUERY_COUNT);
    }

    void recordBlockingCaller(long generation, int pid, int uid) {
        recordCaller(generation, pid, uid, Field.BLOCKING_CALLER_PID, Field.BLOCKING_CALLER_UID, true);
    }

    void recordHealthyCaller(long generation, int pid, int uid) {
        recordCaller(generation, pid, uid, Field.HEALTHY_CALLER_PID, Field.HEALTHY_CALLER_UID, false);
    }

    private void mark(long generation, Field field) {
        update(generation, values -> values[field.ordinal()] = 1);
    }

    private void increment(long generation, Field field) {
        update(generation, values -> {
            int slot = field.ordinal();
            if (values[slot] == Integer.MAX_VALUE) throw unavailable();
            values[slot]++;
        });
    }

    private void recordCaller(long generation, int pid, int uid, Field pidField, Field uidField, boolean keepFirst) {
        if (pid <= 0 || uid <= 0) throw unavailable();
        update(generation, values -> {
            if (!keepFirst || values[pidField.ordinal()] == -1) {
                values[pidField.ordinal()] = pid;
                values[uidField.ordinal()] = uid;
            }
        });
    }

    private void update(Long expected, Consumer<int[]> change) {
        locked(file -> {
            long current = generation(file);
            if (expected != null && expected != current) return null;
            int[] values = readObservations(current);
            change.accept(values);
            writeObservations(current, values);
            return null;
        });
    }

    private int[] readObservations(long generation) throws IOException {
        int[] values = new int[FIELDS.length];
        for (Field field : FIELDS) {
            if (field.kind == Kind.CALLER) values[field.ordinal()] = -1;
        }
        try (DataInputStream input = new DataInputStream(Files.newInputStream(observations.toPath()))) {
            long storedGeneration = input.readLong();
            if (storedGeneration <= 0L) throw new IOException();
            if (storedGeneration != generation) return values;
            for (Field field : FIELDS) {
                int value = input.readInt();
                if (!field.isValid(value)) throw new IOException();
                values[field.ordinal()] = value;
            }
            if (input.read() != -1
                || !validCallerPair(values, Field.BLOCKING_CALLER_PID, Field.BLOCKING_CALLER_UID)
                || !validCallerPair(values, Field.HEALTHY_CALLER_PID, Field.HEALTHY_CALLER_UID)) {
                throw new IOException();
            }
        } catch (NoSuchFileException ignored) {
            // The current generation has not made an observation yet.
        }
        return values;
    }

    private static boolean validCallerPair(int[] values, Field pid, Field uid) {
        return (values[pid.ordinal()] == -1) == (values[uid.ordinal()] == -1);
    }

    private void writeObservations(long generation, int[] values) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(pendingObservations, "rw")) {
            file.writeLong(generation);
            for (int value : values) file.writeInt(value);
            file.setLength(file.getFilePointer());
            file.getChannel().force(true);
        }
        Files.move(pendingObservations.toPath(), observations.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private long generation(RandomAccessFile file) throws IOException {
        file.seek(0L);
        long current = file.length() == Long.BYTES ? file.readLong() : 0L;
        if (current > 0L) return current;
        Files.deleteIfExists(observations.toPath());
        return writeGeneration(file, 1L);
    }

    private static long writeGeneration(RandomAccessFile file, long generation) throws IOException {
        file.seek(0L);
        file.writeLong(generation);
        file.setLength(Long.BYTES);
        file.getChannel().force(true);
        return generation;
    }

    private interface LockedAction<T> {
        T run(RandomAccessFile file) throws IOException;
    }

    // Keep the existing generation file stable as the lock for both records.
    private <T> T locked(LockedAction<T> action) {
        synchronized (PROCESS_IO_LOCK) {
            try {
                Files.createDirectories(currentGenerationFile.getParentFile().toPath());
                try (RandomAccessFile file = new RandomAccessFile(currentGenerationFile, "rw");
                     FileLock ignored = file.getChannel().lock()) {
                    return action.run(file);
                }
            } catch (IOException | SecurityException ignored) {
                throw unavailable();
            }
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("Clipboard test state is unavailable.");
    }
}
