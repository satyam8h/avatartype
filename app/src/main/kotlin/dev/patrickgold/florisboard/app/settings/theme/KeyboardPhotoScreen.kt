/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.app.settings.theme

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.SentimentSatisfiedAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import org.florisboard.lib.compose.FlorisIconButton
import org.florisboard.lib.compose.autoMirrorForRtl
import org.florisboard.lib.compose.stringRes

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

    var start by remember { mutableStateOf(PhotoAdjustment()) }
    var hasStarted by rememberSaveable { mutableStateOf(!isNew) }
    var isAdvanced by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val loaded = PhotoBackground.loadPreview(context, isNew)
        if (loaded == null) {
            context.showLongToast(errorText)
            navController.popBackStack()
            return@LaunchedEffect
        }
        start = withContext(Dispatchers.Default) { PhotoAdjustment.startFor(loaded, keyboardAspect) }
        if (!hasStarted) {
            adjustment = start
            hasStarted = true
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

    fun apply() {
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

    bottomBar {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { adjustment = start }, enabled = photo != null && !isSaving) {
                Text(stringRes(R.string.action__reset))
            }
            Spacer(Modifier.weight(1f))
            TextButton(modifier = Modifier.padding(end = 8.dp), onClick = { cancel() }, enabled = !isSaving) {
                Text(stringRes(R.string.action__cancel))
            }
            Button(onClick = { apply() }, enabled = photo != null && !isSaving) {
                Text(stringRes(R.string.action__apply))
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
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    modifier = Modifier.weight(1f),
                    text = stringRes(R.string.settings__keyboard_photo__hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AdvancedSwitch(isAdvanced) { isAdvanced = it }
            }
            AdjustRow(
                label = stringRes(R.string.settings__keyboard_photo__brightness),
                isLabelVisible = isAdvanced,
                value = adjustment.brightness,
                range = PhotoAdjustment.MinBrightness..1f,
                onChange = { adjustment = adjustment.copy(brightness = it) },
            )
            AnimatedVisibility(visible = isAdvanced) {
                Column {
                    AdjustRow(
                        label = stringRes(R.string.settings__keyboard_photo__blur),
                        value = adjustment.blur,
                        range = 0f..1f,
                        onChange = { adjustment = adjustment.copy(blur = it) },
                    )
                    AdjustRow(
                        label = stringRes(R.string.settings__keyboard_photo__keys),
                        value = adjustment.keyAlpha,
                        range = 0f..PhotoAdjustment.MaxKeyAlpha,
                        onChange = { adjustment = adjustment.copy(keyAlpha = it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AdvancedSwitch(isOn: Boolean, onChange: (Boolean) -> Unit) {
    val position by animateFloatAsState(if (isOn) 1f else 0f)
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .toggleable(value = isOn, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            modifier = Modifier.padding(end = 8.dp),
            text = stringRes(R.string.settings__keyboard_photo__advanced),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        Canvas(Modifier.size(width = 34.dp, height = 20.dp)) {
            val radius = size.height / 2
            drawRoundRect(lerp(colors.surfaceVariant, colors.primary, position), cornerRadius = CornerRadius(radius))
            drawCircle(
                color = lerp(colors.onSurfaceVariant, colors.onPrimary, position),
                radius = radius - 3.dp.toPx(),
                center = Offset(radius + (size.width - size.height) * position, radius),
            )
        }
    }
}

/** A slider with its name, or for brightness alone, between a small and a big sun. */
@Composable
private fun AdjustRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    isLabelVisible: Boolean = true,
) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (isLabelVisible) {
            // The slider says its name itself, so screen readers skip this one.
            Text(
                modifier = Modifier.width(88.dp).clearAndSetSemantics { },
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = color,
            )
        } else {
            Icon(Icons.Default.BrightnessLow, contentDescription = null, Modifier.size(20.dp), tint = color)
        }
        ThinSlider(
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
            label = label,
            value = value,
            range = range,
            onChange = onChange,
        )
        if (!isLabelVisible) {
            Icon(Icons.Default.BrightnessHigh, contentDescription = null, Modifier.size(22.dp), tint = color)
        }
    }
}

/** A thin line with a round handle. The touch area stays 48 dp high. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThinSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.surfaceVariant
    Slider(
        modifier = modifier.semantics { contentDescription = label },
        value = value,
        onValueChange = onChange,
        valueRange = range,
        thumb = {
            Canvas(Modifier.size(width = 18.dp, height = 48.dp)) { drawCircle(active, radius = 9.dp.toPx()) }
        },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                val from = state.valueRange.start
                val fraction = (state.value - from) / (state.valueRange.endInclusive - from)
                val y = size.height / 2
                drawLine(inactive, Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
                drawLine(active, Offset(0f, y), Offset(size.width * fraction, y), size.height, StrokeCap.Round)
            }
        },
    )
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
    val icons = SampleIcons(
        shift = rememberVectorPainter(Icons.Default.KeyboardArrowUp),
        delete = rememberVectorPainter(Icons.AutoMirrored.Outlined.Backspace),
        emoji = rememberVectorPainter(Icons.Default.SentimentSatisfiedAlt),
        enter = rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardReturn),
    )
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
        drawSampleKeys(textMeasurer, icons, current.keyAlpha)
    }
}

private val SampleRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

private class SampleIcons(val shift: Painter, val delete: Painter, val emoji: Painter, val enter: Painter)

private fun DrawScope.drawSampleKeys(textMeasurer: TextMeasurer, icons: SampleIcons, keyAlpha: Float) {
    val unit = size.width / 10
    val barHeight = size.height * 0.14f
    val rowHeight = size.height * 0.177f
    val style = TextStyle(fontSize = (rowHeight * 0.36f).toSp())

    fun text(label: String, middleX: Float, middleY: Float) {
        val text = textMeasurer.measure(label, style)
        drawText(text, Color.White, Offset(middleX - text.size.width / 2f, middleY - text.size.height / 2f))
    }

    fun key(label: String, left: Float, row: Int, width: Float, alpha: Float, icon: Painter? = null) {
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
        if (icon != null) {
            val side = rowHeight * 0.4f
            translate(left + (width - side) / 2, top + (rowHeight - side) / 2) {
                with(icon) { draw(Size(side, side), colorFilter = ColorFilter.tint(Color.White)) }
            }
        }
    }

    listOf("the", "hello", "haan").forEachIndexed { index, word ->
        text(word, size.width * (2 * index + 1) / 6, barHeight / 2)
    }
    SampleRows.forEachIndexed { row, letters ->
        val start = (size.width - letters.length * unit) / 2
        letters.forEachIndexed { index, letter -> key(letter.toString(), start + index * unit, row, unit, keyAlpha) }
    }
    key("", 0f, 2, unit * 1.5f, keyAlpha, icons.shift)
    key("", size.width - unit * 1.5f, 2, unit * 1.5f, keyAlpha, icons.delete)
    key("?123", 0f, 3, unit * 1.5f, keyAlpha)
    key(",", unit * 1.5f, 3, unit, keyAlpha)
    key("", unit * 2.5f, 3, unit, keyAlpha, icons.emoji)
    key("", unit * 3.5f, 3, unit * 4f, keyAlpha)
    key(".", unit * 7.5f, 3, unit, keyAlpha)
    key("", unit * 8.5f, 3, unit * 1.5f, keyAlpha * 2, icons.enter)
}
