/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.autocorrect.api

import java.io.File
import org.junit.Assert.assertEquals

internal fun Class<*>.assertApiSnapshot(name: String, actual: String, message: String) {
    fun write(property: String): Boolean {
        val directory = System.getProperty(property) ?: return false
        File(directory).mkdirs()
        File(directory, name).writeText("$actual\n")
        return true
    }

    write("autocorrect.api.reportDir")
    if (write("autocorrect.api.snapshotDir")) return
    val expected = requireNotNull(getResource("/api/$name")) {
        "Missing src/test/resources/api/$name"
    }.readText().trimEnd()
    assertEquals(message, expected, actual)
}
