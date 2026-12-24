/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * Text clips that are too long for the clipboard database. A database row has to fit into a 2 MB cursor window, and the
 * whole history is held in memory, so the database keeps only the start of such a clip; the full text is in a private
 * file that is not part of any backup of Android.
 */
object ClipTextStorage {
    /** Clips longer than this many characters are kept in a file. */
    const val FILE_LIMIT = 20_000
    /** How much of a long clip the database keeps, for showing and searching. */
    const val PREVIEW_LENGTH = 5_000
    private const val DIR = "clip-texts"
    /** A file that no clip uses is deleted only when it is older than this, so a clip being saved is never touched. */
    private const val ORPHAN_AGE_MS = 10 * 60 * 1000L

    private fun dir(context: Context) = File(context.noBackupFilesDir, DIR)

    /** Writes [text] into a new file and returns its name. The file is complete before the name is returned. */
    fun write(context: Context, text: String): String {
        val dir = dir(context).apply { mkdirs() }
        val name = "${UUID.randomUUID()}.txt"
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        check(tmp.renameTo(File(dir, name))) { "Could not save a long clip" }
        return name
    }

    /** The text in the file, or null if the file is gone or can't be read. */
    fun read(context: Context, name: String): String? {
        if (name.contains('/') || name.contains("..")) return null
        return runCatching { File(dir(context), name).readText(Charsets.UTF_8) }.getOrNull()
    }

    /** Deletes the files no clip refers to any more: clips are deleted in many places, this catches all of them. */
    fun deleteUnused(context: Context, used: Set<String>) {
        val now = System.currentTimeMillis()
        dir(context).listFiles()?.forEach { file ->
            if (file.name !in used && now - file.lastModified() > ORPHAN_AGE_MS) {
                file.delete()
            }
        }
    }

    /** Deletes the file of a clip that is being deleted. */
    fun delete(context: Context, name: String?) {
        if (name == null || name.contains('/') || name.contains("..")) return
        File(dir(context), name).delete()
    }
}
