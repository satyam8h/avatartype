/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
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
 *
 * Modified by Avatartype (2026): also shows the license of the swipe model and the credits.
 */

package dev.patrickgold.florisboard.app.settings.about

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.io.FlorisRef
import dev.patrickgold.florisboard.lib.io.loadTextAsset
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.florisVerticalScroll
import org.florisboard.lib.compose.stringRes

@Composable
fun ProjectLicenseScreen() =
    LicenseTextScreen(R.string.about__project_license__title, "license/project_license.txt", isWrapped = false)

/** Where parts of the app and its data come from: the NOTICE file, and the licenses that ask to be shown. */
@Composable
fun CreditsScreen() =
    LicenseTextScreen(R.string.about__credits__title, "license/credits.txt", isWrapped = true)

/** The license of the model that reads swipes. */
@Composable
fun SwipeLicenseScreen() =
    LicenseTextScreen(R.string.settings__swipe_license__title, "ime/swipe/LICENSE-FUTO-Swipe.md", isWrapped = true)

@Composable
private fun LicenseTextScreen(@StringRes titleId: Int, assetPath: String, isWrapped: Boolean) = FlorisScreen {
    title = stringRes(titleId)
    scrollable = false

    val context = LocalContext.current

    content {
        // Forcing LTR because the Apache 2.0 License shipped and displayed
        // is hard to read if rendered in RTL. Also it is in English so forcing
        // LTR here makes most sense.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            SelectionContainer(
                modifier = Modifier
                    .fillMaxSize()
                    .florisVerticalScroll()
                    .then(if (isWrapped) Modifier.padding(horizontal = 16.dp) else Modifier.florisHorizontalScroll()),
            ) {
                val licenseText = FlorisRef.assets(assetPath).loadTextAsset(
                    context
                ).getOrElse {
                    stringRes(R.string.about__project_license__error_license_text_failed, "error_message" to (it.message ?: ""))
                }
                Text(
                    text = licenseText,
                    fontFamily = if (isWrapped) null else FontFamily.Monospace,
                    fontSize = if (isWrapped) 14.sp else 10.sp,
                    softWrap = isWrapped,
                )
            }
        }
    }
}
