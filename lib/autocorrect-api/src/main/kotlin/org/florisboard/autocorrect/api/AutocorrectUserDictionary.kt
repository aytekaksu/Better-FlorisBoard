/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.autocorrect.api

import android.os.Bundle
import java.util.Locale

enum class AutocorrectUserDictionaryStatus {
    OK,
    UNAVAILABLE,
    DENIED,
    INVALID,
}

enum class AutocorrectUserDictionaryOperation {
    QUERY,
    UPSERT,
    DELETE,
}

/**
 * One row in the Android system user dictionary. An [id] of zero requests an insert; a positive
 * ID addresses an existing row. Frequency zero is valid because some engines use it for
 * structured entries such as Japanese readings. [languageTag] is a canonical BCP-47 tag; `null`
 * is the only language-neutral representation.
 */
data class AutocorrectUserDictionaryEntry(
    val id: Long = 0L,
    val word: String,
    val frequency: Int,
    val languageTag: String? = null,
    val shortcut: String? = null,
)

data class AutocorrectUserDictionaryPage(
    val status: AutocorrectUserDictionaryStatus,
    val entries: List<AutocorrectUserDictionaryEntry> = emptyList(),
    val nextAfterId: Long? = null,
) {
    val successful: Boolean
        get() = status == AutocorrectUserDictionaryStatus.OK
}

data class AutocorrectUserDictionaryMutationResult(
    val status: AutocorrectUserDictionaryStatus,
    val entry: AutocorrectUserDictionaryEntry? = null,
) {
    val successful: Boolean
        get() = status == AutocorrectUserDictionaryStatus.OK
}

interface AutocorrectUserDictionaryReader {
    /**
     * Returns rows after [afterId], ordered by their stable host ID. Empty [languageTags] requests
     * every language while provider settings are visible; during typing the host restricts this to
     * the active session languages and language-neutral rows (`languageTag = null`).
     */
    suspend fun queryUserDictionary(
        languageTags: List<String> = emptyList(),
        afterId: Long = 0L,
        limit: Int = AutocorrectPluginContract.MAX_USER_DICTIONARY_PAGE_SIZE,
    ): AutocorrectUserDictionaryPage
}

/**
 * An editor scoped to one explicit, still-pending action in the host-rendered provider UI.
 * Providers cannot retain it to mutate the dictionary after that action finishes.
 */
interface AutocorrectUserDictionaryEditor : AutocorrectUserDictionaryReader {
    suspend fun upsertUserDictionaryEntry(
        entry: AutocorrectUserDictionaryEntry,
    ): AutocorrectUserDictionaryMutationResult

    suspend fun deleteUserDictionaryEntry(id: Long): AutocorrectUserDictionaryMutationResult
}

data class AutocorrectUserDictionaryRequest(
    val requestId: Long,
    val operation: AutocorrectUserDictionaryOperation,
    val originUiRequestId: Long,
    val languageTags: List<String>,
    val afterId: Long,
    val limit: Int,
    val entryId: Long,
    val entry: AutocorrectUserDictionaryEntry?,
)

fun userDictionaryQueryBundle(
    requestId: Long,
    languageTags: List<String>,
    afterId: Long,
    limit: Int,
) = userDictionaryRequestBundle(
    requestId = requestId,
    operation = AutocorrectUserDictionaryOperation.QUERY,
    originUiRequestId = 0L,
    languageTags = languageTags,
    afterId = afterId,
    limit = limit,
)

fun userDictionaryUpsertBundle(
    requestId: Long,
    originUiRequestId: Long,
    entry: AutocorrectUserDictionaryEntry,
) = userDictionaryRequestBundle(
    requestId = requestId,
    operation = AutocorrectUserDictionaryOperation.UPSERT,
    originUiRequestId = originUiRequestId,
    entry = entry,
)

fun userDictionaryDeleteBundle(
    requestId: Long,
    originUiRequestId: Long,
    id: Long,
) = userDictionaryRequestBundle(
    requestId = requestId,
    operation = AutocorrectUserDictionaryOperation.DELETE,
    originUiRequestId = originUiRequestId,
    entryId = id,
)

