/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.keyboard

import android.content.Context
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.keyboardExtensionRepository
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.popup.PopupMapping
import dev.patrickgold.florisboard.ime.text.key.KeyType
import dev.patrickgold.florisboard.ime.text.keyboard.TextKey
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyboard
import dev.patrickgold.florisboard.lib.devtools.LogTopic
import dev.patrickgold.florisboard.lib.devtools.flogDebug
import dev.patrickgold.florisboard.lib.devtools.flogWarning
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import dev.patrickgold.florisboard.lib.io.DefaultJsonConfig
import dev.patrickgold.florisboard.lib.io.ZipUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import org.florisboard.lib.kotlin.DeferredResult
import org.florisboard.lib.kotlin.runCatchingAsync

private data class LTN(
    val type: LayoutType,
    val name: ExtensionComponentName,
)

data class CachedLayout(
    val type: LayoutType,
    val name: ExtensionComponentName,
    val meta: LayoutArrangementComponent,
    val arrangement: LayoutArrangement,
)

private class GenerationCache<K, V> {
    private val entries = hashMapOf<K, DeferredResult<V>>()
    private val guard = Mutex()
    private var generation = -1L

    suspend fun load(
        scope: CoroutineScope,
        requestedGeneration: Long,
        key: K,
        description: String,
        create: CoroutineScope.() -> DeferredResult<V>,
    ): V = guard.withLock {
        if (requestedGeneration > generation) {
            entries.clear()
            generation = requestedGeneration
        }
        if (requestedGeneration < generation) {
            // An older computation must not put a stale entry back after a refresh.
            return@withLock scope.create()
        }
        entries[key]?.also {
            flogDebug(LogTopic.LAYOUT_MANAGER) { "Using cached $description" }
        } ?: run {
            flogDebug(LogTopic.LAYOUT_MANAGER) { "Loading $description" }
            scope.create().also { entries[key] = it }
        }
    }.await().getOrThrow()
}

data class DebugLayoutComputationResult(
    val main: Result<CachedLayout?>,
    val mod: Result<CachedLayout?>,
    val ext: Result<CachedLayout?>,
) {
    fun allLayoutsSuccess(): Boolean {
        return main.isSuccess && mod.isSuccess && ext.isSuccess
    }
}

/** Loads and caches keyboard layouts and popup mappings. */
class LayoutManager(context: Context) {
    private val prefs by FlorisPreferenceStore
    private val appContext by context.appContext()
    private val keyboardExtensionRepository by context.keyboardExtensionRepository()

    private val layoutCache = GenerationCache<LTN, CachedLayout>()
    private val popupMappingCache = GenerationCache<ExtensionComponentName, PopupMapping>()
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    val debugLayoutComputationResultFlow = MutableStateFlow<DebugLayoutComputationResult?>(null)

    private fun loadLayoutAsync(
        ltn: LTN?,
        allowNullLTN: Boolean,
        snapshot: KeyboardExtensionSnapshot,
    ) = ioScope.runCatchingAsync {
        if (!allowNullLTN) {
            requireNotNull(ltn) { "Invalid argument value for 'ltn': null" }
        }
        if (ltn == null) {
            return@runCatchingAsync null
        }
        layoutCache.load(this, snapshot.generation, ltn, "layout: type=${ltn.type}") {
            val meta = snapshot.layouts[ltn.type]?.get(ltn.name)
                ?: error("No indexed entry found for ${ltn.type} - ${ltn.name}")
            val sourceRef = snapshot.sourceRefs[ltn.name.extensionId]
                ?: error("Extension ${ltn.name.extensionId} source not found")
            val path = meta.arrangementFile(ltn.type)
            async {
                runCatching {
                    val jsonStr = ZipUtils.readFileFromArchive(appContext, sourceRef, path).getOrThrow()
                    val arrangement = DefaultJsonConfig.decodeFromString<LayoutArrangement>(jsonStr)
                    CachedLayout(ltn.type, ltn.name, meta, arrangement)
                }
            }
        }
    }

