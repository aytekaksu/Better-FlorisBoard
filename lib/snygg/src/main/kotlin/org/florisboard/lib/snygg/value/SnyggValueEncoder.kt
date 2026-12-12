/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.lib.snygg.value

import org.florisboard.lib.kotlin.getKeyByValue

/**
 * Reads and writes a stylesheet value. Encoders usually live on the value's companion object
 * so a property can list supported types by name. Both operations report failures through [Result].
 */
interface SnyggValueEncoder {
    /** The canonical format for reading and writing. */
    val spec: SnyggValueSpec

    /** Other formats accepted only when reading. */
    val alternativeSpecs: List<SnyggValueSpec>
        get() = emptyList()

    /** The editor's starting value when the user selects this type. */
    fun defaultValue(): SnyggValue

    fun serialize(v: SnyggValue): Result<String>

    fun deserialize(v: String): Result<SnyggValue>
}

internal inline fun <reified T : SnyggValue> SnyggValueEncoder.encodeValue(
    value: SnyggValue,
    arguments: T.() -> SnyggIdToValueMap = { snyggIdToValueMapOf() },
) = runCatching<String> {
    require(value is T)
    spec.pack(value.arguments())
}

internal fun SnyggValueEncoder.decodeValue(value: String, construct: SnyggIdToValueMap.() -> SnyggValue) =
    runCatching<SnyggValue> {
        val arguments = snyggIdToValueMapOf()
        spec.parse(value, arguments)
        arguments.construct()
    }

abstract class SnyggEnumLikeValueEncoder<V> internal constructor(
    val serializationId: String,
    val serializationMapping: Map<String, V>,
    val default: V,
    val construct: (V) -> SnyggValue,
    val destruct: (SnyggValue) -> V,
) : SnyggValueEncoder {
    final override val spec = SnyggValueSpec {
        keywords(serializationId, serializationMapping.keys.toList())
    }

    final override fun defaultValue() = construct(default)

    final override fun serialize(v: SnyggValue) = runCatching<String> {
        val keyword = serializationMapping.getKeyByValue(destruct(v))
        spec.pack(snyggIdToValueMapOf(serializationId to keyword))
    }

    final override fun deserialize(v: String) = decodeValue(v) {
        construct(serializationMapping.getValue(getString(serializationId)))
    }
}
