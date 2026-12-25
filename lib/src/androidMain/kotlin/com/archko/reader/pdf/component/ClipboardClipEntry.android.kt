package com.archko.reader.pdf.component

import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.toClipEntry

internal actual fun createTextClipEntry(text: String): ClipEntry =
    ClipData.newPlainText("plain text", text).toClipEntry()