    private fun loadPopupMappingAsync(
        snapshot: KeyboardExtensionSnapshot,
        subtype: Subtype? = null,
    ) = ioScope.runCatchingAsync {
        val name = subtype?.popupMapping ?: extCorePopupMapping("default")
        popupMappingCache.load(this, snapshot.generation, name, "popup mapping") {
            val meta = snapshot.popupMappings[name]
                ?: error("No indexed entry found for $name")
            val sourceRef = snapshot.sourceRefs[name.extensionId]
                ?: error("Extension ${name.extensionId} source not found")
            val path = meta.mappingFile()
            async {
                runCatching {
                    val jsonStr = ZipUtils.readFileFromArchive(appContext, sourceRef, path).getOrThrow()
                    DefaultJsonConfig.decodeFromString<PopupMapping>(jsonStr)
                }
            }
        }
    }

    /** Stack extension, main and modifier rows. A failed component leaves the others usable. */
    private suspend fun mergeLayouts(
        keyboardMode: KeyboardMode,
        subtype: Subtype,
        main: LTN? = null,
        modifier: LTN? = null,
        extension: LTN? = null,
        snapshot: KeyboardExtensionSnapshot,
    ): TextKeyboard {
        val extendedPopupsDefault = loadPopupMappingAsync(snapshot)
        val extendedPopups = loadPopupMappingAsync(snapshot, subtype)

        fun Result<CachedLayout?>.layoutOrWarn(role: String) = onFailure {
            flogWarning { "Layout load failed: mode=$keyboardMode, role=$role, error=${it.javaClass.simpleName}" }
        }.getOrNull()

        val mainLayoutResult = loadLayoutAsync(main, allowNullLTN = false, snapshot = snapshot).await()
        val mainLayout = mainLayoutResult.layoutOrWarn("main")
        val modifierToLoad = mainLayout?.meta?.modifier?.let { name ->
            // An explicit modifier replaces the default name. Modes without a default use character modifiers.
            LTN(modifier?.type ?: LayoutType.CHARACTERS_MOD, name)
        } ?: modifier
        val modifierLayoutResult = loadLayoutAsync(modifierToLoad, allowNullLTN = true, snapshot = snapshot).await()
        val modifierLayout = modifierLayoutResult.layoutOrWarn("modifier")
        val extensionLayoutResult = loadLayoutAsync(extension, allowNullLTN = true, snapshot = snapshot).await()
        val extensionLayout = extensionLayoutResult.layoutOrWarn("extension")

        debugLayoutComputationResultFlow.value = DebugLayoutComputationResult(
            main = mainLayoutResult,
            mod = modifierLayoutResult,
            ext = extensionLayoutResult,
        )

        val computedArrangement: ArrayList<Array<TextKey>> = arrayListOf()
        fun addRow(row: List<AbstractKeyData>) {
            computedArrangement.add(Array(row.size) { TextKey(row[it]) })
        }

        for (row in extensionLayout?.arrangement.orEmpty()) {
            addRow(row)
        }

        val mainRows = mainLayout?.arrangement.orEmpty()
        for ((index, row) in mainRows.withIndex()) {
            if (modifierLayout != null && index == mainRows.lastIndex) {
                // The first modifier row places the last main row at its spacer key.
                val merged = arrayListOf<TextKey>()
                for (modKey in modifierLayout.arrangement.firstOrNull().orEmpty()) {
                    if (modKey is TextKeyData && modKey.code == 0) {
                        row.mapTo(merged, ::TextKey)
                    } else {
                        merged.add(TextKey(modKey))
                    }
                }
                computedArrangement.add(merged.toTypedArray())
            } else {
                addRow(row)
            }
        }
        for ((index, row) in modifierLayout?.arrangement.orEmpty().withIndex()) {
            if (mainLayout == null || index > 0) {
                addRow(row)
            }
        }

        if (keyboardMode == KeyboardMode.CHARACTERS && computedArrangement.isNotEmpty()) {
            val symbols = computeKeyboardAsync(KeyboardMode.SYMBOLS, subtype, snapshot).await().arrangement
            // Number hints align at the top; other symbols align at the bottom.
            if (prefs.keyboard.hintedNumberRowEnabled.get() && symbols.isNotEmpty()) {
                addRowHints(computedArrangement.first(), symbols.first(), KeyType.NUMERIC)
            }
            val offset = computedArrangement.size - symbols.size
            for ((index, row) in computedArrangement.withIndex()) {
                val symbolRow = symbols.getOrNull(index - offset) ?: continue
                addRowHints(row, symbolRow, KeyType.CHARACTER)
            }
        }

        return TextKeyboard(
            arrangement = computedArrangement.toTypedArray(),
            mode = keyboardMode,
            extendedPopupMapping = extendedPopups.await().onFailure {
                flogWarning(LogTopic.LAYOUT_MANAGER) { "Popup mapping failed: subtype (${it.javaClass.simpleName})" }
            }.getOrNull(),
            extendedPopupMappingDefault = extendedPopupsDefault.await().onFailure {
                flogWarning(LogTopic.LAYOUT_MANAGER) { "Popup mapping failed: default (${it.javaClass.simpleName})" }
            }.getOrNull()
        )
    }

