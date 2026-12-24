/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.editor

/**
 * Apps in which people write code. There the keyboard shows the code row instead of the number row and leaves the text
 * alone: no capitals by itself, no autocorrect, no space added after punctuation.
 */
object CodeApps {
    private val packages = setOf(
        "com.termux",
        "com.foxdebug.acode",
        "com.foxdebug.acodefree",
        "ru.iiec.pydroid3",
        "ru.iiec.cxxdroid",
        "ru.iiec.jvdroid",
        "com.itsaky.androidide",
        "io.spck",
        "com.rhmsoft.code",
        "com.rhmsoft.edit",
        "com.rhmsoft.edit.pro",
        "com.blacksquircle.ui",
        "com.paprbit.dcoder",
        "com.aide.ui",
        "com.duy.compiler.javanide",
        "jackpal.androidterm",
        "org.connectbot",
        "com.server.auditor.ssh.client",
    )

    fun isCodeApp(packageName: String?): Boolean = packageName != null && packageName in packages
}
