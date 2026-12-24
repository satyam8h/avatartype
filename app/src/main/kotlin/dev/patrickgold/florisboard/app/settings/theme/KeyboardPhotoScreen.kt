/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.app.settings.theme

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.ime.theme.PhotoAdjustment
import dev.patrickgold.florisboard.ime.theme.PhotoBackground
import dev.patrickgold.florisboard.ime.theme.PhotoBlur
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.florisboard.lib.android.showLongToast
import org.florisboard.lib.compose.FlorisButtonBar
import org.florisboard.lib.compose.FlorisIconButton
import org.florisboard.lib.compose.autoMirrorForRtl
import org.florisboard.lib.compose.stringRes
import kotlin.math.roundToInt

private val AdjustmentSaver = listSaver<PhotoAdjustment, Float>(
    save = { listOf(it.zoom, it.centerX, it.centerY, it.brightness, it.blur, it.keyAlpha) },
    restore = { PhotoAdjustment(it[0], it[1], it[2], it[3], it[4], it[5]) },
)

/**
 * Lets the user place and tune the keyboard photo. Nothing changes on the keyboard before "Apply".
 *
 * @param isNew whether this is about a photo that was just picked, or the one already in use.
 */
@Composable
fun KeyboardPhotoScreen(isNew: Boolean) = FlorisScreen {
    title = stringRes(R.string.settings__keyboard_photo__title)
    previewFieldVisible = false

    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val errorText = stringRes(R.string.pref__theme__photo__error)

    val keyboardAspect = rememberSaveable { PhotoBackground.keyboardAspect }
    var adjustment by rememberSaveable(stateSaver = AdjustmentSaver) {
        mutableStateOf(if (isNew) PhotoAdjustment() else PhotoBackground.savedAdjustment(context))
    }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var blurred by remember { mutableStateOf<Bitmap?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val loaded = PhotoBackground.loadPreview(context, isNew)
        if (loaded == null) {
            context.showLongToast(errorText)
            navController.popBackStack()
            return@LaunchedEffect
        }
        photo = loaded
        // While a blur is worked out, only the newest slider position waits.
        snapshotFlow { adjustment.blur }.conflate().collect { amount ->
            blurred = withContext(Dispatchers.Default) { PhotoBlur.blur(loaded, amount) }
        }
    }

    fun cancel() {
        if (isSaving) return
        if (isNew) PhotoBackground.discardPicked(context)
        navController.popBackStack()
    }

    navigationIcon {
        FlorisIconButton(
            onClick = { cancel() },
            modifier = Modifier.autoMirrorForRtl(),
            icon = Icons.AutoMirrored.Filled.ArrowBack,
        )
    }

    bottomBar {
        FlorisButtonBar {
            ButtonBarTextButton(text = stringRes(R.string.action__reset), enabled = !isSaving) {
                adjustment = PhotoAdjustment()
            }
            ButtonBarSpacer()
            ButtonBarTextButton(text = stringRes(R.string.action__cancel), enabled = !isSaving) {
                cancel()
            }
            ButtonBarButton(text = stringRes(R.string.action__apply), enabled = photo != null && !isSaving) {
                isSaving = true
                scope.launch {
                    PhotoBackground.apply(context, isNew, adjustment, keyboardAspect).fold(
                        onSuccess = { version ->
                            prefs.theme.photoBackground.set(version)
                            navController.popBackStack()
                        },
                        onFailure = { cause ->
                            isSaving = false
                            context.showLongToast("$errorText ${cause.message ?: cause}")
                        },
                    )
                }
            }
        }
    }

    content {
        BackHandler { cancel() }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PhotoPreview(
                photo = blurred,
                adjustment = { adjustment },
                keyboardAspect = keyboardAspect,
                onChange = { adjustment = it },
            )
            Text(
                modifier = Modifier.padding(top = 8.dp),
                text = stringRes(R.string.settings__keyboard_photo__hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            PercentSlider(
                label = stringRes(R.string.settings__keyboard_photo__brightness),
                value = adjustment.brightness,
                range = PhotoAdjustment.MinBrightness..1f,
                percent = adjustment.brightness,
                onChange = { adjustment = adjustment.copy(brightness = it) },
            )
            PercentSlider(
                label = stringRes(R.string.settings__keyboard_photo__blur),
                value = adjustment.blur,
                range = 0f..1f,
                percent = adjustment.blur,
                onChange = { adjustment = adjustment.copy(blur = it) },
            )
            PercentSlider(
                label = stringRes(R.string.settings__keyboard_photo__keys),
                value = adjustment.keyAlpha,
                range = 0f..PhotoAdjustment.MaxKeyAlpha,
                percent = adjustment.keyAlpha / PhotoAdjustment.MaxKeyAlpha,
                onChange = { adjustment = adjustment.copy(keyAlpha = it) },
            )
        }
    }
}

@Composable
private fun PercentSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    percent: Float,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(modifier = Modifier.weight(1f), text = label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = "${(percent * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            modifier = Modifier.semantics { contentDescription = label },
            value = value,
            onValueChange = onChange,
            valueRange = range,
        )
    }
}

