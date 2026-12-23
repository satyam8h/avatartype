/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.text.keyboard

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSimple
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.DefaultShadowColor
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.keyboard.ComputingEvaluator
import dev.patrickgold.florisboard.ime.keyboard.KeyboardMode
import dev.patrickgold.florisboard.ime.keyboard.SpaceBarMode
import dev.patrickgold.florisboard.ime.popup.PopupUiController
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.text.key.KeyType
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.lib.toIntOffset
import dev.patrickgold.jetpref.datastore.model.observeAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.SnyggSinglePropertySet
import org.florisboard.lib.snygg.ui.SnyggStyleResolver
import org.florisboard.lib.snygg.ui.rememberSnyggStyleResolver
import org.florisboard.lib.snygg.value.SnyggDpSizeValue
import org.florisboard.lib.snygg.value.SnyggPaddingValue
import org.florisboard.lib.snygg.value.SnyggStaticColorValue
import org.florisboard.lib.snygg.value.SnyggValue
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Corner radius of the key bubble, rounded like an app icon. */
private val BubbleShape = RoundedCornerShape(percent = 30)
private val BubbleElevation = 3.dp

/** On a fast tap the finger is gone after a few frames. Without this the bubble would only flicker. */
private const val BubbleHoldMillis = 40L
private const val BubbleFadeMillis = 90

/**
 * Draws all keys and the key bubble on one surface.
 *
 * A key press must show on the very next frame, which is 8.3 ms away on a 120 Hz screen. So a press changes no
 * composition and no layout: whether a key is pressed is only read while drawing. Each key keeps a recorded picture
 * of itself, and only keys that look different from the last frame are recorded again.
 *
 * @param layoutVersion Any object that is replaced when the keys got new bounds. Bounds aren't observable.
 */
@Composable
internal fun KeySurface(
    modifier: Modifier,
    keyboard: TextKeyboard,
    evaluator: ComputingEvaluator,
    popups: PopupUiController,
    layoutVersion: Any,
    showTouchBoundaries: Boolean,
) {
    val prefs by FlorisPreferenceStore
    val spaceBarMode by prefs.keyboard.spaceBarMode.observeAsState()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val graphicsContext = LocalGraphicsContext.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 160)
    val styles = rememberSnyggStyleResolver()

    val painter = remember(keyboard, density, layoutDirection, graphicsContext, textMeasurer, styles) {
        KeyPainter(graphicsContext, textMeasurer, styles, density, layoutDirection)
    }
    DisposableEffect(painter) {
        onDispose { painter.release() }
    }

    // One painter per key, because a vector painter keeps a bitmap in the size and colour it was last drawn with.
    val icons = IdentityHashMap<TextKey, Painter>()
    for (textKey in keyboard.keys()) {
        val image = textKey.foregroundImageVector
        if (image != null) {
            key(textKey, image) {
                icons[textKey] = rememberVectorPainter(image)
            }
        }
    }
    val moreIcon = rememberVectorPainter(Icons.Default.MoreHoriz)

    Spacer(
        // A layer of its own, so that a key press doesn't draw the rest of the keyboard window again.
        modifier = modifier
            .graphicsLayer { }
            .drawBehind {
                val state = KeyboardLook(evaluator, spaceBarMode, layoutVersion)
                for (textKey in keyboard.keys()) {
                    painter.drawKey(this, textKey, state, icons[textKey])
                }
                if (showTouchBoundaries) {
                    for (textKey in keyboard.keys()) {
                        val bounds = textKey.touchBounds
                        drawRect(Color.Red, Offset(bounds.left, bounds.top), bounds.size, style = Stroke(1f))
                    }
                }
            },
    )

    LaunchedEffect(popups) {
        snapshotFlow { popups.leavingBubble }.collectLatest { bubble ->
            if (bubble != null) {
                delay(BubbleHoldMillis)
                animate(1f, 0f, animationSpec = tween(BubbleFadeMillis)) { value, _ -> bubble.alpha = value }
            }
        }
    }
    Spacer(
        // The bubble has its own layer too, so that its fade doesn't draw the keys again.
        modifier = modifier
            .graphicsLayer { }
            .drawBehind {
                val state = KeyboardLook(evaluator, spaceBarMode, layoutVersion)
                popups.leavingBubble?.let { leaving ->
                    if (leaving.alpha > 0f) {
                        painter.drawBubble(this, leaving.renderInfo, state, moreIcon, isLeaving = true, alpha = leaving.alpha)
                    }
                }
                val bubble = popups.baseRenderInfo
                if (bubble != null && popups.extRenderInfo == null) {
                    painter.drawBubble(this, bubble, state, moreIcon, isLeaving = false, alpha = 1f)
                }
            },
    )

    if (isTouchExplorationEnabled()) {
        KeyDescriptions(keyboard)
    }
}

