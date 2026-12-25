package com.archko.reader.pdf.component

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import java.awt.datatransfer.StringSelection

@OptIn(ExperimentalComposeUiApi::class)
internal actual fun createTextClipEntry(text: String): ClipEntry =
    ClipEntry(StringSelection(text))
