/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.core

import dev.patrickgold.florisboard.ime.keyboard.LayoutType
import dev.patrickgold.florisboard.ime.keyboard.LayoutTypeId
import dev.patrickgold.florisboard.ime.keyboard.extCoreComposer
import dev.patrickgold.florisboard.ime.keyboard.extCoreCurrencySet
import dev.patrickgold.florisboard.ime.keyboard.extCoreLayout
import dev.patrickgold.florisboard.ime.keyboard.extCorePopupMapping
import dev.patrickgold.florisboard.ime.keyboard.extCorePunctuationRule
import dev.patrickgold.florisboard.ime.nlp.latin.LatinLanguageProvider
import dev.patrickgold.florisboard.lib.FlorisLocale
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A saved keyboard language, its layouts, and the extension components it uses. */
@Serializable
data class Subtype(
    val id: Long,
    val primaryLocale: FlorisLocale,
    val secondaryLocales: List<FlorisLocale>,
    val nlpProviders: SubtypeNlpProviderMap = SubtypeNlpProviderMap(),
    val composer: ExtensionComponentName,
    val currencySet: ExtensionComponentName,
    val punctuationRule: ExtensionComponentName = extCorePunctuationRule("default"),
    val popupMapping: ExtensionComponentName,
    val layoutMap: SubtypeLayoutMap,
) {
    companion object {
        /** Used when no language is configured. */
        val DEFAULT = Subtype(
            id = -1,
            primaryLocale = FlorisLocale.from("en", "US"),
            secondaryLocales = emptyList(),
            composer = extCoreComposer("appender"),
            currencySet = extCoreCurrencySet("dollar"),
            popupMapping = extCorePopupMapping("en"),
            layoutMap = SubtypeLayoutMap(),
        )
    }

    fun locales(): List<FlorisLocale> = buildList(1 + secondaryLocales.size) {
        add(primaryLocale)
        addAll(secondaryLocales)
    }

    fun toShortString(): String = "$id/${primaryLocale.languageTag()}/$currencySet/${layoutMap.characters}"

    fun equalsExcludingId(other: Subtype): Boolean = copy(id = other.id) == other
}

@Serializable
data class SubtypeLayoutMap(
    @SerialName(LayoutTypeId.CHARACTERS)
    val characters: ExtensionComponentName = CHARACTERS_DEFAULT,
    @SerialName(LayoutTypeId.SYMBOLS)
    val symbols: ExtensionComponentName = SYMBOLS_DEFAULT,
    @SerialName(LayoutTypeId.SYMBOLS2)
    val symbols2: ExtensionComponentName = SYMBOLS_DEFAULT,
    @SerialName(LayoutTypeId.NUMERIC)
    val numeric: ExtensionComponentName = NUMERIC_DEFAULT,
    @SerialName(LayoutTypeId.NUMERIC_ADVANCED)
    val numericAdvanced: ExtensionComponentName = NUMERIC_DEFAULT,
    @SerialName(LayoutTypeId.NUMERIC_ROW)
    val numericRow: ExtensionComponentName = NUMERIC_DEFAULT,
    @SerialName(LayoutTypeId.PHONE)
    val phone: ExtensionComponentName = PHONE_DEFAULT,
    @SerialName(LayoutTypeId.PHONE2)
    val phone2: ExtensionComponentName = PHONE_DEFAULT,
) {
    companion object {
        private val CHARACTERS_DEFAULT = extCoreLayout("qwerty")
        private val SYMBOLS_DEFAULT = extCoreLayout("western")
        private val NUMERIC_DEFAULT = extCoreLayout("western_arabic")
        private val PHONE_DEFAULT = extCoreLayout("telpad")
    }

    operator fun get(layoutType: LayoutType): ExtensionComponentName? {
        return when (layoutType) {
            LayoutType.CHARACTERS -> characters
            LayoutType.SYMBOLS -> symbols
            LayoutType.SYMBOLS2 -> symbols2
            LayoutType.NUMERIC -> numeric
            LayoutType.NUMERIC_ADVANCED -> numericAdvanced
            LayoutType.NUMERIC_ROW -> numericRow
            LayoutType.PHONE -> phone
            LayoutType.PHONE2 -> phone2
            else -> null
        }
    }

    fun copy(layoutType: LayoutType, componentName: ExtensionComponentName): SubtypeLayoutMap? {
        return when (layoutType) {
            LayoutType.CHARACTERS -> copy(characters = componentName)
            LayoutType.SYMBOLS -> copy(symbols = componentName)
            LayoutType.SYMBOLS2 -> copy(symbols2 = componentName)
            LayoutType.NUMERIC -> copy(numeric = componentName)
            LayoutType.NUMERIC_ADVANCED -> copy(numericAdvanced = componentName)
            LayoutType.NUMERIC_ROW -> copy(numericRow = componentName)
            LayoutType.PHONE -> copy(phone = componentName)
            LayoutType.PHONE2 -> copy(phone2 = componentName)
            else -> null
        }
    }
}

@Serializable
data class SubtypeNlpProviderMap(
    /** Retained in saved subtypes and extension manifests for compatibility; runtime uses [suggestion]. */
    val spelling: String = LatinLanguageProvider.ProviderId,
    val suggestion: String = LatinLanguageProvider.ProviderId,
)

/** An extension's suggested starting configuration for a language. */
@Serializable
data class SubtypePreset(
    @Serializable(with = FlorisLocale.Serializer::class)
    @SerialName("languageTag")
    val locale: FlorisLocale,
    val nlpProviders: SubtypeNlpProviderMap = SubtypeNlpProviderMap(),
    val composer: ExtensionComponentName,
    val currencySet: ExtensionComponentName,
    val punctuationRule: ExtensionComponentName = extCorePunctuationRule("default"),
    val popupMapping: ExtensionComponentName = extCorePopupMapping("default"),
    val preferred: SubtypeLayoutMap,
) {
    fun toSubtype(): Subtype {
        return Subtype(
            id = -1,
            primaryLocale = locale,
            secondaryLocales = emptyList(),
            nlpProviders = nlpProviders,
            composer = composer,
            currencySet = currencySet,
            punctuationRule = punctuationRule,
            popupMapping = popupMapping,
            layoutMap = preferred,
        )
    }
}
