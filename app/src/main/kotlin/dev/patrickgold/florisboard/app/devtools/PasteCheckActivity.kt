/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.app.devtools

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.zip.CRC32

/**
 * A plain text field in a process of its own, so that a paste from the keyboard really travels between two apps, with
 * Android's limits, as it does in WhatsApp or Chrome. It shows how many characters arrived and a checksum of them.
 * Settings > Other > Devtools > Paste check; the emulator test uses it for the 500,000 characters of stage 6A.
 */
class PasteCheckActivity : Activity() {
    companion object {
        private const val PROCESS_SUFFIX = ":pastecheck"

        /** Whether this is the paste check's process, in which the app starts nothing of the keyboard. */
        fun isOwnProcess(): Boolean {
            val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Application.getProcessName()
            } else {
                runCatching { File("/proc/self/cmdline").readText().trimEnd('\u0000') }.getOrNull()
            }
            return name?.endsWith(PROCESS_SUFFIX) == true
        }

        /** The checksum shown: CRC-32 of the text in UTF-8, as 8 hex digits. */
        fun checksum(text: CharSequence): String {
            val crc = CRC32()
            crc.update(text.toString().toByteArray(Charsets.UTF_8))
            return "%08x".format(crc.value)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var field: EditText
    private lateinit var status: TextView
    private val update = Runnable {
        val text = field.text
        status.text = "Characters: ${text.length} · Checksum: ${checksum(text)}"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply {
            setPadding(pad, pad, pad, pad / 2)
            textSize = 18f
            text = "Characters: 0 · Checksum: 00000000"
        }
        val hint = TextView(this).apply {
            setPadding(pad, 0, pad, pad / 2)
            text = "Paste here with the keyboard. This field runs in a process of its own, like another app."
        }
        field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.TOP or Gravity.START
            // The text can be huge: it is left out of what accessibility services and UI dumps read.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    handler.removeCallbacks(update)
                    handler.postDelayed(update, 500)
                }
            })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(hint)
            addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        field.requestFocus()
    }

    override fun onDestroy() {
        handler.removeCallbacks(update)
        super.onDestroy()
    }
}
