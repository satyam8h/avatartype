/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package org.florisboard.lib.snygg.ui

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Text has the size [max] if it fits on one line, and otherwise the size at which it does, but at least [min].
 * It is measured only once and the size worked out from that, because suggestions change with every letter. The search
 * for a size that comes with Compose measures the text several times.
 */
internal data class ShrinkToWidth(val max: TextUnit, val min: TextUnit) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        if (!constraints.hasBoundedWidth || max.value <= min.value) return max
        val width = performLayout(constraints, text, max).multiParagraph.maxIntrinsicWidth
        if (width <= constraints.maxWidth) return max
        // A little less, because letters don't get smaller in exact proportion.
        return (max.value * constraints.maxWidth / width * 0.98f).coerceAtLeast(min.value).sp
    }
}
