/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.lib.ext

import dev.patrickgold.florisboard.ime.core.SubtypePreset
import dev.patrickgold.florisboard.ime.keyboard.KeyData
import dev.patrickgold.florisboard.ime.keyboard.KeyboardExtension
import dev.patrickgold.florisboard.ime.keyboard.LayoutType
import dev.patrickgold.florisboard.ime.nlp.LanguagePackExtension
import dev.patrickgold.florisboard.ime.text.composing.WithRules
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.text.key.KeyType
import dev.patrickgold.florisboard.ime.theme.ThemeExtension
import java.net.URI
import java.net.URISyntaxException

/**
 * Content-free structural failures for an extension manifest.
 *
 * These values are safe for diagnostics because they never carry descriptor text, paths, or other
 * untrusted input.
 */
enum class ExtensionImportValidationError {
    META_ID,
    META_VERSION,
    META_TITLE,
    META_DESCRIPTION,
    META_KEYWORDS,
    META_HOMEPAGE,
    META_ISSUE_TRACKER,
    META_MAINTAINERS,
    META_LICENSE,
    DEPENDENCIES,
    COMPONENT_LIMIT,
    COMPONENT_ID,
    COMPONENT_LABEL,
    COMPONENT_AUTHORS,
    DUPLICATE_COMPONENT_ID,
    KEYBOARD_RESOURCE_PATH,
    KEYBOARD_COMPOSER_RULES,
    KEYBOARD_CURRENCY_SLOTS,
    KEYBOARD_PUNCTUATION,
    KEYBOARD_POPUP_MAPPING,
    KEYBOARD_LAYOUT,
    KEYBOARD_REFERENCE,
    KEYBOARD_SUBTYPE_PRESET,
    THEME_STYLESHEET_PATH,
    LANGUAGE_SQLITE_PATH,
    LANGUAGE_SQL_TABLE,
    LANGUAGE_LOCALE,
    LANGUAGE_KEY_CODE,
}

class ExtensionImportValidationResult internal constructor(val errors: Set<ExtensionImportValidationError>) {
    val isValid: Boolean
        get() = errors.isEmpty()
}

private object ImportLimits {
    const val META_ID = 160
    const val VERSION = 64
    const val TITLE = 160
    const val DESCRIPTION = 4_096
    const val KEYWORDS = 32
    const val KEYWORD = 64
    const val WEB_LINK = 2_048
    const val MAINTAINERS = 32
    const val MAINTAINER_NAME = 160
    const val MAINTAINER_EMAIL = 254
    const val LICENSE = 128
    const val DEPENDENCIES = 64
    const val COMPONENT_GROUPS = 32
    const val COMPONENTS = 512
    const val COMPONENT_ID = 80
    const val COMPONENT_LABEL = 160
    const val AUTHORS = 32
    const val AUTHOR = 160
    const val SUBTYPE_PRESETS = 256
    const val SQL_IDENTIFIER = 63
    const val KEYBOARD_RUNTIME_ITEMS = 2_048
    const val COMPOSER_RULES = 4_096
    const val COMPOSER_RULES_TOTAL = 8_192
    const val COMPOSER_RULE_KEY = 32
    const val COMPOSER_RULE_VALUE = 64
    const val COMPOSER_RULE_TEXT_TOTAL = 262_144
    const val CURRENCY_SLOTS = 6
    const val CURRENCY_LABEL = 16
    const val PUNCTUATION_TEXT = 128
    const val PUNCTUATION_TEXT_TOTAL = 32_768
    const val LAYOUT_COMPONENTS_TOTAL = 1_024
    const val PROVIDER_ID = 160
    const val LOCALE_TAG = 64
    const val LANGUAGE_KEY_CODES = 128
    const val MANIFEST_JSON_CHARS = 1_048_576
    const val MANIFEST_JSON_DEPTH = 32
    const val MANIFEST_JSON_CONTAINERS = 8_192
    const val MANIFEST_JSON_ARRAY_ITEMS = 2_048
    const val MANIFEST_JSON_OBJECT_ENTRIES = 4_096
    const val MANIFEST_JSON_TOTAL_ITEMS = 65_536
    const val MANIFEST_JSON_STRING_TOKEN = 32_768
    const val MANIFEST_JSON_PRIMITIVE_TOKEN = 64
    const val MAX_URI_PORT = 65_535
}

