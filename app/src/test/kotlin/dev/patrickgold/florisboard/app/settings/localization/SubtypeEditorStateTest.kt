/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app.settings.localization

import androidx.compose.runtime.saveable.SaverScope
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.core.SubtypeNlpProviderMap
import dev.patrickgold.florisboard.ime.keyboard.LayoutType
import dev.patrickgold.florisboard.lib.FlorisLocale
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SubtypeEditorStateTest : FunSpec({
    test("unfinished draft survives save and restore") {
        val editor = SubtypeEditorState(null)
        editor.draft.value = editor.draft.value.copy(primaryLocale = FlorisLocale.from("de", "DE"))

        val restored = editor.roundTrip()

        restored.draft.value shouldBe editor.draft.value
        restored.toSubtype().isFailure shouldBe true
    }

    test("every field of a complete subtype survives save and restore") {
        val subtype = Subtype.DEFAULT.copy(
            id = 42L,
            primaryLocale = FlorisLocale.from("de", "DE"),
            secondaryLocales = listOf(FlorisLocale.from("fr", "FR")),
            nlpProviders = SubtypeNlpProviderMap(spelling = "spell.provider", suggestion = "suggest.provider"),
            punctuationRule = ExtensionComponentName("test", "punctuation"),
        )

        SubtypeEditorState(subtype).roundTrip().toSubtype().getOrThrow() shouldBe subtype
    }

    listOf(
        LayoutType.CHARACTERS,
        LayoutType.SYMBOLS,
        LayoutType.SYMBOLS2,
        LayoutType.NUMERIC,
        LayoutType.NUMERIC_ADVANCED,
        LayoutType.NUMERIC_ROW,
        LayoutType.PHONE,
        LayoutType.PHONE2,
    ).forEach { type ->
        test("placeholder $type prevents final save") {
            val layoutMap = requireNotNull(Subtype.DEFAULT.layoutMap.copy(type, ExtensionComponentName("00", "00")))
            SubtypeEditorState(Subtype.DEFAULT.copy(layoutMap = layoutMap)).toSubtype().isFailure shouldBe true
        }
    }
})

private fun SubtypeEditorState.roundTrip(): SubtypeEditorState {
    val saved = requireNotNull(with(SubtypeEditorState.Saver) {
        with(object : SaverScope {
            override fun canBeSaved(value: Any) = true
        }) { save(this@roundTrip) }
    })
    return requireNotNull(SubtypeEditorState.Saver.restore(saved))
}
