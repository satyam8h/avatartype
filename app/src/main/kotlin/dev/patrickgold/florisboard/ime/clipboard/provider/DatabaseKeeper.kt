/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.clipboard.provider

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.util.Log
import java.io.File

/**
 * Makes sure saved clips are never deleted by an app update.
 *
 * Room can either crash or wipe the database when it finds a version it has no migration for (for example after going
 * back to an older build). This does neither: the database is moved to `no_backup/kept-databases`, and the app starts
 * with an empty one. A damaged database is kept the same way, because Android would otherwise delete it.
 */
internal object DatabaseKeeper {
    private const val TAG = "DatabaseKeeper"
    private const val KEPT_DIR_NAME = "kept-databases"
    private const val VERSION_NOT_SET = 0
    private val FileSuffixes = listOf("", "-wal", "-shm", "-journal")

    // The default handler deletes the file when it is damaged.
    private val DoNotDelete = DatabaseErrorHandler { }

    /**
     * Call this before Room opens the database [name].
     *
     * @param readableVersions The current version and every older one that has a migration to it.
     */
    fun keepIfUnreadable(context: Context, name: String, readableVersions: Set<Int>) {
        val file = context.getDatabasePath(name)
        if (!file.isFile) return
        val label = try {
            val version = readVersion(file)
            if (version == VERSION_NOT_SET || version in readableVersions) return
            "v$version"
        } catch (_: SQLiteDatabaseCorruptException) {
            "damaged"
        } catch (e: SQLiteException) {
            // Locked, disk full and so on: says nothing about the content, so leave the file where it is.
            Log.w(TAG, "Could not check database '$name'", e)
            return
        }
        val target = File(context.noBackupFilesDir, "$KEPT_DIR_NAME/$name-$label-${System.currentTimeMillis()}")
        if (!target.mkdirs()) {
            Log.e(TAG, "Could not create ${target.path}")
            return
        }
        for (suffix in FileSuffixes) {
            val source = File(file.path + suffix)
            if (source.exists() && !source.renameTo(File(target, source.name))) {
                Log.e(TAG, "Could not move ${source.path}")
            }
        }
        Log.w(TAG, "Database '$name' ($label) can't be read by this build, kept in ${target.path}")
    }

    private fun readVersion(file: File): Int {
        // Write-ahead logging stays on, as Room uses it. Opening read-only could miss changes still in the log.
        val flags = SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
        return SQLiteDatabase.openDatabase(file.path, null, flags, DoNotDelete).use { it.version }
    }
}