private fun userDictionaryRequestBundle(
    requestId: Long,
    operation: AutocorrectUserDictionaryOperation,
    originUiRequestId: Long,
    languageTags: List<String> = emptyList(),
    afterId: Long = 0L,
    limit: Int = AutocorrectPluginContract.MAX_USER_DICTIONARY_PAGE_SIZE,
    entryId: Long = 0L,
    entry: AutocorrectUserDictionaryEntry? = null,
) = Bundle().apply {
    putLong(DictionaryKeys.REQUEST_ID, requestId)
    putString(DictionaryKeys.OPERATION, operation.name)
    putLong(DictionaryKeys.ORIGIN_UI_REQUEST_ID, originUiRequestId)
    putStringArrayList(
        DictionaryKeys.LANGUAGE_TAGS,
        languageTags.asSequence()
            .map { it.canonicalLanguageTag() ?: INVALID_LANGUAGE_TAG }
            .distinct()
            .take(AutocorrectPluginContract.MAX_USER_DICTIONARY_LANGUAGE_TAGS)
            .toCollection(ArrayList()),
    )
    putLong(DictionaryKeys.AFTER_ID, afterId.coerceAtLeast(0L))
    putInt(
        DictionaryKeys.LIMIT,
        limit.coerceIn(1, AutocorrectPluginContract.MAX_USER_DICTIONARY_PAGE_SIZE),
    )
    putLong(DictionaryKeys.ID, entryId)
    putBundle(DictionaryKeys.ENTRY, entry?.toDictionaryBundle())
}

fun userDictionaryRequestFromBundle(bundle: Bundle): AutocorrectUserDictionaryRequest? {
    val requestId = (bundle.raw(DictionaryKeys.REQUEST_ID) as? Long)
        ?.takeIf { it > 0L } ?: return null
    val operationName = bundle.raw(DictionaryKeys.OPERATION)
    val operation = AutocorrectUserDictionaryOperation.entries.firstOrNull { it.name == operationName } ?: return null
    val rawLanguageTags = bundle.raw(DictionaryKeys.LANGUAGE_TAGS) as? ArrayList<*> ?: return null
    if (rawLanguageTags.size > AutocorrectPluginContract.MAX_USER_DICTIONARY_LANGUAGE_TAGS) return null
    val languageTags = rawLanguageTags
        .map { (it as? String)?.canonicalLanguageTag() ?: return null }
        .distinct()
    val originUiRequestId = bundle.nonNegativeLong(DictionaryKeys.ORIGIN_UI_REQUEST_ID) ?: return null
    val entryId = bundle.nonNegativeLong(DictionaryKeys.ID) ?: return null
    val rawEntry = bundle.raw(DictionaryKeys.ENTRY)
    if (rawEntry != null && rawEntry !is Bundle) return null
    val entry = rawEntry?.toDictionaryEntry()
    val afterId = bundle.nonNegativeLong(DictionaryKeys.AFTER_ID) ?: return null
    val limit = (bundle.raw(DictionaryKeys.LIMIT) as? Int)
        ?.coerceIn(1, AutocorrectPluginContract.MAX_USER_DICTIONARY_PAGE_SIZE)
        ?: return null
    val incomplete = when (operation) {
        AutocorrectUserDictionaryOperation.QUERY -> false
        AutocorrectUserDictionaryOperation.UPSERT -> originUiRequestId == 0L || entry == null
        AutocorrectUserDictionaryOperation.DELETE -> originUiRequestId == 0L || entryId == 0L
    }
    if (incomplete) return null
    return AutocorrectUserDictionaryRequest(
        requestId = requestId,
        operation = operation,
        originUiRequestId = originUiRequestId,
        languageTags = languageTags,
        afterId = afterId,
        limit = limit,
        entryId = entryId,
        entry = entry,
    )
}

fun userDictionaryResultBundle(
    requestId: Long,
    status: AutocorrectUserDictionaryStatus,
    entries: List<AutocorrectUserDictionaryEntry> = emptyList(),
    nextAfterId: Long? = null,
) = Bundle().apply {
    putLong(DictionaryKeys.REQUEST_ID, requestId)
    putString(DictionaryKeys.STATUS, status.name)
    putParcelableArrayList(
        DictionaryKeys.ENTRIES,
        entries.asSequence()
            .take(AutocorrectPluginContract.MAX_USER_DICTIONARY_PAGE_SIZE)
            .mapNotNull { entry -> entry.validated()?.takeIf { it.id > 0L }?.toDictionaryBundle() }
            .toCollection(ArrayList()),
    )
    putLong(DictionaryKeys.NEXT_AFTER_ID, nextAfterId?.takeIf { it > 0L } ?: 0L)
}