private val MetaIdRegex = Regex("^[a-z][a-z0-9_]*(?:\\.[a-z0-9][a-z0-9_]*)*$")
private val ThemeComponentIdRegex = Regex("^[a-z][a-z0-9_]*$")
private val KeyboardComponentIdRegex = Regex("^[a-z0-9][A-Za-z0-9_-]*$")
private val LanguageComponentIdRegex = Regex("^[a-z]{2,3}(?:[_-][A-Za-z0-9]+)*$")
private val KeyboardComponentGroupRegex = Regex("^[a-z][A-Za-z0-9]*$")
private val SqlIdentifierRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
private val ProviderIdRegex = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]*$")
private val LocaleTagRegex = Regex("^[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,16}){0,3}$")
private val EmailRegex = Regex(
    "^[A-Za-z0-9.!$'*+/=_~-]+@" +
        "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?" +
        "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$",
)

/**
 * Checks raw manifest structure before polymorphic decoding constructs runtime-bearing objects.
 *
 * This is intentionally a resource preflight, not a second JSON parser. Syntax and field types
 * remain the serializer's responsibility after this bounded scan succeeds.
 */
internal fun String.hasBoundedExtensionManifestJsonShape(): Boolean =
    length in 1..ImportLimits.MANIFEST_JSON_CHARS && ManifestJsonShapeScanner(this).scan()

private class ManifestJsonShapeScanner(private val manifest: String) {
    private val openers = CharArray(ImportLimits.MANIFEST_JSON_DEPTH)
    private val separators = IntArray(ImportLimits.MANIFEST_JSON_DEPTH)
    private val hasContent = BooleanArray(ImportLimits.MANIFEST_JSON_DEPTH)
    private var depth = 0
    private var containerCount = 0
    private var totalItems = 0
    private var stringTokenLength = -1 // Negative means outside a string.
    private var primitiveTokenLength = 0
    private var escaped = false

    fun scan(): Boolean {
        for (char in manifest) {
            if (!consume(char)) return false
        }
        return containerCount > 0 && depth == 0
    }

    private fun consume(char: Char): Boolean =
        if (stringTokenLength >= 0) consumeStringCharacter(char) else consumeStructuralCharacter(char)

    private fun consumeStringCharacter(char: Char): Boolean {
        if (char == '"' && !escaped) {
            stringTokenLength = -1
            return true
        }
        if (char.isISOControl() || ++stringTokenLength > ImportLimits.MANIFEST_JSON_STRING_TOKEN) return false
        escaped = !escaped && char == '\\'
        return true
    }

    private fun consumeStructuralCharacter(char: Char): Boolean {
        val accepted = when (char) {
            '"' -> startString()
            '{', '[' -> openContainer(char)
            '}', ']' -> closeContainer(char)
            ',' -> consumeSeparator()
            ':' -> depth > 0
            ' ', '\t', '\r', '\n' -> true
            else -> return consumePrimitive(char)
        }
        primitiveTokenLength = 0
        return accepted
    }

    private fun startString(): Boolean {
        if (depth == 0) return false
        markCurrentContainerHasContent()
        stringTokenLength = 0
        escaped = false
        return true
    }

    private fun openContainer(opener: Char): Boolean {
        if (depth == 0 && (containerCount != 0 || opener != '{')) return false
        if (depth >= ImportLimits.MANIFEST_JSON_DEPTH || containerCount >= ImportLimits.MANIFEST_JSON_CONTAINERS) {
            return false
        }
        markCurrentContainerHasContent()
        containerCount++
        openers[depth] = opener
        separators[depth] = 0
        hasContent[depth] = false
        depth++
        return true
    }

    private fun closeContainer(closer: Char): Boolean {
        val index = depth - 1
        val expectedOpener = if (closer == '}') '{' else '['
        if (index < 0 || openers[index] != expectedOpener) return false
        val itemCount = if (hasContent[index]) separators[index] + 1 else 0
        totalItems += itemCount
        if (itemCount > itemLimit(index) || totalItems > ImportLimits.MANIFEST_JSON_TOTAL_ITEMS) return false
        depth--
        return true
    }

    private fun consumeSeparator(): Boolean {
        val index = depth - 1
        return index >= 0 && ++separators[index] < itemLimit(index)
    }

