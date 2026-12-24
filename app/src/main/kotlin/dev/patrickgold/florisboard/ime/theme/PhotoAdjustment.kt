/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.theme

import android.graphics.Bitmap
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The visible part of a photo, as fractions (0 to 1) of its width and height. */
data class PhotoCrop(val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * What the user chose on the "Adjust photo" screen.
 *
 * The defaults are what the keyboard looked like before the photo could be adjusted.
 *
 * @property zoom 1 shows as much of the photo as fits, larger values show less of it.
 * @property centerX middle of the visible part, as a fraction of the photo's width.
 * @property centerY middle of the visible part, as a fraction of the photo's height.
 * @property brightness 1 leaves the photo as it is, lower values lay black over it.
 * @property blur 0 is sharp, 1 the strongest blur.
 * @property keyAlpha how solid the white of the keys is.
 */
@Serializable
data class PhotoAdjustment(
    val zoom: Float = 1f,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val brightness: Float = 0.6f,
    val blur: Float = 0f,
    val keyAlpha: Float = 0.16f,
) {
    /** The part of the photo that fills the keyboard. Both aspects are width divided by height. */
    fun crop(photoAspect: Float, keyboardAspect: Float): PhotoCrop {
        val zoom = zoom.coerceIn(1f, MaxZoom)
        val width = (if (photoAspect > keyboardAspect) keyboardAspect / photoAspect else 1f) / zoom
        val height = (if (photoAspect > keyboardAspect) 1f else photoAspect / keyboardAspect) / zoom
        return PhotoCrop(
            left = (centerX - width / 2).coerceIn(0f, 1f - width),
            top = (centerY - height / 2).coerceIn(0f, 1f - height),
            width = width,
            height = height,
        )
    }

    /**
     * Moves and zooms so that the point of the photo under the fingers stays under them.
     * [x], [y], [panX] and [panY] are fractions of the keyboard's width and height.
     */
    fun moved(
        photoAspect: Float, keyboardAspect: Float,
        x: Float, y: Float, panX: Float, panY: Float, zoomBy: Float,
    ): PhotoAdjustment {
        val before = crop(photoAspect, keyboardAspect)
        val zoomed = copy(zoom = (zoom * zoomBy).coerceIn(1f, MaxZoom))
        val after = zoomed.crop(photoAspect, keyboardAspect)
        val left = before.left + x * before.width - (x + panX) * after.width
        val top = before.top + y * before.height - (y + panY) * after.height
        return zoomed.copy(
            centerX = left.coerceIn(0f, 1f - after.width) + after.width / 2,
            centerY = top.coerceIn(0f, 1f - after.height) + after.height / 2,
        )
    }

    companion object {
        const val MaxZoom = 5f
        const val MinBrightness = 0.2f
        const val MaxKeyAlpha = 0.5f

        /** Contrast wanted between the white letters and a key. Large letters need at least 3 (WCAG). */
        private const val WantedContrast = 3.5f

        /**
         * The settings a newly picked photo starts with: as bright as the letters allow.
         * Looks at the part that is visible at first, and there at the brighter spots.
         */
        fun startFor(photo: Bitmap, keyboardAspect: Float): PhotoAdjustment {
            val start = PhotoAdjustment()
            val crop = start.crop(photo.width.toFloat() / photo.height, keyboardAspect)
            val lights = FloatArray(SampleSide * SampleSide) { i ->
                val x = crop.left + crop.width * (i % SampleSide + 0.5f) / SampleSide
                val y = crop.top + crop.height * (i / SampleSide + 0.5f) / SampleSide
                light(photo.getPixel(
                    (x * photo.width).toInt().coerceIn(0, photo.width - 1),
                    (y * photo.height).toInt().coerceIn(0, photo.height - 1),
                ))
            }
            lights.sort()
            val bright = toScreen(lights[lights.size * 9 / 10])
            val lightest = toScreen(1.05f / WantedContrast - 0.05f)
            // A key shows: keyAlpha * white + (1 - keyAlpha) * brightness * photo.
            val brightness = (lightest - start.keyAlpha) / ((1 - start.keyAlpha) * bright.coerceAtLeast(0.01f))
            return start.copy(brightness = brightness.coerceIn(MinBrightness, 1f))
        }

        private const val SampleSide = 40

        /** How much light a pixel gives (relative luminance, 0 to 1). */
        private fun light(pixel: Int): Float =
            0.2126f * toLight(pixel shr 16 and 0xff) + 0.7152f * toLight(pixel shr 8 and 0xff) +
                0.0722f * toLight(pixel and 0xff)

        private fun toLight(channel: Int): Float = (channel / 255f).pow(2.2f)

        private fun toScreen(light: Float): Float = light.pow(1 / 2.2f)
    }
}

/** Blurs photos. The strength follows the photo's size, so a small preview looks like the final picture. */
object PhotoBlur {
    /** Spread of the strongest blur, as a fraction of the photo's longer side. */
    private const val MaxSpread = 0.02f
    /** Strong blurs are done on a smaller copy with this spread in pixels: quicker, and looks the same. */
    private const val WorkSpread = 4.5f

    /** Returns [photo] itself if there is nothing to blur. The result may be smaller than [photo]. */
    fun blur(photo: Bitmap, amount: Float): Bitmap {
        val spread = amount.coerceIn(0f, 1f) * MaxSpread * max(photo.width, photo.height)
        if (spread < 0.5f) return photo
        val scale = minOf(1f, WorkSpread / spread)
        val small = shrink(photo, scale)
        val sigma = spread * scale
        // Three box blurs of this radius look like a soft (Gaussian) blur with the spread sigma.
        val radius = ((sqrt(4 * sigma * sigma + 1) - 1) / 2).roundToInt().coerceAtLeast(1)
        val width = small.width
        val height = small.height
        var pixels = IntArray(width * height)
        small.getPixels(pixels, 0, width, 0, 0, width, height)
        var other = IntArray(width * height)
        repeat(3) {
            // Each pass also swaps rows and columns, so two passes blur both ways and turn the picture back.
            boxBlurTurned(pixels, other, width, height, radius)
            boxBlurTurned(other, pixels, height, width, radius)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** Shrinks in halves, because one big step would skip pixels and flicker. */
    private fun shrink(photo: Bitmap, scale: Float): Bitmap {
        val width = (photo.width * scale).roundToInt().coerceAtLeast(1)
        val height = (photo.height * scale).roundToInt().coerceAtLeast(1)
        var current = photo
        while (current.width >= width * 2 && current.height >= height * 2) {
            current = Bitmap.createScaledBitmap(current, current.width / 2, current.height / 2, true)
        }
        return Bitmap.createScaledBitmap(current, width, height, true)
    }

    private fun boxBlurTurned(from: IntArray, to: IntArray, width: Int, height: Int, radius: Int) {
        val count = 2 * radius + 1
        for (y in 0 until height) {
            val row = y * width
            var r = 0
            var g = 0
            var b = 0
            for (i in -radius..radius) {
                val p = from[row + i.coerceIn(0, width - 1)]
                r += p shr 16 and 0xff
                g += p shr 8 and 0xff
                b += p and 0xff
            }
            for (x in 0 until width) {
                to[x * height + y] = (0xff shl 24) or
                    ((r + radius) / count shl 16) or ((g + radius) / count shl 8) or ((b + radius) / count)
                val add = from[row + minOf(x + radius + 1, width - 1)]
                val drop = from[row + maxOf(x - radius, 0)]
                r += (add shr 16 and 0xff) - (drop shr 16 and 0xff)
                g += (add shr 8 and 0xff) - (drop shr 8 and 0xff)
                b += (add and 0xff) - (drop and 0xff)
            }
        }
    }
}
