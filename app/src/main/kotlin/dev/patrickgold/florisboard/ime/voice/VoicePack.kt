/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.voice

import android.content.Context
import android.net.Uri
import com.avatartype.voice.VoiceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The speech model. It is too big for the app (70 MB), and the app has no internet access, so the user downloads it with the
 * browser and picks the file. It is copied to a place that backups leave out.
 */
object VoicePack {
    private const val MaxSize = 400L * 1024 * 1024

    private val _isInstalled = MutableStateFlow<Boolean?>(null)
    val isInstalled = _isInstalled.asStateFlow()

    fun file(context: Context) = File(File(context.noBackupFilesDir, "voice"), "hindi.gguf")

    fun refresh(context: Context): Boolean = file(context).isFile.also { _isInstalled.value = it }

    /** Copies the picked file and tries it. The old pack stays if the new one is no good. */
    suspend fun install(context: Context, source: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        val target = file(context)
        val copy = File(target.parentFile, "new.gguf")
        try {
            target.parentFile?.mkdirs()
            val input = context.contentResolver.openInputStream(source) ?: throw IOException("the file can't be read")
            input.use { from ->
                copy.outputStream().use { to ->
                    val buffer = ByteArray(1 shl 16)
                    var size = 0L
                    while (true) {
                        val n = from.read(buffer)
                        if (n < 0) break
                        size += n
                        // A picked film shouldn't fill the phone.
                        if (size > MaxSize) throw IOException("not a voice pack")
                        to.write(buffer, 0, n)
                    }
                }
            }
            VoiceEngine.open(copy, 1).close()
            if (!copy.renameTo(target)) throw IOException("the file can't be saved")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            copy.delete()
            refresh(context)
        }
    }

    fun remove(context: Context) {
        file(context).delete()
        refresh(context)
    }
}
