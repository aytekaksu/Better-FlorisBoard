/*
 * Copyright (C) 2022-2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.lib

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.kotlin.CurlyArg
import org.florisboard.lib.kotlin.curlyFormat

sealed class ValidationResult {
    companion object {
        fun resultValid(@StringRes hint: Int? = null): ValidationResult = Valid(hint)

        fun resultInvalid(@StringRes error: Int, vararg args: CurlyArg): ValidationResult =
            Invalid(error, args.asList())
    }

    class Valid(@param:StringRes private val hintMessageId: Int? = null) : ValidationResult() {
        fun hasHintMessage() = hintMessageId != null

        @Composable
        fun hintMessage() = hintMessageId?.let { stringRes(it) }.orEmpty()
    }

    class Invalid(@param:StringRes private val errorMessageId: Int, private val args: List<CurlyArg>) :
        ValidationResult() {
        @Composable
        fun errorMessage() = stringRes(errorMessageId).curlyFormat(args)
    }

    fun isValid(): Boolean = this is Valid

    fun isInvalid(): Boolean = this is Invalid
}

class ValidationRule<T : Any>(private val validator: ValidationResult.Companion.(T) -> ValidationResult) {
    fun validate(value: T) = validator.invoke(ValidationResult.Companion, value)
}

@Composable
fun <T : Any> rememberValidationResult(rule: ValidationRule<T>, value: T): ValidationResult =
    remember(rule, value) { rule.validate(value) }