    private fun consumePrimitive(char: Char): Boolean {
        if (depth == 0 || char.isISOControl()) return false
        markCurrentContainerHasContent()
        return ++primitiveTokenLength <= ImportLimits.MANIFEST_JSON_PRIMITIVE_TOKEN
    }

    private fun itemLimit(index: Int): Int = if (openers[index] == '{') {
        ImportLimits.MANIFEST_JSON_OBJECT_ENTRIES
    } else {
        ImportLimits.MANIFEST_JSON_ARRAY_ITEMS
    }

    private fun markCurrentContainerHasContent() {
        if (depth > 0) {
            hasContent[depth - 1] = true
        }
    }
}

/**
 * Performs bounded structural validation without reading extension files or mutating app state.
 */
fun Extension.validateForImport(): ExtensionImportValidationResult {
    val errors = linkedSetOf<ExtensionImportValidationError>()
    validateMeta(meta, errors)
    validateDependencies(meta.id, dependencies, errors)
    when (this) {
        is KeyboardExtension -> validateKeyboardExtension(this, errors)
        is ThemeExtension -> validateThemeExtension(this, errors)
        is LanguagePackExtension -> validateLanguagePackExtension(this, errors)
        else -> validateComponentGroup(components(), KeyboardComponentIdRegex, errors)
    }
    return ExtensionImportValidationResult(errors.toSet())
}

private typealias ImportError = ExtensionImportValidationError

private fun MutableSet<ImportError>.rejectIf(error: ImportError, condition: Boolean) {
    if (condition) add(error)
}

private fun validateMeta(meta: ExtensionMeta, errors: MutableSet<ImportError>) {
    errors.rejectIf(ImportError.META_ID, !isMetaId(meta.id))
    errors.rejectIf(ImportError.META_VERSION, !meta.version.isBoundedSingleLine(ImportLimits.VERSION))
    errors.rejectIf(ImportError.META_TITLE, !meta.title.isBoundedSingleLine(ImportLimits.TITLE))
    val validDescription = meta.description?.isBoundedMultiline(ImportLimits.DESCRIPTION)
    errors.rejectIf(ImportError.META_DESCRIPTION, validDescription == false)
    errors.rejectIf(ImportError.META_KEYWORDS, !meta.keywords.areValidKeywords())
    errors.rejectIf(ImportError.META_HOMEPAGE, meta.homepage?.isBoundedWebLink() == false)
    errors.rejectIf(ImportError.META_ISSUE_TRACKER, meta.issueTracker?.isBoundedWebLink() == false)
    errors.rejectIf(ImportError.META_MAINTAINERS, !meta.maintainers.areValidMaintainers())
    errors.rejectIf(ImportError.META_LICENSE, !meta.license.isBoundedSingleLine(ImportLimits.LICENSE))
}

private fun validateDependencies(extensionId: String, dependencies: List<String>?, errors: MutableSet<ImportError>) {
    val valid = dependencies.areBoundedAndUnique(ImportLimits.DEPENDENCIES) { isMetaId(it) && it != extensionId }
    errors.rejectIf(ImportError.DEPENDENCIES, !valid)
}

private fun validateKeyboardExtension(extension: KeyboardExtension, errors: MutableSet<ImportError>) {
    validateKeyboardComponentGroups(extension, errors)
    val layoutCount = extension.layouts.values.sumOf { it.size }
    val runtimeItemCount = extension.composers.size +
        extension.currencySets.size +
        extension.punctuationRules.size +
        extension.popupMappings.size +
        layoutCount +
        extension.subtypePresets.size
    errors.rejectIf(
        ImportError.COMPONENT_LIMIT,
        extension.layouts.size > ImportLimits.COMPONENT_GROUPS ||
            layoutCount > ImportLimits.LAYOUT_COMPONENTS_TOTAL ||
            runtimeItemCount > ImportLimits.KEYBOARD_RUNTIME_ITEMS ||
            extension.subtypePresets.size > ImportLimits.SUBTYPE_PRESETS,
    )
    validateKeyboardLayouts(extension, errors)
    for (preset in extension.subtypePresets) {
        validateSubtypePreset(preset, errors)
    }
}

