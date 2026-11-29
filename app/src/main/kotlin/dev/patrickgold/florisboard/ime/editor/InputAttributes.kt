/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.editor

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Class which holds the same information as an [EditorInfo.inputType] int but more accessible and
 * readable.
 *
 * @see EditorInfo.inputType for mask table
 */
@JvmInline
value class InputAttributes private constructor(val raw: Int) {
    internal val inputClass: Int
        get() = raw and InputType.TYPE_MASK_CLASS

    internal val variationBits: Int
        get() = raw and InputType.TYPE_MASK_VARIATION

    internal val hasRichInputClass: Boolean
        get() = when (inputClass) {
            InputType.TYPE_CLASS_DATETIME,
            InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_PHONE,
            InputType.TYPE_CLASS_TEXT -> true
            else -> false
        }

    val isPassword: Boolean
        get() = when (inputClass) {
            InputType.TYPE_CLASS_NUMBER -> variationBits == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            InputType.TYPE_CLASS_TEXT -> when (variationBits) {
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> true
                else -> false
            }
            else -> false
        }

    val flagTextMultiLine: Boolean
        get() = inputClass == InputType.TYPE_CLASS_TEXT && (raw and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)

    companion object {
        fun wrap(inputType: Int) = InputAttributes(inputType)
    }

    enum class CapsMode(private val value: Int) {
        NONE(0),
        ALL(1),
        WORDS(2),
        SENTENCES(3);

        companion object {
            fun fromFlags(flags: Int): CapsMode {
                return when {
                    flags and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0 -> ALL
                    flags and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0 -> WORDS
                    flags and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0 -> SENTENCES
                    else -> NONE
                }
            }
        }

        fun toInt() = value
    }
}