/** What all keys have in common in one frame. */
private class KeyboardLook(
    evaluator: ComputingEvaluator,
    val spaceBarMode: SpaceBarMode,
    @Suppress("unused") val layoutVersion: Any,
) {
    val isPhonePad = evaluator.keyboard.mode == KeyboardMode.PHONE
    val mode = evaluator.keyboard.mode.toString()
    val shiftState = evaluator.state.inputShiftState.toString()
}

private class KeyPainter(
    private val graphicsContext: GraphicsContext,
    private val textMeasurer: TextMeasurer,
    private val styles: SnyggStyleResolver,
    private val density: Density,
    private val layoutDirection: LayoutDirection,
) {
    private data class StyleId(val code: Int, val mode: String, val shiftState: String, val selector: SnyggSelector)

    private class KeyStyle(
        val box: SnyggSinglePropertySet,
        val label: SnyggSinglePropertySet,
        val labelText: TextStyle,
        val hint: SnyggSinglePropertySet,
        val hintText: TextStyle,
    )

    /** Everything that decides how a key looks, apart from its position and icon. */
    private data class KeyLook(
        val style: KeyStyle,
        val label: String?,
        val hint: String?,
        val size: IntSize,
        val isPhonePadKey: Boolean,
    )

    private class KeySlot(val layer: GraphicsLayer) {
        var look: KeyLook? = null
        /** Where the box starts within the key's bounds (the theme's margin). */
        var boxOffset = IntOffset.Zero
        /** The space inside the box that is left for the label and icon (without the theme's padding). */
        var contentOffset = IntOffset.Zero
        var contentSize = IntSize.Zero
    }

    private class BubbleStyle(val box: SnyggSinglePropertySet, val text: TextStyle, val moreColor: Color)

    private class BubbleSlot(val layer: GraphicsLayer) {
        var look: BubbleLook? = null
    }

    private data class BubbleLook(val style: BubbleStyle, val label: String?, val side: Int)

    private class Edges(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val offset get() = IntOffset(left, top)

        fun shrink(size: IntSize) = IntSize(
            (size.width - left - right).coerceAtLeast(0),
            (size.height - top - bottom).coerceAtLeast(0),
        )

        fun grow(size: IntSize) = IntSize(size.width + left + right, size.height + top + bottom)
    }

    private val keyStyles = HashMap<StyleId, KeyStyle>()
    private val bubbleStyles = HashMap<Pair<String, String>, BubbleStyle>()
    private val slots = IdentityHashMap<TextKey, KeySlot>()
    private var bubble: BubbleSlot? = null
    private var leavingBubble: BubbleSlot? = null

    fun release() {
        slots.values.forEach { graphicsContext.releaseGraphicsLayer(it.layer) }
        slots.clear()
        listOfNotNull(bubble, leavingBubble).forEach { graphicsContext.releaseGraphicsLayer(it.layer) }
        bubble = null
        leavingBubble = null
    }

    // ---- Keys ----

    fun drawKey(scope: DrawScope, key: TextKey, keyboardLook: KeyboardLook, icon: Painter?) {
        val bounds = key.visibleBounds
        val size = IntSize(bounds.width.roundToInt(), bounds.height.roundToInt())
        if (!key.isVisible || size.width <= 0 || size.height <= 0) return

        val data = key.computedData
        val selector = when {
            !key.isEnabled -> SnyggSelector.DISABLED
            key.isPressed -> SnyggSelector.PRESSED
            else -> SnyggSelector.NONE
        }
        val label = when {
            key.label == null || data.code != KeyCode.SPACE -> key.label
            else -> when (keyboardLook.spaceBarMode) {
                SpaceBarMode.NOTHING -> null
                SpaceBarMode.CURRENT_LANGUAGE -> key.label
                SpaceBarMode.SPACE_BAR_KEY -> "␣"
            }
        }
        val look = KeyLook(
            style = keyStyle(StyleId(data.code, keyboardLook.mode, keyboardLook.shiftState, selector)),
            label = label?.takeIf { it.isNotEmpty() },
            hint = key.hintedLabel?.takeIf { it.isNotEmpty() },
            size = size,
            isPhonePadKey = keyboardLook.isPhonePad && data.type == KeyType.NUMERIC,
        )
        val slot = slots.getOrPut(key) { KeySlot(graphicsContext.createGraphicsLayer()) }
        if (slot.look != look) {
            record(slot, look)
            slot.look = look
        }
        val position = bounds.topLeft.toIntOffset() + slot.boxOffset
        slot.layer.topLeft = position
        scope.drawLayer(slot.layer)

        if (icon != null) {
            val fontSize = look.style.label.fontSize(default = 0.sp)
            val wanted = with(density) {
                if (fontSize.isSp && fontSize.value >= 1f) fontSize.toPx() else 24.dp.toPx()
            }.roundToInt()
            val side = min(wanted, min(slot.contentSize.width, slot.contentSize.height))
            val iconOffset = Alignment.Center.align(IntSize(side, side), slot.contentSize, layoutDirection)
            scope.drawIcon(icon, position + slot.contentOffset + iconOffset, side, look.style.label.foreground())
        }
    }

    private fun keyStyle(id: StyleId): KeyStyle = keyStyles.getOrPut(id) {
        val attributes = mapOf(
            FlorisImeUi.Attr.Code to id.code,
            FlorisImeUi.Attr.Mode to id.mode,
            FlorisImeUi.Attr.ShiftState to id.shiftState,
        )
        val box = styles.resolve(FlorisImeUi.Key.elementName, attributes, id.selector)
        val label = styles.resolve(null, emptyMap(), id.selector, box)
        val hint = styles.resolve(FlorisImeUi.KeyHint.elementName, attributes, id.selector, box)
        KeyStyle(box, label, textStyle(label), hint, textStyle(hint))
    }

    private fun record(slot: KeySlot, look: KeyLook) {
        val box = look.style.box
        val margin = edges(box.margin)
        val padding = edges(box.padding)
        val boxSize = margin.shrink(look.size)
        val contentSize = padding.shrink(boxSize)
        slot.boxOffset = margin.offset
        slot.contentOffset = padding.offset
        slot.contentSize = contentSize

        val outline = box.shape().createOutline(boxSize.toSize(), layoutDirection, density)
        slot.layer.setShadow(
            elevation = with(density) { box.shadowElevation(default = 0.dp).toPx() },
            color = box.shadowColor(default = DefaultShadowColor),
            outline = outline,
        )

        val label = look.label?.let { measure(it, look.style.label, look.style.labelText, contentSize) }
        val labelOffset = label?.let { layout ->
            val alignment = if (look.isPhonePadKey) BiasAlignment(-0.5f, 0f) else Alignment.Center
            padding.offset + alignment.align(layout.size, contentSize, layoutDirection)
        }

        val hintStyle = look.style.hint
        val hintMargin = edges(hintStyle.margin)
        val hintPadding = edges(hintStyle.padding)
        val hint = look.hint?.let {
            measure(it, hintStyle, look.style.hintText, hintPadding.shrink(hintMargin.shrink(contentSize)))
        }
        val hintBoxSize = hint?.let { hintPadding.grow(it.size) } ?: IntSize.Zero
        val hintBoxOffset = hint?.let {
            val alignment = if (look.isPhonePadKey) BiasAlignment(0.5f, 0f) else Alignment.TopEnd
            padding.offset + alignment.align(hintMargin.grow(hintBoxSize), contentSize, layoutDirection) +
                hintMargin.offset
        } ?: IntOffset.Zero

        slot.layer.record(density, layoutDirection, boxSize) {
            drawBackground(box, outline)
            if (label != null && labelOffset != null) {
                drawText(label, topLeft = labelOffset.toOffset())
            }
            if (hint != null) {
                translate(hintBoxOffset.x.toFloat(), hintBoxOffset.y.toFloat()) {
                    val hintOutline = hintStyle.shape().createOutline(hintBoxSize.toSize(), layoutDirection, this)
                    drawBackground(hintStyle, hintOutline)
                    drawText(hint, topLeft = hintPadding.offset.toOffset())
                    drawBorder(hintStyle, hintOutline, hintBoxSize.toSize())
                }
            }
            drawBorder(box, outline, boxSize.toSize())
        }
    }

    // ---- Bubble ----

    fun drawBubble(
        scope: DrawScope,
        info: PopupUiController.BaseRenderInfo,
        keyboardLook: KeyboardLook,
        moreIcon: Painter,
        isLeaving: Boolean,
        alpha: Float,
    ) {
        // Gboard-like: a bit larger than the key and centred slightly above it. `info.bounds` isn't used here, it
        // belongs to the long-press popup.
        val keyBounds = info.key.visibleBounds
        val height = keyBounds.height * 1.45f
        val side = height.roundToInt()
        if (side <= 0) return
        val position = IntOffset(
            x = (keyBounds.left + (keyBounds.width - height) / 2f).coerceAtLeast(0f).roundToInt(),
            y = (keyBounds.top + keyBounds.height * 0.38f - height / 2f).roundToInt(),
        )
        val look = BubbleLook(bubbleStyle(keyboardLook), info.label?.takeIf { it.isNotEmpty() }, side)
        val slot = (if (isLeaving) leavingBubble else bubble) ?: BubbleSlot(graphicsContext.createGraphicsLayer()).also {
            if (isLeaving) leavingBubble = it else bubble = it
        }
        val layer = slot.layer
        if (slot.look != look) {
            val size = IntSize(side, side)
            val outline = BubbleShape.createOutline(size.toSize(), layoutDirection, density)
            layer.setShadow(with(density) { BubbleElevation.toPx() }, DefaultShadowColor, outline)
            val label = look.label?.let {
                textMeasurer.measure(it, look.style.text, softWrap = false, maxLines = 1, density = density,
                    layoutDirection = layoutDirection)
            }
            val color = look.style.box.background(default = Color.DarkGray)
            layer.record(density, layoutDirection, size) {
                drawOutline(outline, color)
                if (label != null) {
                    drawText(label, topLeft = Alignment.Center.align(label.size, size, layoutDirection).toOffset())
                }
            }
            slot.look = look
        }
        layer.topLeft = position
        layer.alpha = alpha
        scope.drawLayer(layer)

        if (info.shouldIndicateExtendedPopups) {
            val iconSide = with(density) { 16.dp.roundToPx() }
            val iconOffset = IntOffset((side - iconSide) / 2, side - iconSide - with(density) { 2.dp.roundToPx() })
            scope.drawIcon(moreIcon, position + iconOffset, iconSide, look.style.moreColor, alpha)
        }
    }

    private fun bubbleStyle(look: KeyboardLook): BubbleStyle = bubbleStyles.getOrPut(look.mode to look.shiftState) {
        val attributes = mapOf(
            FlorisImeUi.Attr.Mode to look.mode,
            FlorisImeUi.Attr.ShiftState to look.shiftState,
        )
        val box = styles.resolve(FlorisImeUi.KeyPopupBox.elementName, attributes)
        val fontSize = box.fontSize(default = 22.sp)
        BubbleStyle(
            box = box,
            text = TextStyle(
                color = box.foreground(default = Color.White),
                fontSize = if (fontSize.isSp) (fontSize.value * 1.5f).sp else 32.sp,
            ),
            moreColor = styles.resolve(FlorisImeUi.KeyPopupExtendedIndicator.elementName, attributes).foreground(),
        )
    }

    // ---- Theme helpers, the same rules as the Snygg composables ----

    private fun textStyle(style: SnyggSinglePropertySet) = TextStyle(
        color = style.foreground(),
        fontSize = style.fontSize(),
        fontWeight = style.fontWeight(),
        fontStyle = style.fontStyle(),
        fontFamily = styles.fontFamilyOf(style),
        letterSpacing = style.letterSpacing(),
        textDecoration = style.textDecorationLine(),
        textAlign = style.textAlign() ?: TextAlign.Unspecified,
        lineHeight = style.lineHeight(),
    )

    private fun measure(
        text: String,
        style: SnyggSinglePropertySet,
        textStyle: TextStyle,
        space: IntSize,
    ): TextLayoutResult = textMeasurer.measure(
        text = text,
        style = textStyle,
        overflow = style.textOverflow(),
        maxLines = style.textMaxLines(),
        constraints = Constraints(maxWidth = space.width, maxHeight = space.height),
        layoutDirection = layoutDirection,
        density = density,
    )

    private fun edges(value: SnyggValue): Edges {
        if (value !is SnyggPaddingValue) return Edges(0, 0, 0, 0)
        return with(density) {
            Edges(
                left = value.values.calculateLeftPadding(layoutDirection).roundToPx(),
                top = value.values.calculateTopPadding().roundToPx(),
                right = value.values.calculateRightPadding(layoutDirection).roundToPx(),
                bottom = value.values.calculateBottomPadding().roundToPx(),
            )
        }
    }
}

