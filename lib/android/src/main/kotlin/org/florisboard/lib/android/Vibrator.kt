/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 *
 * Modified by Avatartype (2026): crisp clicks; no log line per vibration.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.florisboard.lib.android

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

fun Context.systemVibratorOrNull(): Vibrator? {
    return if (AndroidVersion.ATLEAST_API31_S) {
        this.systemServiceOrNull(VibratorManager::class)?.defaultVibrator
    } else {
        this.systemServiceOrNull(Vibrator::class)
    }?.takeIf { it.hasVibrator() }
}

fun Vibrator.vibrate(duration: Int, strength: Int, factor: Double = 1.0) {
    if (duration == 0 || strength == 0) return
    val effectiveDuration = (duration * factor).toLong().coerceAtLeast(1L)
    val effectiveStrength = when {
        this.hasAmplitudeControl() -> (255.0 * ((strength * factor) / 100.0)).toInt().coerceIn(1, 255)
        else -> VibrationEffect.DEFAULT_AMPLITUDE
    }
    val effect = VibrationEffect.createOneShot(effectiveDuration, effectiveStrength)
    this.vibrate(effect)
}

/**
 * A short, crisp click like a real key, made with the best thing this phone's vibration motor offers: a click whose
 * strength can be set, else one of the phone maker's own tuned clicks, else a very short pulse.
 *
 * @param strength 1 to 100
 * @param factor Makes repeated or less important clicks lighter, 0.0 to 1.0.
 */
fun Vibrator.click(strength: Int, factor: Double = 1.0) {
    val level = (strength * factor / 100.0).coerceIn(0.0, 1.0)
    if (level == 0.0) return
    if (AndroidVersion.ATLEAST_API30_R &&
        areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK, VibrationEffect.Composition.PRIMITIVE_TICK)
    ) {
        val primitive = if (factor < 0.5) {
            VibrationEffect.Composition.PRIMITIVE_TICK
        } else {
            VibrationEffect.Composition.PRIMITIVE_CLICK
        }
        // Weaker than this can't be felt.
        val scale = level.toFloat().coerceAtLeast(0.1f)
        vibrate(VibrationEffect.startComposition().addPrimitive(primitive, scale).compose())
        return
    }
    if (AndroidVersion.ATLEAST_API29_Q) {
        val effectId = when {
            level < 0.4 -> VibrationEffect.EFFECT_TICK
            level <= 0.8 -> VibrationEffect.EFFECT_CLICK
            else -> VibrationEffect.EFFECT_HEAVY_CLICK
        }
        val isMissing = AndroidVersion.ATLEAST_API30_R &&
            areEffectsSupported(effectId).first() == Vibrator.VIBRATION_EFFECT_SUPPORT_NO
        if (!isMissing) {
            vibrate(VibrationEffect.createPredefined(effectId))
            return
        }
    }
    val amplitude = if (hasAmplitudeControl()) {
        (255 * level).toInt().coerceIn(1, 255)
    } else {
        VibrationEffect.DEFAULT_AMPLITUDE
    }
    vibrate(VibrationEffect.createOneShot(if (factor < 0.5) 6L else 12L, amplitude))
}
