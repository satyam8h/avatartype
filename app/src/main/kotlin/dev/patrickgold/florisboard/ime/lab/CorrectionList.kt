/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.lab

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/**
 * The words autocorrect has changed, so that the owner can report wrong ones. Only filled if the owner has switched it
 * on, never in private fields, and only single words, without the text around them. It stays on the phone, isn't part of
 * a backup, and is deleted together with the learned words.
 */
object CorrectionList {
    private const val MaxEntries = 300
    private const val FileName = "learned/corrections.txt"

    data class Entry(val typed: String, val correction: String, val isTakenBack: Boolean)

    // One at a time, so that the file always ends up with the newest list.
    private val scope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + SupervisorJob())
    private val _entries = MutableStateFlow(listOf<Entry>())
    val entries = _entries.asStateFlow()
    private var isLoaded = false

    private fun file(context: Context) = File(context.noBackupFilesDir, FileName)

    fun load(context: Context) = update(context, isChange = false) { it }

    fun add(context: Context, typed: String, correction: String) = update(context) {
        (it + Entry(typed, correction, isTakenBack = false)).takeLast(MaxEntries)
    }

    fun markTakenBack(context: Context, typed: String, correction: String) = update(context) { entries ->
        val index = entries.indexOfLast { it.typed == typed && it.correction == correction }
        if (index < 0) entries else entries.toMutableList().also { it[index] = it[index].copy(isTakenBack = true) }
    }

    fun clear(context: Context) = update(context) { emptyList() }

    private fun update(context: Context, isChange: Boolean = true, change: (List<Entry>) -> List<Entry>) {
        scope.launch {
            try {
                val file = file(context)
                if (!isLoaded) {
                    if (file.isFile) {
                        _entries.value = file.readLines().map { it.split('\t') }.filter { it.size == 3 }
                            .map { Entry(it[0], it[1], it[2] == "1") }
                    }
                    isLoaded = true
                }
                if (!isChange) return@launch
                val new = change(_entries.value)
                _entries.value = new
                if (new.isEmpty()) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    file.writeText(new.joinToString("\n") { "${it.typed}\t${it.correction}\t${if (it.isTakenBack) 1 else 0}" })
                }
            } catch (_: IOException) {
                // Only a list for testing: never worth disturbing somebody who is typing.
            }
        }
    }

    fun asText(entries: List<Entry>) = entries.joinToString("\n") {
        "${it.typed} -> ${it.correction}" + if (it.isTakenBack) " (taken back)" else ""
    }
}
