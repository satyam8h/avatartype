/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import dev.patrickgold.florisboard.lib.devtools.flogError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.florisboard.lib.snygg.SnyggStylesheet
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The user's own picture as keyboard background (like Gboard's "My image" themes).
 *
 * The picture is scaled down and darkened once when picked, then laid over whatever theme is
 * active: the theme's colours are switched to light text on see-through keys so the picture shows.
 */
object PhotoBackground {
    private const val StoreDirName = "avatartype"
    private const val StoreFileName = "keyboard_photo.jpg"
    private const val ThemeAssetDir = "avatartype-photo"
    private const val MaxSidePx = 1600
    /** How much black is laid over the picture, so white key labels stay readable. */
    private const val DimAlpha = 0.40f

    /** Colour variables used by the built-in themes, switched to work on top of a photo. */
    private val PhotoDefines = mapOf(
        "--background" to "#121212",
        "--background-variant" to "rgba(0, 0, 0, 0.35)",
        "--surface" to "rgba(255, 255, 255, 0.16)",
        "--surface-variant" to "rgba(255, 255, 255, 0.32)",
        "--popup-surface" to "#3a3a3a",
        "--focused-popup-surface" to "#616161",
        "--on-background" to "#ffffff",
        "--on-background-disabled" to "rgba(255, 255, 255, 0.45)",
        "--on-surface" to "#ffffff",
        "--on-surface-variant" to "#d6d6d6",
        "--spacer-color" to "rgba(255, 255, 255, 0.25)",
        "--one-hand-background" to "rgba(0, 0, 0, 0.35)",
        "--one-hand-foreground" to "#eeeeee",
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun storedFile(context: Context): File = File(File(context.filesDir, StoreDirName), StoreFileName)

    fun delete(context: Context) {
        storedFile(context).delete()
    }

    /**
     * Reads the picked picture, scales it down, darkens it and stores it privately.
     *
     * @return the new version id to save in the `theme__photo_background` preference.
     */
    suspend fun import(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val source = decode(context, uri)
            val scale = minOf(1f, MaxSidePx.toFloat() / max(source.width, source.height))
            val width = (source.width * scale).roundToInt().coerceAtLeast(1)
            val height = (source.height * scale).roundToInt().coerceAtLeast(1)
            val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            Canvas(output).apply {
                drawBitmap(source, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
                drawColor(android.graphics.Color.argb((DimAlpha * 255).roundToInt(), 0, 0, 0))
            }
            source.recycle()
            val target = storedFile(context)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$StoreFileName.tmp")
            tmp.outputStream().use { out ->
                check(output.compress(Bitmap.CompressFormat.JPEG, 90, out)) { "Could not save the picture" }
            }
            output.recycle()
            check(tmp.renameTo(target)) { "Could not save the picture" }
            System.currentTimeMillis().toString()
        }
    }

    private fun decode(context: Context, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder also applies the photo's rotation from its EXIF data.
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val longest = max(info.size.width, info.size.height)
                var sample = 1
                while (longest / (sample * 2) >= MaxSidePx) {
                    sample *= 2
                }
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "Not a picture" }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MaxSidePx) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
            ?: error("Not a picture")
    }

    /**
     * Returns [info] with the photo laid under its keys, or [info] unchanged if there is no
     * photo or anything goes wrong (a broken photo must never break the keyboard).
     */
    fun applyTo(context: Context, info: ThemeManager.ThemeInfo, version: String): ThemeManager.ThemeInfo {
        if (version.isBlank()) return info
        val photo = storedFile(context)
        if (!photo.isFile) return info
        return runCatching {
            val baseDir = info.loadedDir ?: File(context.cacheDir, "loaded/photo-base")
            val assetName = "background-$version.jpg"
            val assetFile = File(File(baseDir, ThemeAssetDir), assetName)
            if (!assetFile.isFile) {
                assetFile.parentFile?.mkdirs()
                photo.copyTo(assetFile, overwrite = true)
            }
            val root = json.parseToJsonElement(info.stylesheet.toJson().getOrThrow()).jsonObject.toMutableMap()
            fun rule(name: String): MutableMap<String, kotlinx.serialization.json.JsonElement> =
                (root[name] as? JsonObject)?.toMutableMap() ?: mutableMapOf()

            (root["@defines"] as? JsonObject)?.let { defines ->
                val updated = defines.toMutableMap()
                for ((name, value) in PhotoDefines) {
                    if (updated.containsKey(name)) updated[name] = JsonPrimitive(value)
                }
                root["@defines"] = JsonObject(updated)
            }
            root["window"] = JsonObject(rule("window").apply {
                put("background", JsonPrimitive("#121212"))
                put("foreground", JsonPrimitive("#ffffff"))
                put("background-image", JsonPrimitive("uri(`flex:/$ThemeAssetDir/$assetName`)"))
                put("content-scale", JsonPrimitive("crop"))
            })
            // See-through keys with white labels, also for themes that don't use colour variables.
            root["key"] = JsonObject(rule("key").apply {
                put("background", JsonPrimitive(PhotoDefines.getValue("--surface")))
                put("foreground", JsonPrimitive("#ffffff"))
                put("shadow-elevation", JsonPrimitive("0dp"))
            })
            val stylesheet = SnyggStylesheet.fromJson(JsonObject(root).toString()).getOrThrow()
            info.copy(stylesheet = stylesheet, loadedDir = baseDir)
        }.getOrElse { cause ->
            flogError { "Could not apply keyboard photo: $cause" }
            info
        }
    }
}