private fun validateKeyboardComponentGroups(extension: KeyboardExtension, errors: MutableSet<ImportError>) {
    val idRegex = KeyboardComponentIdRegex
    validateComponentGroup(extension.composers, idRegex, errors, id = { it.id }, label = { it.label })
    validateComposerRules(extension, errors)
    validateComponentGroup(extension.currencySets, idRegex, errors, id = { it.id }, label = { it.label })
    validateCurrencySets(extension, errors)
    validateComponentGroup(extension.punctuationRules, idRegex, errors)
    validatePunctuationRules(extension, errors)
    validateComponentGroup(extension.popupMappings, idRegex, errors)
    validatePopupMappings(extension, errors)
}

private fun validateKeyboardLayouts(extension: KeyboardExtension, errors: MutableSet<ImportError>) {
    for ((typeId, components) in extension.layouts) {
        val layoutType = LayoutType.fromId(typeId)
        val validGroup = typeId.length <= ImportLimits.COMPONENT_ID && KeyboardComponentGroupRegex.matches(typeId)
        errors.rejectIf(ImportError.KEYBOARD_LAYOUT, !validGroup || layoutType == null)
        validateComponentGroup(components, KeyboardComponentIdRegex, errors)
        for (component in components) {
            val direction = component.direction
            errors.rejectIf(ImportError.KEYBOARD_LAYOUT, direction != "ltr" && direction != "rtl")
            errors.rejectIf(ImportError.KEYBOARD_REFERENCE, component.modifier?.isValidKeyboardReference() == false)
            val resourcePath = layoutType?.let(component::arrangementFile)
                ?: component.arrangementFile
            val invalidPath = resourcePath == null || SafeRelativePath.parse(resourcePath).isFailure
            errors.rejectIf(ImportError.KEYBOARD_RESOURCE_PATH, invalidPath)
        }
    }
}

private fun validateComposerRules(extension: KeyboardExtension, errors: MutableSet<ImportError>) {
    var totalRules = 0
    var totalTextLength = 0L
    val valid = extension.composers.asSequence().filterIsInstance<WithRules>().all { composer ->
        totalRules += composer.rules.size
        if (composer.rules.size > ImportLimits.COMPOSER_RULES || totalRules > ImportLimits.COMPOSER_RULES_TOTAL) {
            return@all false
        }
        val caseInsensitiveTriggers = HashSet<String>(composer.rules.size)
        composer.rules.all { (trigger, replacement) ->
            totalTextLength += trigger.length.toLong() + replacement.length
            totalTextLength <= ImportLimits.COMPOSER_RULE_TEXT_TOTAL &&
                trigger.isBoundedRuntimeText(ImportLimits.COMPOSER_RULE_KEY, allowEmpty = false) &&
                replacement.isBoundedRuntimeText(ImportLimits.COMPOSER_RULE_VALUE) &&
                caseInsensitiveTriggers.add(trigger.lowercase())
        }
    }
    errors.rejectIf(ImportError.KEYBOARD_COMPOSER_RULES, !valid)
}

private fun validateCurrencySets(extension: KeyboardExtension, errors: MutableSet<ImportError>) {
    val valid = extension.currencySets.all { currencySet ->
        val slots = currencySet.slotsForValidation
        slots.size in 1..ImportLimits.CURRENCY_SLOTS && slots.all { slot ->
            val character = slot.type == KeyType.CHARACTER &&
                slot.code in KeyCode.Spec.CHARACTERS &&
                slot.code !in Character.MIN_SURROGATE.code..Character.MAX_SURROGATE.code
            character && slot.label.isBoundedRuntimeText(ImportLimits.CURRENCY_LABEL, allowEmpty = false) &&
                slot.groupId == KeyData.GROUP_DEFAULT && slot.popup == null
        }
    }
    errors.rejectIf(ImportError.KEYBOARD_CURRENCY_SLOTS, !valid)
}

private fun validatePunctuationRules(extension: KeyboardExtension, errors: MutableSet<ImportError>) {
    var totalTextLength = 0L
    val isValid = extension.punctuationRules.all { rule ->
        val fields = listOf(
            rule.symbolsPrecedingAutoSpace,
            rule.symbolsFollowingAutoSpace,
            rule.symbolsPrecedingPhantomSpace,
            rule.symbolsFollowingPhantomSpace,
            rule.symbolsTerminatingSentence,
        )
        totalTextLength += fields.sumOf { it.length }
        fields.all {
            it.isBoundedRuntimeText(ImportLimits.PUNCTUATION_TEXT) &&
                it.none(Character::isSurrogate) &&
                it.toSet().size == it.length
        }
    }
    errors.rejectIf(ImportError.KEYBOARD_PUNCTUATION, !isValid || totalTextLength > ImportLimits.PUNCTUATION_TEXT_TOTAL)
}