/** The photo behind sample keys, in the shape of the user's keyboard. */
@Composable
private fun PhotoPreview(
    photo: Bitmap?,
    adjustment: () -> PhotoAdjustment,
    keyboardAspect: Float,
    onChange: (PhotoAdjustment) -> Unit,
) {
    val description = stringRes(R.string.settings__keyboard_photo__preview)
    val textMeasurer = rememberTextMeasurer(cacheSize = 40)
    val image = remember(photo) { photo?.asImageBitmap() }
    // The blurred copy can be a pixel off after shrinking, which doesn't matter for the shape.
    val photoAspect = if (photo == null) 1f else photo.width.toFloat() / photo.height

    Canvas(
        modifier = Modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .aspectRatio(keyboardAspect)
            .clip(RoundedCornerShape(12.dp))
            .semantics { contentDescription = description }
            .pointerInput(photoAspect, keyboardAspect) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    onChange(
                        adjustment().moved(
                            photoAspect, keyboardAspect,
                            x = centroid.x / size.width,
                            y = centroid.y / size.height,
                            panX = pan.x / size.width,
                            panY = pan.y / size.height,
                            zoomBy = zoom,
                        )
                    )
                }
            },
    ) {
        drawRect(Color(0xFF121212))
        if (image == null) return@Canvas
        // Read while drawing only, so dragging doesn't rebuild the preview.
        val current = adjustment()
        val crop = current.crop(photoAspect, keyboardAspect)
        withTransform({
            scale(
                scaleX = size.width / (crop.width * image.width),
                scaleY = size.height / (crop.height * image.height),
                pivot = Offset.Zero,
            )
            translate(-crop.left * image.width, -crop.top * image.height)
        }) {
            drawImage(image)
        }
        drawRect(Color.Black, alpha = 1f - current.brightness)
        drawSampleKeys(textMeasurer, current.keyAlpha)
    }
}

private val SampleRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

private fun DrawScope.drawSampleKeys(textMeasurer: TextMeasurer, keyAlpha: Float) {
    val unit = size.width / 10
    val barHeight = size.height * 0.14f
    val rowHeight = size.height * 0.177f
    val style = TextStyle(fontSize = (rowHeight * 0.36f).toSp())

    fun text(label: String, middleX: Float, middleY: Float) {
        val text = textMeasurer.measure(label, style)
        drawText(text, Color.White, Offset(middleX - text.size.width / 2f, middleY - text.size.height / 2f))
    }

    fun key(label: String, left: Float, row: Int, width: Float, alpha: Float) {
        val top = barHeight + row * rowHeight
        val gapX = unit * 0.06f
        val gapY = rowHeight * 0.08f
        drawRoundRect(
            color = Color.White.copy(alpha = alpha.coerceIn(0f, 1f)),
            topLeft = Offset(left + gapX, top + gapY),
            size = Size(width - 2 * gapX, rowHeight - 2 * gapY),
            cornerRadius = CornerRadius(unit * 0.12f),
        )
        if (label.isNotEmpty()) text(label, left + width / 2, top + rowHeight / 2)
    }

    listOf("the", "hello", "haan").forEachIndexed { index, word ->
        text(word, size.width * (2 * index + 1) / 6, barHeight / 2)
    }
    SampleRows.forEachIndexed { row, letters ->
        val start = (size.width - letters.length * unit) / 2
        letters.forEachIndexed { index, letter -> key(letter.toString(), start + index * unit, row, unit, keyAlpha) }
    }
    key("", 0f, 2, unit * 1.5f, keyAlpha)
    key("", size.width - unit * 1.5f, 2, unit * 1.5f, keyAlpha)
    key("?123", 0f, 3, unit * 1.5f, keyAlpha)
    key(",", unit * 1.5f, 3, unit, keyAlpha)
    key("", unit * 2.5f, 3, unit * 5f, keyAlpha)
    key(".", unit * 7.5f, 3, unit, keyAlpha)
    key("", unit * 8.5f, 3, unit * 1.5f, keyAlpha * 2)
}
