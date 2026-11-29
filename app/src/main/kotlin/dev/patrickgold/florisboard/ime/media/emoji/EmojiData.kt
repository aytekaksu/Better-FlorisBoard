/*
 * Copyright (C) 2024-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.media.emoji

import android.content.Context
import dev.patrickgold.florisboard.lib.FlorisLocale
import io.github.reactivecircus.cache4k.Cache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.util.EnumMap

private const val ROOT_EMOJI_ASSET = "ime/media/emoji/root.txt"
private const val ENGLISH_EMOJI_ASSET = "ime/media/emoji/en.txt"
typealias EmojiDataByCategory = Map<EmojiCategory, List<EmojiSet>>
typealias EmojiDataBySkinTone = Map<EmojiSkinTone, List<Emoji>>

internal suspend fun <T> runEmojiAssetIo(block: () -> T): T = runInterruptible(Dispatchers.IO, block)

internal fun rootEmojiAssetLine(line: String): String =
    if (';' in line) "${line.substringBefore(';')};;" else line

data class EmojiData(
    val byCategory: EmojiDataByCategory,
    val bySkinTone: EmojiDataBySkinTone,
) {
    companion object {
        private val cache = Cache.Builder<String, EmojiData>().build()
        val Fallback = empty()

        private inline fun <reified K : Enum<K>, V> newBuckets(keys: List<K>): EnumMap<K, MutableList<V>> =
            keys.associateWithTo(EnumMap(K::class.java)) { mutableListOf() }

        fun empty(): EmojiData = EmojiData(
            byCategory = newBuckets(EmojiCategory.entries),
            bySkinTone = newBuckets(EmojiSkinTone.entries),
        )

        suspend fun get(context: Context, path: String): EmojiData = withContext(Dispatchers.IO) {
            getCached(context, path)
        }

        suspend fun get(context: Context, locale: FlorisLocale): EmojiData = withContext(Dispatchers.IO) {
            val path = runEmojiAssetIo { resolveEmojiAssetPath(context, locale) } ?: return@withContext empty()
            getCached(context, path)
        }

        private suspend fun getCached(context: Context, path: String): EmojiData = cache.get(path) {
            runEmojiAssetIo { loadEmojiDataMap(context, path) }
        }

        private fun loadEmojiDataMap(context: Context, path: String): EmojiData {
            val isRoot = path == ROOT_EMOJI_ASSET
            val sourcePath = if (isRoot) ENGLISH_EMOJI_ASSET else path
            val byCategory = newBuckets<EmojiCategory, EmojiSet>(EmojiCategory.entries)
            val bySkinTone = newBuckets<EmojiSkinTone, Emoji>(EmojiSkinTone.entries)

            var ec: EmojiCategory? = null
            var emojiEditorList: MutableList<Emoji>? = null

            fun commitEmojiEditorList() {
                emojiEditorList?.let { byCategory[ec]!!.add(EmojiSet(it)) }
                emojiEditorList = null
            }

            context.assets.open(sourcePath).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (rawLine in lines) {
                    val line = if (isRoot) rootEmojiAssetLine(rawLine) else rawLine
                    if (line.startsWith("#")) continue
                    if (line.startsWith("[")) {
                        commitEmojiEditorList()
                        ec = EmojiCategory.entries.find { it.id == line.slice(1 until (line.length - 1)) }
                        continue
                    }
                    if (line.trim().isEmpty() || ec == null) continue

                    // An unindented row ends the previous group even if this row is invalid.
                    if (!line.startsWith("\t")) commitEmojiEditorList()
                    val data = line.split(";")
                    if (data.size != 3) continue

                    val group = emojiEditorList ?: mutableListOf<Emoji>().also { emojiEditorList = it }
                    group += Emoji(
                        value = data[0].trim(),
                        name = group.firstOrNull()?.name ?: data[1].trim(),
                        keywords = data[2].split("|").map { it.trim() },
                    )
                }
                commitEmojiEditorList()
            }

            for (sets in byCategory.values) {
                for (emojiSet in sets) {
                    val base = emojiSet.emojis.singleOrNull()
                    if (base != null) {
                        for (skinTone in EmojiSkinTone.entries) {
                            bySkinTone[skinTone]!!.add(base)
                        }
                    } else {
                        for (emoji in emojiSet.emojis) {
                            bySkinTone[emoji.skinTone]!!.add(emoji)
                        }
                    }
                }
            }

            return EmojiData(byCategory, bySkinTone)
        }

        /** Finds a bundled locale file, preferring variant, then country, then language. */
        private fun resolveEmojiAssetPath(context: Context, locale: FlorisLocale): String? {
            val emojiAssets = context.assets.list("ime/media/emoji/")!!.toList()
            val makePath = { file: String -> "ime/media/emoji/$file" }
            val language = locale.language.lowercase()
            val country = locale.country.takeIf { it.isNotBlank() }
            val variant = locale.variant.takeIf { it.isNotBlank() }
            if (variant != null && country != null) {
                "${language}_${country}_${variant}.txt".takeIf { emojiAssets.contains(it) }?.let {
                    return makePath(it)
                }
            }
            if (country != null) {
                "${language}_${country}.txt".takeIf { emojiAssets.contains(it) }?.let { return makePath(it) }
            }
            "${language}.txt".takeIf { emojiAssets.contains(it) }?.let {
                return makePath(it)
            }
            return null
        }
    }
}
