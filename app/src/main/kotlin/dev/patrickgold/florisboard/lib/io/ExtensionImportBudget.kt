/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.lib.io

import java.io.Closeable

private const val EXTENSION_IMPORT_MEBIBYTE = 1_024 * 1_024
private const val EXTENSION_IMPORT_FAILURE = "Extension selection exceeds workspace limits."

internal class ExtensionImportLimitException : IllegalStateException(EXTENSION_IMPORT_FAILURE)

/**
 * One workspace-wide quota shared by every selected extension.
 *
 * Closing an uncommitted admission rolls its reservations back. Completed
 * provider-copy attempts commit their work even when archive or manifest
 * validation rejects the input; cancellation and workspace-aborting failures
 * leave the admission uncommitted.
 */
internal class ExtensionImportBudget(private val limits: Limits = Limits.Default) {
    internal class Limits(
        val maxInputs: Int,
        val maxSourceBytes: Long,
        val maxExpandedBytes: Long,
        val maxEntries: Int,
    ) {
        init {
            require(maxInputs >= 0)
            require(maxSourceBytes >= 0L)
            require(maxExpandedBytes >= 0L)
            require(maxEntries >= 0)
        }

        companion object {
            val Default = Limits(
                maxInputs = 64,
                maxSourceBytes = 256L * EXTENSION_IMPORT_MEBIBYTE,
                maxExpandedBytes = 512L * EXTENSION_IMPORT_MEBIBYTE,
                maxEntries = 16_384,
            )
        }
    }

    internal class Usage(val inputs: Int, val sourceBytes: Long, val expandedBytes: Long, val entries: Int)

    private var inputs = 0
    private var totalSourceBytes = 0L
    private var totalExpandedBytes = 0L
    private var totalEntries = 0

    @Synchronized
    fun beginInput(): Admission {
        ensureWithinLimit(1, limits.maxInputs - inputs)
        inputs++
        return Admission()
    }

    @Synchronized
    fun usage(): Usage = Usage(inputs, totalSourceBytes, totalExpandedBytes, totalEntries)

    internal inner class Admission : Closeable {
        private var state = AdmissionState.OPEN
        private var sourceBytes = 0L
        private var expandedBytes = 0L
        private var entries = 0
        private var hasArchiveReservation = false
        private var hasSourceCharge = false

        private inline fun <T> whileOpen(block: () -> T): T = synchronized(this@ExtensionImportBudget) {
            rejectUnless(state == AdmissionState.OPEN)
            block()
        }

        fun addSourceBytes(byteCount: Int) = whileOpen {
            ensureWithinLimit(byteCount.toLong(), limits.maxSourceBytes - totalSourceBytes)
            totalSourceBytes += byteCount
            sourceBytes += byteCount
            hasSourceCharge = true
        }

        fun remainingSourceBytes(): Long = whileOpen { limits.maxSourceBytes - totalSourceBytes }

        fun reserveArchive(expandedBytes: Long, entries: Int) = whileOpen {
            rejectUnless(!hasArchiveReservation)
            ensureWithinLimit(expandedBytes, limits.maxExpandedBytes - totalExpandedBytes)
            ensureWithinLimit(entries, limits.maxEntries - totalEntries)
            totalExpandedBytes += expandedBytes
            totalEntries += entries
            this.expandedBytes = expandedBytes
            this.entries = entries
            hasArchiveReservation = true
        }

        fun commit() = whileOpen {
            rejectUnless(hasArchiveReservation)
            state = AdmissionState.COMMITTED
        }

        /** Retains completed provider-copy work even when archive validation rejects the input. */
        fun commitAttempt() = whileOpen {
            rejectUnless(hasSourceCharge)
            state = AdmissionState.COMMITTED
        }

        override fun close() = synchronized(this@ExtensionImportBudget) {
            if (state != AdmissionState.OPEN) return@synchronized
            inputs--
            totalSourceBytes -= sourceBytes
            totalExpandedBytes -= expandedBytes
            totalEntries -= entries
            state = AdmissionState.CLOSED
        }

        override fun toString(): String = "ExtensionImportAdmission(state=$state, sourceBytes=$sourceBytes, " +
            "expandedBytes=$expandedBytes, entries=$entries)"
    }

    private enum class AdmissionState {
        OPEN,
        COMMITTED,
        CLOSED,
    }

    private companion object {
        fun ensureWithinLimit(requested: Int, remaining: Int) = rejectUnless(requested >= 0 && requested <= remaining)

        fun ensureWithinLimit(requested: Long, remaining: Long) =
            rejectUnless(requested >= 0L && requested <= remaining)

        fun rejectUnless(condition: Boolean) {
            if (!condition) throw ExtensionImportLimitException()
        }
    }
}
