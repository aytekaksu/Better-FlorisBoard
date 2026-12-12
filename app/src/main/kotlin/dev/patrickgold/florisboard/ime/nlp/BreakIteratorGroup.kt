/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.nlp

import android.icu.text.BreakIterator
import dev.patrickgold.florisboard.lib.FlorisLocale
import java.util.concurrent.ConcurrentHashMap

class BreakIteratorGroup {
    private val charInstances = ConcurrentHashMap<FlorisLocale, BreakIterator>()

    private val wordInstances = ConcurrentHashMap<FlorisLocale, BreakIterator>()

    fun <R> character(locale: FlorisLocale, action: (BreakIterator) -> R): R {
        val instance = charInstances.computeIfAbsent(locale) {
            BreakIterator.getCharacterInstance(it.base)
        }
        return synchronized(instance) { action(instance) }
    }

    fun <R> word(locale: FlorisLocale, action: (BreakIterator) -> R): R {
        val instance = wordInstances.computeIfAbsent(locale) {
            BreakIterator.getWordInstance(it.base)
        }
        return synchronized(instance) { action(instance) }
    }

    fun measureUChars(text: String, numUnicodeChars: Int, locale: FlorisLocale = FlorisLocale.default()): Int =
        measure(text, numUnicodeChars, fromEnd = false, words = false, locale)

    fun measureLastUChars(text: String, numUnicodeChars: Int, locale: FlorisLocale = FlorisLocale.default()): Int =
        measure(text, numUnicodeChars, fromEnd = true, words = false, locale)

    internal fun measure(text: String, count: Int, fromEnd: Boolean, words: Boolean, locale: FlorisLocale): Int {
        val action: (BreakIterator) -> Int = { it.measure(text, count, fromEnd, words) }
        return if (words) word(locale, action) else character(locale, action)
    }

    private fun BreakIterator.measure(text: String, count: Int, fromEnd: Boolean, words: Boolean): Int {
        setText(text)
        val start = if (fromEnd) last() else first()
        var boundary: Int
        var seen = 0
        do {
            // ICU describes the segment ending at the current boundary.
            if (fromEnd && words && ruleStatus != BreakIterator.WORD_NONE) seen++
            boundary = if (fromEnd) previous() else next()
            if (!words || (!fromEnd && ruleStatus != BreakIterator.WORD_NONE)) seen++
        } while (boundary != BreakIterator.DONE && seen < count)
        val end = if (boundary != BreakIterator.DONE) {
            boundary
        } else if (fromEnd) {
            0
        } else {
            text.length
        }
        return (if (fromEnd) start - end else end - start).coerceIn(0, text.length)
    }
}