private fun validatePopupMappings(extension: KeyboardExtension, errors: MutableSet<ImportError>) {
    val invalidPath = extension.popupMappings.any { SafeRelativePath.parse(it.mappingFile()).isFailure }
    errors.rejectIf(ImportError.KEYBOARD_POPUP_MAPPING, invalidPath)
}

private fun String.isValidLocaleTag() = length in 1..ImportLimits.LOCALE_TAG && LocaleTagRegex.matches(this)

private fun validateSubtypePreset(preset: SubtypePreset, errors: MutableSet<ImportError>) {
    val providerIds = listOf(preset.nlpProviders.spelling, preset.nlpProviders.suggestion)
    val valid = preset.locale.languageTag().isValidLocaleTag() && providerIds.all {
        it.length in 1..ImportLimits.PROVIDER_ID && ProviderIdRegex.matches(it)
    }
    errors.rejectIf(ImportError.KEYBOARD_SUBTYPE_PRESET, !valid)
    val references = listOf(
        preset.composer,
        preset.currencySet,
        preset.punctuationRule,
        preset.popupMapping,
        preset.preferred.characters,
        preset.preferred.symbols,
        preset.preferred.symbols2,
        preset.preferred.numeric,
        preset.preferred.numericAdvanced,
        preset.preferred.numericRow,
        preset.preferred.phone,
        preset.preferred.phone2,
    )
    errors.rejectIf(ImportError.KEYBOARD_REFERENCE, references.any { !it.isValidKeyboardReference() })
}

private fun ExtensionComponentName.isValidKeyboardReference(): Boolean = isMetaId(extensionId) &&
    componentId.length in 1..ImportLimits.COMPONENT_ID &&
    KeyboardComponentIdRegex.matches(componentId)

private fun validateThemeExtension(extension: ThemeExtension, errors: MutableSet<ImportError>) {
    validateComponentGroup(extension.themes, ThemeComponentIdRegex, errors)
    for (component in extension.themes) {
        val configuredPath = component.stylesheetPath
        val invalidPath = configuredPath?.let { it.isNotEmpty() && it.isBlank() } == true ||
            SafeRelativePath.parse(component.stylesheetPath()).isFailure
        errors.rejectIf(ImportError.THEME_STYLESHEET_PATH, invalidPath)
    }
}

private fun validateLanguagePackExtension(extension: LanguagePackExtension, errors: MutableSet<ImportError>) {
    validateComponentGroup(extension.items, LanguageComponentIdRegex, errors)
    errors.rejectIf(ImportError.LANGUAGE_SQLITE_PATH, SafeRelativePath.parse(extension.hanShapeBasedSQLite).isFailure)
    for (component in extension.items) {
        errors.rejectIf(ImportError.LANGUAGE_LOCALE, !component.locale.languageTag().isValidLocaleTag())
        val keyCodes = component.hanShapeBasedKeyCode
        val validKeys = keyCodes.isBoundedRuntimeText(ImportLimits.LANGUAGE_KEY_CODES, allowEmpty = false) &&
            keyCodes.none { it.isWhitespace() || Character.isSurrogate(it) } &&
            keyCodes.toSet().size == keyCodes.length
        errors.rejectIf(ImportError.LANGUAGE_KEY_CODE, !validKeys)
        val table = component.hanShapeBasedTable
        val validTable = table.length in 1..ImportLimits.SQL_IDENTIFIER && SqlIdentifierRegex.matches(table)
        errors.rejectIf(ImportError.LANGUAGE_SQL_TABLE, !validTable)
    }
}

private fun validateComponentGroup(
    components: List<ExtensionComponent>,
    idRegex: Regex,
    errors: MutableSet<ImportError>,
) = validateComponentGroup(
    components,
    idRegex,
    errors,
    id = ExtensionComponent::id,
    label = ExtensionComponent::label,
    authors = ExtensionComponent::authors,
)

