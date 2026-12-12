/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.lib.snygg.value

/** A typed stylesheet property. Its encoder can accept aliases but writes one canonical form. */
interface SnyggValue {
    fun encoder(): SnyggValueEncoder
}

@Suppress("NOTHING_TO_INLINE")
inline fun SnyggValue.isUndefined(): Boolean = this is SnyggUndefinedValue

/** Shared codec for stylesheet keywords with singleton values. */
sealed class SnyggKeywordValue(private val keyword: String) : SnyggValue, SnyggValueEncoder {
    override val spec = SnyggValueSpec {
        keywords(id = keyword, keywords = listOf(keyword))
    }

    override fun defaultValue() = this

    override fun serialize(v: SnyggValue) = runCatching { keyword }

    override fun deserialize(v: String) = runCatching<SnyggValue> {
        check(v.trim() == keyword)
        this
    }

    override fun encoder() = this
}

/** An explicit request to use the parent's value. The editor and saved stylesheet retain it. */
object SnyggInheritValue : SnyggKeywordValue("inherit")

/** Placeholder for an unset value. It never appears in a saved stylesheet. */
object SnyggUndefinedValue : SnyggKeywordValue("undefined") {
    override fun serialize(v: SnyggValue) = runCatching<String> {
        error("Undefined is not meant to be serialized")
    }

    override fun deserialize(v: String) = runCatching<SnyggValue> {
        error("Undefined is not meant to be deserialized")
    }
}

object SnyggYesValue : SnyggKeywordValue("yes")

object SnyggNoValue : SnyggKeywordValue("no")
