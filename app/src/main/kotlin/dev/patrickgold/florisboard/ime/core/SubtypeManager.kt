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
        val listRaw = SubtypeJsonConfig.encodeToString(list)
        prefs.subtypes.set(listRaw)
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
        val subtypeToAdd = subtype.copy(id = System.currentTimeMillis())
        val subtypeList = subtypes
        if (subtypeList.find { it.equalsExcludingId(subtype) } != null) {
            return false
        }
        val newSubtypeList = subtypeList + subtypeToAdd
        persistNewSubtypeList(newSubtypeList)
        return true
    }

    fun getSubtypeById(id: Long): Subtype? = subtypes.find { it.id == id }

    /** Replaces the details for a configured ID. */
    fun modifySubtypeWithSameId(subtypeToModify: Subtype) {
        val subtypeList = subtypes
        val index = subtypeList.indexOfFirst { subtypeToModify.id == it.id }
        if (index >= 0 && index < subtypeList.size) {
            val newSubtypeList = subtypeList.mapIndexed { n, subtype ->
                if (n == index) {
                    subtypeToModify
                } else {
                    subtype
                }
            }
            persistNewSubtypeList(newSubtypeList)
        }
    }

    /** Removes one matching configured subtype. */
    fun removeSubtype(subtypeToRemove: Subtype) {
        val subtypeList = subtypes
        val indexToRemove = subtypeList.indexOf(subtypeToRemove)
        if (indexToRemove in subtypeList.indices) {
            val newSubtypeList = subtypeList.filterIndexed { index, _ -> index != indexToRemove }
            persistNewSubtypeList(newSubtypeList)
        }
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
            subtypes.firstOrNull { it.id == id }?.let { subtype ->
                activeSubtype = subtype
                prefs.activeSubtypeId.set(id)
            }
        }
    }
}
