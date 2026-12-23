/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.media.emoji

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.emoji2.text.EmojiCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The emojis that this phone can really show. Checking all of them takes long enough to make the emoji panel stutter,
 * so it is done in the background, once, and before the panel is opened for the first time.
 */
object EmojiPanelCache {
    const val EmojiAssetPath = "ime/media/emoji/root.txt"

    /** The answer depends on the text field's app, which may support newer emojis than the phone. */
    private class Entry(
        val source: EmojiData,
        val emojiCompat: EmojiCompat?,
        val metadataVersion: Int,
        val emojis: EmojiDataByCategory,
    )

    private const val MaxEntries = 4

    private val guard = Mutex()

    @Volatile
    private var entries = listOf<Entry>()

    /** The result if it is already known, without waiting. */
    fun peek(source: EmojiData, emojiCompat: EmojiCompat?, metadataVersion: Int): EmojiDataByCategory? {
        return entries.firstOrNull {
            it.source === source && it.emojiCompat === emojiCompat && it.metadataVersion == metadataVersion
        }?.emojis
    }

    suspend fun get(source: EmojiData, emojiCompat: EmojiCompat?, metadataVersion: Int): EmojiDataByCategory {
        return peek(source, emojiCompat, metadataVersion) ?: withContext(Dispatchers.Default) {
            guard.withLock {
                peek(source, emojiCompat, metadataVersion) ?: check(source, emojiCompat, metadataVersion).also { emojis ->
                    entries = (listOf(Entry(source, emojiCompat, metadataVersion, emojis)) + entries).take(MaxEntries)
                }
            }
        }
    }

    suspend fun preload(context: Context, replaceAll: Boolean, metadataVersion: Int) {
        val source = withContext(Dispatchers.IO) { EmojiData.get(context, EmojiAssetPath) }
        val emojiCompat = FlorisEmojiCompat.getAsFlow(replaceAll, setAsDefaultInstance = false).value
        get(source, emojiCompat, metadataVersion)
    }

    private fun check(source: EmojiData, emojiCompat: EmojiCompat?, metadataVersion: Int): EmojiDataByCategory {
        val systemFont = Paint().apply { typeface = Typeface.DEFAULT }
        return source.byCategory.mapValues { (_, emojiSets) ->
            emojiSets.mapNotNull { emojiSet ->
                emojiSet.emojis.filter { emoji ->
                    emojiCompat?.getEmojiMatch(emoji.value, metadataVersion) == EmojiCompat.EMOJI_SUPPORTED ||
                        systemFont.hasGlyph(emoji.value)
                }.takeIf { it.isNotEmpty() }?.let { EmojiSet(it) }
            }
        }
    }
}
