/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.core

import dev.patrickgold.florisboard.lib.FlorisLocale

/**
 * Chooses the language used to display locale names.
 */
enum class DisplayLanguageNamesIn {
    /** Language names are displayed in the locale which is set for the whole device. */
    SYSTEM_LOCALE,
    /** Language names are displayed in the locale referred by itself. */
    NATIVE_LOCALE;

    internal fun displayNameOf(locale: FlorisLocale) = when (this) {
        SYSTEM_LOCALE -> locale.displayName()
        NATIVE_LOCALE -> locale.displayName(locale)
    }
}
