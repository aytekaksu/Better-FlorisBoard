/*
 * Copyright (C) 2024-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.media.emoji

import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import dev.patrickgold.florisboard.lib.devtools.flogError
import dev.patrickgold.jetpref.datastore.model.PreferenceSerializer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class EmojiHistory(
    val pinned: List<@Serializable(with = Emoji.ValueOnlySerializer::class) Emoji>,
    val recent: List<@Serializable(with = Emoji.ValueOnlySerializer::class) Emoji>,
) {
    enum class UpdateStrategy(val isAutomatic: Boolean, val isPrepend: Boolean) {
        AUTO_SORT_PREPEND(isAutomatic = true, isPrepend = true),
        AUTO_SORT_APPEND(isAutomatic = true, isPrepend = false),
        MANUAL_SORT_PREPEND(isAutomatic = false, isPrepend = true),
        MANUAL_SORT_APPEND(isAutomatic = false, isPrepend = false);
    }

    object Serializer : PreferenceSerializer<EmojiHistory> {
        override fun serialize(value: EmojiHistory): String {
            return Json.encodeToString(value)
        }

        override fun deserialize(value: String): EmojiHistory {
            try {
                return Json.decodeFromString(value)
            } catch (e: Exception) {
                flogError { "Failed to deserialize emoji history: error=${e.javaClass.simpleName}" }
                return Empty
            }
        }
    }

    companion object {
        val Empty = EmojiHistory(emptyList(), emptyList())

        @Suppress("ConstPropertyName")
        const val MaxSizeUnlimited: Int = 0
    }
}

object EmojiHistoryHelper {
    private val emojiGuard = Mutex()

    private class Editor(history: EmojiHistory) {
        val pinned = history.pinned.toMutableList()
        val recent = history.recent.toMutableList()

        fun snapshot() = EmojiHistory(pinned.toList(), recent.toList())
    }

    private suspend fun updateHistory(
        prefs: FlorisPreferenceModel,
        skipMutation: Boolean = false,
        mutate: Editor.() -> Unit,
    ): Unit = emojiGuard.withLock {
        if (!prefs.emoji.historyEnabled.get() || skipMutation) return@withLock
        val editor = Editor(prefs.emoji.historyData.get())
        editor.mutate()
        prefs.emoji.historyData.set(editor.snapshot())
    }

    suspend fun markEmojiUsed(prefs: FlorisPreferenceModel, emoji: Emoji): Unit = updateHistory(prefs) {
        val pinnedStrategy = prefs.emoji.historyPinnedUpdateStrategy.get()
        val recentStrategy = prefs.emoji.historyRecentUpdateStrategy.get()
        val pinnedMaxSize = prefs.emoji.historyPinnedMaxSize.get()
        val recentMaxSize = prefs.emoji.historyRecentMaxSize.get()

        val pinnedIndex = pinned.indexOf(emoji)
        val isPinned = pinnedIndex != -1
        val target = if (isPinned) pinned else recent
        val index = if (isPinned) pinnedIndex else target.indexOf(emoji)
        val strategy = if (isPinned) pinnedStrategy else recentStrategy
        if (index == -1 || strategy.isAutomatic) {
            if (index != -1) target.removeAt(index)
            target.addWithStrategy(strategy, emoji)
        }

        pinned.trimToLimit(pinnedStrategy, pinnedMaxSize)
        recent.trimToLimit(recentStrategy, recentMaxSize)
    }

    suspend fun pinEmoji(prefs: FlorisPreferenceModel, emoji: Emoji): Unit = updateHistory(prefs) {
        recent.transferTo(pinned, prefs.emoji.historyPinnedUpdateStrategy.get(), emoji)
    }

    suspend fun unpinEmoji(prefs: FlorisPreferenceModel, emoji: Emoji): Unit = updateHistory(prefs) {
        pinned.transferTo(recent, prefs.emoji.historyRecentUpdateStrategy.get(), emoji)
    }

    suspend fun moveEmoji(prefs: FlorisPreferenceModel, emoji: Emoji, offset: Int): Unit =
        updateHistory(prefs, skipMutation = offset == 0) {
            val pinnedIndex = pinned.indexOf(emoji)
            val target = if (pinnedIndex != -1) pinned else recent
            val index = if (pinnedIndex != -1) pinnedIndex else target.indexOf(emoji)
            if (index != -1) target.move(index, offset)
        }

    suspend fun removeEmoji(prefs: FlorisPreferenceModel, emoji: Emoji): Unit = updateHistory(prefs) {
        if (!pinned.remove(emoji)) recent.remove(emoji)
    }

    suspend fun deleteHistory(prefs: FlorisPreferenceModel): Unit = updateHistory(prefs) {
        recent.clear()
    }

    suspend fun deletePinned(prefs: FlorisPreferenceModel): Unit = updateHistory(prefs) {
        pinned.clear()
    }

    private fun MutableList<Emoji>.transferTo(
        destination: MutableList<Emoji>,
        strategy: EmojiHistory.UpdateStrategy,
        emoji: Emoji,
    ) {
        if (remove(emoji)) destination.addWithStrategy(strategy, emoji)
    }

    private fun MutableList<Emoji>.addWithStrategy(strategy: EmojiHistory.UpdateStrategy, emoji: Emoji) {
        add(if (strategy.isPrepend) 0 else size, emoji)
    }

    private fun MutableList<Emoji>.trimToLimit(strategy: EmojiHistory.UpdateStrategy, limit: Int) {
        require(limit >= 0)
        if (limit == EmojiHistory.MaxSizeUnlimited || limit >= size) return
        if (strategy.isPrepend) {
            subList(limit, size).clear()
        } else {
            subList(0, size - limit).clear()
        }
    }

    private fun MutableList<Emoji>.move(itemIndex: Int, offset: Int) {
        val newIndex = (itemIndex + offset).coerceIn(0..<size)
        val item = removeAt(itemIndex)
        add(newIndex, item)
    }
}