private fun GraphicsLayer.setShadow(elevation: Float, color: Color, outline: Outline) {
    shadowElevation = elevation.coerceAtLeast(0f)
    if (elevation <= 0f) return
    ambientShadowColor = color
    spotShadowColor = color
    when (outline) {
        is Outline.Rectangle -> setRectOutline(outline.rect.topLeft, outline.rect.size)
        is Outline.Rounded -> {
            val rect = outline.roundRect
            if (rect.isSimple) {
                setRoundRectOutline(Offset(rect.left, rect.top), Size(rect.width, rect.height), rect.topLeftCornerRadius.x)
            } else {
                setPathOutline(Path().apply { addRoundRect(rect) })
            }
        }
        is Outline.Generic -> setPathOutline(outline.path)
    }
}

private fun DrawScope.drawBackground(style: SnyggSinglePropertySet, outline: Outline) {
    val color = style.background()
    if (color.isSpecified && color.alpha > 0f) {
        drawOutline(outline, color)
    }
}

/** Draws the border inside of [outline]. A width of 0 means one pixel, as in the theme editor's preview. */
private fun DrawScope.drawBorder(style: SnyggSinglePropertySet, outline: Outline, size: Size) {
    val color = (style.borderColor as? SnyggStaticColorValue)?.color ?: return
    if (!color.isSpecified || color.alpha == 0f) return
    val themeWidth = (style.borderWidth as? SnyggDpSizeValue)?.dp?.toPx() ?: 0f
    val width = min(if (themeWidth > 0f) ceil(themeWidth) else 1f, ceil(size.minDimension / 2f))
    val path = when (outline) {
        is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
        is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
        is Outline.Generic -> outline.path
    }
    // Half of the line falls outside of the shape and is cut off.
    clipPath(path) {
        drawPath(path, color, style = Stroke(width * 2f))
    }
}

private fun DrawScope.drawIcon(icon: Painter, position: IntOffset, side: Int, color: Color, alpha: Float = 1f) {
    if (side <= 0) return
    translate(position.x.toFloat(), position.y.toFloat()) {
        with(icon) {
            draw(
                size = Size(side.toFloat(), side.toFloat()),
                alpha = alpha,
                colorFilter = if (color.isSpecified) ColorFilter.tint(color) else null,
            )
        }
    }
}

// ---- TalkBack ----

/** Whether a screen reader reads out what is under the finger. */
@Composable
private fun isTouchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var isEnabled by remember(manager) { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { isEnabled = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    return isEnabled
}

/** Drawn keys are invisible to screen readers, so they get an empty element with the key's label. */
@Composable
private fun KeyDescriptions(keyboard: TextKeyboard) = with(LocalDensity.current) {
    for (textKey in keyboard.keys()) {
        val label = textKey.label
        val bounds = textKey.visibleBounds
        if (label != null && textKey.isVisible && bounds.isNotEmpty()) {
            Box(
                Modifier
                    .requiredSize(bounds.size.toDpSize())
                    .absoluteOffset { bounds.topLeft.toIntOffset() }
                    .semantics { contentDescription = label },
            )
        }
    }
}
