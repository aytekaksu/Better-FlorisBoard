/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.lib.kotlin

/**
 * Matches a MIME type against [types]. Both filter parts must be nonempty, and each
 * `*` matches one or more non-whitespace characters within a part.
 *
 * Inspired by the Android [MimeTypeFilter](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/core/java/android/content/MimeTypeFilter.java)
 */
class MimeTypeFilter internal constructor(val types: List<String>) {
    private val filters = types.map { filter ->
        val parts = filter.split('/')
        require(parts.size == 2) {
            "Ill-formatted MIME type filter '$filter'. Must be type/subtype."
        }
        val (type, subtype) = parts
        require(type.isNotEmpty() && subtype.isNotEmpty()) {
            "Ill-formatted MIME type filter '$filter'. Type or subtype empty."
        }
        type.toMimeTypePartRegex() to subtype.toMimeTypePartRegex()
    }

    /** Null, missing, or extra MIME parts do not match. */
    fun matches(mimeType: String?): Boolean {
        if (mimeType.isNullOrEmpty()) return false
        val parts = mimeType.split('/')
        if (parts.size != 2) return false
        val (type, subtype) = parts
        if (type.isEmpty() || subtype.isEmpty()) return false
        return filters.any { (typeFilter, subtypeFilter) ->
            typeFilter.matches(type) && subtypeFilter.matches(subtype)
        }
    }
}

private fun String.toMimeTypePartRegex(): Regex =
    split('*').joinToString("""[^\s]+""", transform = Regex::escape).toRegex()

fun mimeTypeFilterOf(vararg filterTypes: String): MimeTypeFilter = MimeTypeFilter(filterTypes.toList())