    private fun addRowHints(main: Array<TextKey>, hint: Array<TextKey>, hintType: KeyType) {
        for (index in 0 until minOf(main.size, hint.size)) {
            val hintKey = hint[index].data.compute(DefaultComputingEvaluator)
            if (hintKey?.type != hintType) continue
            when (hintType) {
                KeyType.CHARACTER -> main[index].computedSymbolHint = hintKey
                KeyType.NUMERIC -> main[index].computedNumberHint = hintKey
                else -> Unit
            }
        }
    }

    /** Computes a keyboard for [keyboardMode] and [subtype]. */
    fun computeKeyboardAsync(
        keyboardMode: KeyboardMode,
        subtype: Subtype,
    ): Deferred<TextKeyboard> = computeKeyboardAsync(keyboardMode, subtype, keyboardExtensionRepository.snapshot.value)

    private fun computeKeyboardAsync(
        keyboardMode: KeyboardMode,
        subtype: Subtype,
        snapshot: KeyboardExtensionSnapshot,
    ): Deferred<TextKeyboard> = ioScope.async {
        val mainType = when (keyboardMode) {
            KeyboardMode.CHARACTERS -> LayoutType.CHARACTERS
            KeyboardMode.SYMBOLS -> LayoutType.SYMBOLS
            KeyboardMode.SYMBOLS2 -> LayoutType.SYMBOLS2
            KeyboardMode.NUMERIC -> LayoutType.NUMERIC
            KeyboardMode.NUMERIC_ADVANCED -> LayoutType.NUMERIC_ADVANCED
            KeyboardMode.PHONE -> LayoutType.PHONE
            KeyboardMode.PHONE2 -> LayoutType.PHONE2
            else -> null
        }
        val main = mainType?.let { type -> LTN(type, checkNotNull(subtype.layoutMap[type])) }
        val modifierType = when (keyboardMode) {
            KeyboardMode.CHARACTERS -> LayoutType.CHARACTERS_MOD
            KeyboardMode.SYMBOLS -> LayoutType.SYMBOLS_MOD
            KeyboardMode.SYMBOLS2 -> LayoutType.SYMBOLS2_MOD
            else -> null
        }
        val modifier = modifierType?.let { LTN(it, extCoreLayout("default")) }
        val includeNumberRow = keyboardMode == KeyboardMode.SYMBOLS ||
            (keyboardMode == KeyboardMode.CHARACTERS && prefs.keyboard.numberRow.get())
        val extension = if (includeNumberRow) LTN(LayoutType.NUMERIC_ROW, subtype.layoutMap.numericRow) else null
        return@async mergeLayouts(keyboardMode, subtype, main, modifier, extension, snapshot)
    }

    /**
     * Called when the application is destroyed. Used to cancel any pending coroutines.
     */
    fun onDestroy() {
        ioScope.cancel()
    }
}
