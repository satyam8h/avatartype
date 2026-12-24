/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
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
 * Three files are kept privately: a clean copy of the photo, what the user chose on the "Adjust photo"
 * screen, and the finished picture. Position, brightness and blur are worked into the finished picture once,
 * so they cost nothing while typing. It is laid over whatever theme is active: the theme's colours are
 * switched to light text on see-through keys so the picture shows.
 */
object PhotoBackground {
    private const val StoreDirName = "avatartype"
    /** The finished picture. */
    private const val StoreFileName = "keyboard_photo.jpg"
    /** The clean copy. Missing for photos picked before they could be adjusted. */
    private const val OriginalFileName = "keyboard_photo_original.jpg"
    /** A photo that was picked but not applied yet. */
    private const val PickedFileName = "keyboard_photo_picked.jpg"
    private const val AdjustmentFileName = "keyboard_photo.json"
    private const val ThemeAssetDir = "avatartype-photo"
    private const val MaxOriginalSidePx = 2400
    private const val MaxWidthPx = 1600

    /**
     * Width divided by height of the keyboard as it was last shown, for the preview. Starts with the usual shape.
     */
    @Volatile
    var keyboardAspect: Float = 1.29f
        private set

    /** Called when the keyboard is laid out. Ignores the flat landscape shape: photos are fitted to portrait. */
    fun onKeyboardShown(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val aspect = width.toFloat() / height
        if (aspect in 0.8f..2f) keyboardAspect = aspect
    }

    /** Colour variables used by the built-in themes, switched to work on top of a photo. */
    private val PhotoDefines = mapOf(
        "--background" to "#121212",
        "--background-variant" to "rgba(0, 0, 0, 0.35)",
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

    private fun white(alpha: Float) = "rgba(255, 255, 255, ${(alpha * 100).roundToInt() / 100f})"

    private val json = Json { ignoreUnknownKeys = true }

    private fun file(context: Context, name: String): File = File(File(context.filesDir, StoreDirName), name)

    private fun storedFile(context: Context): File = file(context, StoreFileName)

    /** Whether the photo in use can be adjusted again. */
    fun canAdjust(context: Context): Boolean = file(context, OriginalFileName).isFile

    fun savedAdjustment(context: Context): PhotoAdjustment = runCatching {
        json.decodeFromString(PhotoAdjustment.serializer(), file(context, AdjustmentFileName).readText())
    }.getOrDefault(PhotoAdjustment())

    /** Deletes the photo and every copy of it. */
    suspend fun delete(context: Context) = withContext(Dispatchers.IO) {
        for (name in listOf(StoreFileName, OriginalFileName, PickedFileName, AdjustmentFileName)) {
            file(context, name).delete()
        }
        deleteThemeCopies(context, except = null)
    }

    /** Every loaded theme has its own copy of the finished picture in the cache. */
    private fun deleteThemeCopies(context: Context, except: String?) {
        File(context.cacheDir, "loaded").listFiles()?.forEach { themeDir ->
            File(themeDir, ThemeAssetDir).listFiles()?.forEach { if (it.name != except) it.delete() }
        }
    }

    /** Keeps a clean copy of the picture at [uri] for the "Adjust photo" screen. The keyboard doesn't change yet. */
    suspend fun pick(context: Context, uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val photo = decode(context, uri)
            save(photo, 95, file(context, PickedFileName))
        }
    }

    fun discardPicked(context: Context) {
        file(context, PickedFileName).delete()
    }

    /** Loads the clean copy at about half size, which is plenty for the preview. */
    suspend fun loadPreview(context: Context, picked: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        val file = file(context, if (picked) PickedFileName else OriginalFileName)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val large = max(bounds.outWidth, bounds.outHeight) > MaxOriginalSidePx / 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = if (large) 2 else 1 })
    }

    /**
     * Makes the finished picture. The old one stays in use if anything goes wrong.
     *
     * @param picked whether to use the newly picked photo or the one already in use.
     * @return the new version id to save in the `theme__photo_background` preference.
     */
    suspend fun apply(
        context: Context,
        picked: Boolean,
        adjustment: PhotoAdjustment,
        keyboardAspect: Float,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val source = file(context, if (picked) PickedFileName else OriginalFileName)
            val photo = checkNotNull(BitmapFactory.decodeFile(source.path)) { "The picture is gone" }
            val crop = adjustment.crop(photo.width.toFloat() / photo.height, keyboardAspect)
            val width = (crop.width * photo.width).roundToInt().coerceIn(1, MaxWidthPx)
            val height = (width / keyboardAspect).roundToInt().coerceAtLeast(1)
            val blurred = PhotoBlur.blur(photo, adjustment.blur)
            val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val visible = RectF(
                crop.left * blurred.width,
                crop.top * blurred.height,
                (crop.left + crop.width) * blurred.width,
                (crop.top + crop.height) * blurred.height,
            )
            val matrix = Matrix().apply {
                setRectToRect(visible, RectF(0f, 0f, width.toFloat(), height.toFloat()), Matrix.ScaleToFit.FILL)
            }
            Canvas(output).apply {
                drawBitmap(blurred, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
                val dim = 1f - adjustment.brightness.coerceIn(PhotoAdjustment.MinBrightness, 1f)
                drawColor(android.graphics.Color.argb((dim * 255).roundToInt(), 0, 0, 0))
            }
            save(output, 90, storedFile(context))
            if (picked) {
                check(source.renameTo(file(context, OriginalFileName))) { "Could not save the picture" }
            }
            file(context, AdjustmentFileName)
                .writeText(json.encodeToString(PhotoAdjustment.serializer(), adjustment))
            System.currentTimeMillis().toString()
        }
    }

    private fun save(picture: Bitmap, quality: Int, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.outputStream().use { out ->
            check(picture.compress(Bitmap.CompressFormat.JPEG, quality, out)) { "Could not save the picture" }
        }
        check(tmp.renameTo(target)) { "Could not save the picture" }
    }

    private fun decode(context: Context, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder also applies the photo's rotation from its EXIF data.
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val scale = MaxOriginalSidePx.toFloat() / max(info.size.width, info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(1),
                        (info.size.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "Not a picture" }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > MaxOriginalSidePx) {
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
                deleteThemeCopies(context, except = assetName)
            }
            val keyAlpha = savedAdjustment(context).keyAlpha.coerceIn(0f, PhotoAdjustment.MaxKeyAlpha)
            val keyColor = white(keyAlpha)
            val colors = PhotoDefines + mapOf("--surface" to keyColor, "--surface-variant" to white(keyAlpha * 2))
            val root = json.parseToJsonElement(info.stylesheet.toJson().getOrThrow()).jsonObject.toMutableMap()
            fun rule(name: String): MutableMap<String, kotlinx.serialization.json.JsonElement> =
                (root[name] as? JsonObject)?.toMutableMap() ?: mutableMapOf()

            (root["@defines"] as? JsonObject)?.let { defines ->
                val updated = defines.toMutableMap()
                for ((name, value) in colors) {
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
                put("background", JsonPrimitive(keyColor))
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