fun userDictionaryResultFromBundle(
    bundle: Bundle,
): Pair<Long, AutocorrectUserDictionaryPage> {
    val requestId = bundle.raw(DictionaryKeys.REQUEST_ID) as? Long ?: 0L
    val statusName = bundle.raw(DictionaryKeys.STATUS)
    val status = AutocorrectUserDictionaryStatus.entries.firstOrNull { it.name == statusName }
        ?: AutocorrectUserDictionaryStatus.INVALID
    val rawEntries = bundle.raw(DictionaryKeys.ENTRIES) as? ArrayList<*>
    val entries = rawEntries.orEmpty().asSequence()
        .filterIsInstance<Bundle>()
        .take(AutocorrectPluginContract.MAX_USER_DICTIONARY_PAGE_SIZE)
        .mapNotNull { it.toDictionaryEntry()?.takeIf { entry -> entry.id > 0L } }
        .toList()
    val rawNextAfterId = bundle.raw(DictionaryKeys.NEXT_AFTER_ID) as? Long
    val validIds = requestId > 0L && rawNextAfterId != null && rawNextAfterId >= 0L
    // A complete page has one decoded row per input; this also rejects oversized pages.
    val completePage = rawEntries?.size == entries.size
    return requestId to AutocorrectUserDictionaryPage(
        status = if (validIds && completePage) status else AutocorrectUserDictionaryStatus.INVALID,
        entries = entries,
        nextAfterId = rawNextAfterId?.takeIf { it > 0L },
    )
}

private fun AutocorrectUserDictionaryEntry.toDictionaryBundle() = Bundle().apply {
    putLong(DictionaryKeys.ID, id)
    putString(DictionaryKeys.WORD, word)
    putInt(DictionaryKeys.FREQUENCY, frequency)
    putString(DictionaryKeys.LANGUAGE_TAG, languageTag)
    putString(DictionaryKeys.SHORTCUT, shortcut)
}

private fun Bundle.toDictionaryEntry(): AutocorrectUserDictionaryEntry? {
    val id = raw(DictionaryKeys.ID) as? Long ?: return null
    val word = raw(DictionaryKeys.WORD) as? String ?: return null
    val frequency = raw(DictionaryKeys.FREQUENCY) as? Int ?: return null
    val rawLanguageTag = raw(DictionaryKeys.LANGUAGE_TAG)
    if (rawLanguageTag != null && rawLanguageTag !is String) return null
    val rawShortcut = raw(DictionaryKeys.SHORTCUT)
    if (rawShortcut != null && rawShortcut !is String) return null
    return AutocorrectUserDictionaryEntry(
        id = id,
        word = word,
        frequency = frequency,
        languageTag = rawLanguageTag,
        shortcut = rawShortcut,
    ).validated()
}

private fun String.validDictionaryText(limit: Int = AutocorrectPluginContract.MAX_USER_DICTIONARY_TEXT_CHARS) =
    length <= limit && '\u0000' !in this

private fun AutocorrectUserDictionaryEntry.validated(): AutocorrectUserDictionaryEntry? {
    if (word.isBlank() || !word.validDictionaryText() || id < 0L || frequency !in DictionaryLimits.FREQUENCY) {
        return null
    }
    val canonicalTag = languageTag?.let { it.canonicalLanguageTag() ?: return null }
    if (shortcut?.validDictionaryText() == false) return null
    return copy(languageTag = canonicalTag, shortcut = shortcut?.takeIf(String::isNotEmpty))
}

private fun String.canonicalLanguageTag(): String? {
    if (isBlank() || !validDictionaryText(AutocorrectPluginContract.MAX_USER_DICTIONARY_LANGUAGE_TAG_CHARS)) return null
    return runCatching {
        Locale.Builder().setLanguageTag(this).build()
    }.getOrNull()?.takeIf { it.language.isNotEmpty() }?.toLanguageTag()
}

private const val INVALID_LANGUAGE_TAG = "!"

private fun Bundle.nonNegativeLong(key: String) = (raw(key) as? Long)?.coerceAtLeast(0L)

@Suppress("DEPRECATION")
private fun Bundle.raw(key: String): Any? = get(key)

private object DictionaryKeys {
    const val REQUEST_ID = "udRequestId"
    const val OPERATION = "udOperation"
    const val ORIGIN_UI_REQUEST_ID = "udOriginUiRequestId"
    const val LANGUAGE_TAGS = "udLanguageTags"
    const val AFTER_ID = "udAfterId"
    const val LIMIT = "udLimit"
    const val ENTRY = "udEntry"
    const val STATUS = "udStatus"
    const val ENTRIES = "udEntries"
    const val NEXT_AFTER_ID = "udNextAfterId"
    const val ID = "udId"
    const val WORD = "udWord"
    const val FREQUENCY = "udFrequency"
    const val LANGUAGE_TAG = "udLanguageTag"
    const val SHORTCUT = "udShortcut"
}

private object DictionaryLimits {
    val FREQUENCY = 0..255
}