private fun <T> validateComponentGroup(
    components: List<T>,
    idRegex: Regex,
    errors: MutableSet<ImportError>,
    id: (T) -> String,
    label: (T) -> String,
    authors: ((T) -> List<String>)? = null,
) {
    errors.rejectIf(ImportError.COMPONENT_LIMIT, components.size > ImportLimits.COMPONENTS)
    val ids = components.map(id)
    errors.rejectIf(ImportError.COMPONENT_ID, ids.any { it.length > ImportLimits.COMPONENT_ID || !idRegex.matches(it) })
    val invalidLabel = components.any { !label(it).isBoundedSingleLine(ImportLimits.COMPONENT_LABEL) }
    errors.rejectIf(ImportError.COMPONENT_LABEL, invalidLabel)
    if (authors != null) {
        val invalidAuthors = components.any { component ->
            val names = authors(component)
            names.size !in 1..ImportLimits.AUTHORS || names.any { !it.isBoundedSingleLine(ImportLimits.AUTHOR) }
        }
        errors.rejectIf(ImportError.COMPONENT_AUTHORS, invalidAuthors)
    }
    errors.rejectIf(ImportError.DUPLICATE_COMPONENT_ID, ids.toSet().size != ids.size)
}

private fun isMetaId(value: String): Boolean = value.length in 1..ImportLimits.META_ID &&
    MetaIdRegex.matches(value) &&
    value.split('.').all { it.length <= ImportLimits.COMPONENT_ID }

private inline fun List<String>?.areBoundedAndUnique(max: Int, valid: (String) -> Boolean): Boolean =
    this == null || (size <= max && all(valid) && toSet().size == size)

private fun List<String>?.areValidKeywords(): Boolean =
    areBoundedAndUnique(ImportLimits.KEYWORDS) { it.isBoundedSingleLine(ImportLimits.KEYWORD) }

private fun List<ExtensionMaintainer>.areValidMaintainers(): Boolean {
    if (size !in 1..ImportLimits.MAINTAINERS) {
        return false
    }
    return none { maintainer ->
        !maintainer.name.isBoundedSingleLine(ImportLimits.MAINTAINER_NAME) ||
            maintainer.email?.let {
                !it.isBoundedSingleLine(ImportLimits.MAINTAINER_EMAIL) || !EmailRegex.matches(it)
            } == true ||
            maintainer.url?.let { it.safeMaintainerWebUrlOrNull() == null } == true
    }
}

private fun String.isBoundedSingleLine(maxLength: Int): Boolean =
    length in 1..maxLength && isNotBlank() && none(Char::isISOControl)

private fun String.isBoundedRuntimeText(maxLength: Int, allowEmpty: Boolean = true): Boolean = length <= maxLength &&
    (allowEmpty || isNotEmpty()) &&
    none(Char::isISOControl) &&
    hasWellFormedUtf16()

private fun String.hasWellFormedUtf16(): Boolean {
    var index = 0
    while (index < length) {
        val char = this[index++]
        when {
            Character.isHighSurrogate(char) -> {
                if (index >= length || !Character.isLowSurrogate(this[index++])) {
                    return false
                }
            }

            Character.isLowSurrogate(char) -> return false
        }
    }
    return true
}

private fun String.isBoundedMultiline(maxLength: Int): Boolean = length in 1..maxLength &&
    isNotBlank() &&
    none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }

private fun String.isBoundedWebLink(): Boolean = safeWebUrlOrNull(allowBareHost = false) != null

/** Accepts the documented bare-host form but always returns an HTTP(S) launch target. */
internal fun String.safeMaintainerWebUrlOrNull(): String? = safeWebUrlOrNull(allowBareHost = true)

private fun String.safeWebUrlOrNull(allowBareHost: Boolean): String? {
    if (
        length !in 1..ImportLimits.WEB_LINK ||
        any(Char::isISOControl)
    ) {
        return null
    }
    val target = if (allowBareHost && "://" !in this) "https://$this" else this
    return try {
        val uri = URI(target)
        target.takeIf {
            uri.isAbsolute &&
                !uri.isOpaque &&
                uri.scheme.lowercase() in setOf("http", "https") &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null &&
                (uri.port == -1 || uri.port in 1..ImportLimits.MAX_URI_PORT)
        }
    } catch (_: URISyntaxException) {
        return null
    }
}
