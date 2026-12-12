/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.core

import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.florisboard.lib.kotlin.collectLatestIn

val SubtypeJsonConfig = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
    isLenient = false
}

internal fun adjacentSubtypeInOrder(subtypeList: List<Subtype>, activeSubtype: Subtype): Subtype {
    var selectNextSubtype = false
    var selectedSubtype = Subtype.DEFAULT
    for (subtype in subtypeList) {
        if (selectNextSubtype) {
            selectNextSubtype = false
            selectedSubtype = subtype
        } else if (subtype == activeSubtype) {
            // A duplicate can trigger again unless it was consumed as the pending selection.
            selectNextSubtype = true
        }
    }
    return if (selectNextSubtype) subtypeList.first() else selectedSubtype
}

/** Publishes saved keyboard languages and handles language switching. */
class SubtypeManager(
    private val prefs: FlorisPreferenceModel.Localization,
    private val scope: CoroutineScope,
) {
    private val mutationMutex = Mutex()

    val subtypesFlow: StateFlow<List<Subtype>>
        field = MutableStateFlow(listOf())
    inline var subtypes
        get() = subtypesFlow.value
        private set(v) { subtypesFlow.value = v }

    val activeSubtypeFlow: StateFlow<Subtype>
        field = MutableStateFlow(Subtype.DEFAULT)
    inline var activeSubtype
        get() = activeSubtypeFlow.value
        private set(v) { activeSubtypeFlow.value = v }

    init {
        prefs.subtypes.asFlow().collectLatestIn(scope) { listRaw ->
            val list = if (listRaw.isNotBlank()) {
                SubtypeJsonConfig.decodeFromString<List<Subtype>>(listRaw)
            } else {
                emptyList()
            }
            mutationMutex.withLock {
                currentCoroutineContext().ensureActive()
                if (prefs.subtypes.get() != listRaw) return@withLock
                subtypes = list
                evaluateActiveSubtype(list)
            }
        }
    }

    private fun persistNewSubtypeList(list: List<Subtype>) = scope.launch {
        prefs.subtypes.set(SubtypeJsonConfig.encodeToString(list))
    }

    /** Picks the saved subtype, first configured subtype, or the default. */
    private suspend fun evaluateActiveSubtype(list: List<Subtype>) {
        val activeSubtypeId = prefs.activeSubtypeId.get()
        val subtype = list.find { it.id == activeSubtypeId } ?: list.firstOrNull() ?: Subtype.DEFAULT
        if (subtype.id != activeSubtypeId) {
            prefs.activeSubtypeId.set(subtype.id)
        }
        activeSubtype = subtype
    }

    /** Returns false if an equivalent language configuration already exists. */
    fun addSubtype(subtype: Subtype): Boolean {
        val current = subtypes
        if (current.any { it.equalsExcludingId(subtype) }) return false
        persistNewSubtypeList(current + subtype.copy(id = System.currentTimeMillis()))
        return true
    }

    fun getSubtypeById(id: Long): Subtype? = subtypes.find { it.id == id }

    /** An imported list can contain duplicate IDs. Edit only the first matching row. */
    fun modifySubtypeWithSameId(subtypeToModify: Subtype) {
        val current = subtypes
        val index = current.indexOfFirst { it.id == subtypeToModify.id }
        if (index < 0) return
        val updated = current.toMutableList()
        updated[index] = subtypeToModify
        persistNewSubtypeList(updated)
    }

    /** Removes one matching configured subtype. */
    fun removeSubtype(subtypeToRemove: Subtype) {
        val updated = subtypes.toMutableList()
        if (updated.remove(subtypeToRemove)) persistNewSubtypeList(updated)
    }

    fun switchToPrevSubtype() = switchToAdjacentSubtype(reverse = true)

    fun switchToNextSubtype() = switchToAdjacentSubtype(reverse = false)

    private fun switchToAdjacentSubtype(reverse: Boolean) = scope.launch {
        mutationMutex.withLock {
            val list = if (reverse) subtypes.asReversed() else subtypes
            val newActiveSubtype = adjacentSubtypeInOrder(list, activeSubtype)
            prefs.activeSubtypeId.set(newActiveSubtype.id)
            activeSubtype = newActiveSubtype
        }
    }

    fun switchToSubtypeById(id: Long) = scope.launch {
        mutationMutex.withLock {
            getSubtypeById(id)?.let { subtype ->
                activeSubtype = subtype
                prefs.activeSubtypeId.set(id)
            }
        }
    }
}
