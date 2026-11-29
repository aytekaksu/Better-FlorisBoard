/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.nlp.plugin

import dev.patrickgold.florisboard.ime.dictionary.SystemUserDictionaryDatabase
import dev.patrickgold.florisboard.ime.dictionary.UserDictionaryEntry
import dev.patrickgold.florisboard.ime.dictionary.storedUserDictionaryLocale
import dev.patrickgold.florisboard.ime.dictionary.strictUserDictionaryLocale
import org.florisboard.autocorrect.api.AutocorrectUserDictionaryEntry
import org.florisboard.autocorrect.api.AutocorrectUserDictionaryOperation
import org.florisboard.autocorrect.api.AutocorrectUserDictionaryPage
import org.florisboard.autocorrect.api.AutocorrectUserDictionaryRequest
import org.florisboard.autocorrect.api.AutocorrectUserDictionaryStatus.INVALID
import org.florisboard.autocorrect.api.AutocorrectUserDictionaryStatus.OK
import org.florisboard.autocorrect.api.AutocorrectUserDictionaryStatus.UNAVAILABLE

private val invalidPage = AutocorrectUserDictionaryPage(INVALID)
private val unavailablePage = AutocorrectUserDictionaryPage(UNAVAILABLE)

/** Run an authorized request on I/O. Resolve the store only after validating the input. */
internal fun performUserDictionaryRequest(
    request: AutocorrectUserDictionaryRequest,
    allowedLanguageTags: List<String>,
    database: () -> SystemUserDictionaryDatabase,
): AutocorrectUserDictionaryPage = when (request.operation) {
    AutocorrectUserDictionaryOperation.QUERY -> {
        val locales = allowedLanguageTags.mapNotNull(::strictUserDictionaryLocale)
        if (locales.size != allowedLanguageTags.size) return invalidPage
        val page = database().queryPage(request.afterId, request.limit, locales) ?: return unavailablePage
        AutocorrectUserDictionaryPage(OK, page.entries.mapNotNull { it.toPluginEntry() }, page.nextAfterId)
    }
    AutocorrectUserDictionaryOperation.UPSERT -> {
        val entry = request.entry?.toStorageEntry() ?: return invalidPage
        val persisted = if (entry.id == 0L) {
            entry.copy(id = database().insertReturningId(entry) ?: return unavailablePage)
        } else {
            val status = mutationStatus(database().updateById(entry))
            if (status != OK) return AutocorrectUserDictionaryPage(status)
            entry
        }
        val result = persisted.toPluginEntry() ?: return unavailablePage
        AutocorrectUserDictionaryPage(OK, listOf(result))
    }
    AutocorrectUserDictionaryOperation.DELETE -> {
        if (request.entryId <= 0L) return invalidPage
        AutocorrectUserDictionaryPage(mutationStatus(database().deleteById(request.entryId)))
    }
}

private fun mutationStatus(rows: Int?) = when (rows) {
    1 -> OK
    0 -> INVALID
    else -> UNAVAILABLE
}

private fun AutocorrectUserDictionaryEntry.toStorageEntry(): UserDictionaryEntry? {
    val locale = languageTag?.let {
        val parsed = strictUserDictionaryLocale(it) ?: return null
        val storage = parsed.toString()
        if (storage.isEmpty() || storedUserDictionaryLocale(storage)?.toLanguageTag() != parsed.toLanguageTag()) {
            return null
        }
        storage
    }
    return UserDictionaryEntry(id = id, word = word, freq = frequency, locale = locale, shortcut = shortcut)
}

private fun UserDictionaryEntry.toPluginEntry(): AutocorrectUserDictionaryEntry? {
    val languageTag = locale?.let { storedUserDictionaryLocale(it)?.toLanguageTag() ?: return null }
    return AutocorrectUserDictionaryEntry(id, word, freq, languageTag, shortcut)
}
