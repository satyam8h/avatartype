/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package org.florisboard.lib.snygg.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import org.florisboard.lib.snygg.CompiledFontFamilyData
import org.florisboard.lib.snygg.SnyggQueryAttributes
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.SnyggSinglePropertySet
import org.florisboard.lib.snygg.SnyggTheme

/**
 * Looks up theme styles outside of composition, for UI that draws many elements by itself instead of using one
 * composable per element. Gives the same styles as the Snygg composables at the place where it was remembered.
 *
 * Every call runs a full query, so callers should keep the results. A new resolver means that the theme changed.
 */
class SnyggStyleResolver internal constructor(
    private val theme: SnyggTheme,
    private val placeStyle: SnyggSinglePropertySet,
    private val placeSelector: SnyggSelector,
    private val dynamicLightColorScheme: ColorScheme,
    private val dynamicDarkColorScheme: ColorScheme,
    private val fontSizeMultiplier: Float,
    private val fontFamilies: CompiledFontFamilyData,
) {
    /**
     * @param elementName The name of the element, or null for a child that only inherits from [parentStyle].
     * @param parentStyle The style of the element around it, or null for the place where the resolver was remembered.
     */
    fun resolve(
        elementName: String?,
        attributes: SnyggQueryAttributes = emptyMap(),
        selector: SnyggSelector? = null,
        parentStyle: SnyggSinglePropertySet? = null,
    ): SnyggSinglePropertySet {
        return theme.query(
            elementName ?: "",
            attributes,
            selector ?: placeSelector,
            parentStyle ?: placeStyle,
            dynamicLightColorScheme,
            dynamicDarkColorScheme,
            fontSizeMultiplier,
        )
    }

    fun fontFamilyOf(style: SnyggSinglePropertySet): FontFamily? = style.fontFamily(fontFamilies)
}

/** Remembers a [SnyggStyleResolver] for the current theme and the current parent element. */
@Composable
fun rememberSnyggStyleResolver(): SnyggStyleResolver {
    val theme = LocalSnyggTheme.current
    val placeStyle = LocalSnyggParentStyle.current
    val placeSelector = LocalSnyggParentSelector.current
    val light = LocalSnyggDynamicLightColorScheme.current
    val dark = LocalSnyggDynamicDarkColorScheme.current
    val fontSizeMultiplier = LocalSnyggFontSizeMultiplier.current
    val fontFamilies = LocalSnyggPreloadedCustomFontFamilies.current
    return remember(theme, placeStyle, placeSelector, light, dark, fontSizeMultiplier, fontFamilies) {
        SnyggStyleResolver(theme, placeStyle, placeSelector, light, dark, fontSizeMultiplier, fontFamilies)
    }
}
