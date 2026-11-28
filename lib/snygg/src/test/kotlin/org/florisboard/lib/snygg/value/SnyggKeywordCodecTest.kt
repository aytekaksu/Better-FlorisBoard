/*
 * Copyright (C) 2025-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: consolidate font and text codec fixtures.
 */

package org.florisboard.lib.snygg.value

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import org.junit.jupiter.api.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SnyggKeywordCodecTest {
    private data class CodecCase(
        val encoder: SnyggValueEncoder,
        val default: SnyggValue,
        val canonical: List<Pair<String, SnyggValue>>,
        val aliases: List<Pair<String, SnyggValue>> = emptyList(),
    ) {
        val name = default.javaClass.simpleName
    }

    private val cases = listOf(
        CodecCase(
            encoder = SnyggFontStyleValue,
            default = SnyggFontStyleValue(FontStyle.Normal),
            canonical = listOf(
                "normal" to SnyggFontStyleValue(FontStyle.Normal),
                "italic" to SnyggFontStyleValue(FontStyle.Italic),
            ),
        ),
        CodecCase(
            encoder = SnyggFontWeightValue,
            default = SnyggFontWeightValue(FontWeight(400)),
            canonical = listOf(
                "thin" to SnyggFontWeightValue(FontWeight(100)),
                "extra-light" to SnyggFontWeightValue(FontWeight(200)),
                "light" to SnyggFontWeightValue(FontWeight(300)),
                "normal" to SnyggFontWeightValue(FontWeight(400)),
                "medium" to SnyggFontWeightValue(FontWeight(500)),
                "semi-bold" to SnyggFontWeightValue(FontWeight(600)),
                "bold" to SnyggFontWeightValue(FontWeight(700)),
                "extra-bold" to SnyggFontWeightValue(FontWeight(800)),
                "black" to SnyggFontWeightValue(FontWeight(900)),
            ),
            aliases = listOf(
                "100" to SnyggFontWeightValue(FontWeight(100)),
                "200" to SnyggFontWeightValue(FontWeight(200)),
                "300" to SnyggFontWeightValue(FontWeight(300)),
                "400" to SnyggFontWeightValue(FontWeight(400)),
                "500" to SnyggFontWeightValue(FontWeight(500)),
                "600" to SnyggFontWeightValue(FontWeight(600)),
                "700" to SnyggFontWeightValue(FontWeight(700)),
                "800" to SnyggFontWeightValue(FontWeight(800)),
                "900" to SnyggFontWeightValue(FontWeight(900)),
            ),
        ),
        CodecCase(
            encoder = SnyggTextAlignValue,
            default = SnyggTextAlignValue(TextAlign.Left),
            canonical = listOf(
                "left" to SnyggTextAlignValue(TextAlign.Left),
                "right" to SnyggTextAlignValue(TextAlign.Right),
                "center" to SnyggTextAlignValue(TextAlign.Center),
                "justify" to SnyggTextAlignValue(TextAlign.Justify),
                "start" to SnyggTextAlignValue(TextAlign.Start),
                "end" to SnyggTextAlignValue(TextAlign.End),
            ),
        ),
        CodecCase(
            encoder = SnyggTextDecorationLineValue,
            default = SnyggTextDecorationLineValue(TextDecoration.None),
            canonical = listOf(
                "none" to SnyggTextDecorationLineValue(TextDecoration.None),
                "underline" to SnyggTextDecorationLineValue(TextDecoration.Underline),
                "line-through" to SnyggTextDecorationLineValue(TextDecoration.LineThrough),
            ),
        ),
        CodecCase(
            encoder = SnyggTextOverflowValue,
            default = SnyggTextOverflowValue(TextOverflow.Clip),
            canonical = listOf(
                "clip" to SnyggTextOverflowValue(TextOverflow.Clip),
                "ellipsis" to SnyggTextOverflowValue(TextOverflow.Ellipsis),
                "visible" to SnyggTextOverflowValue(TextOverflow.Visible),
            ),
        ),
    )

    @Test
    fun `use the expected default for each codec`() {
        assertAll(
            cases.map { case ->
                { assertEquals(case.default, case.encoder.defaultValue(), case.name) }
            },
        )
    }

    @Test
    fun `decode canonical keywords and numeric aliases`() {
        assertCases({ it.canonical + it.aliases }) { case, (raw, expected) ->
            assertEquals(expected, case.encoder.deserialize(raw).getOrNull(), "${case.name}: decode $raw")
        }
    }

    @Test
    fun `encode using canonical keywords`() {
        assertCases({ it.canonical }) { case, (expected, value) ->
            assertEquals(expected, case.encoder.serialize(value).getOrNull(), "${case.name}: encode $value")
        }
    }

    @Test
    fun `reject unknown keywords`() {
        assertCases({ listOf("invalid", "monospaced", "level 3000") }) { case, raw ->
            assertTrue(case.encoder.deserialize(raw).isFailure, "${case.name}: reject $raw")
        }
    }

    @Test
    fun `reject values with the wrong type`() {
        assertCases({ listOf(SnyggDefinedVarValue("shenanigans"), SnyggUndefinedValue) }) { case, value ->
            assertTrue(case.encoder.serialize(value).isFailure, "${case.name}: reject $value")
        }
    }

    private fun <T> assertCases(inputs: (CodecCase) -> List<T>, verify: (CodecCase, T) -> Unit) {
        assertAll(cases.flatMap { case -> inputs(case).map { input -> { verify(case, input) } } })
    }
}
