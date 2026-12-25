package com.archko.reader.pdf.component

import androidx.compose.ui.platform.ClipEntry

internal expect fun createTextClipEntry(text: String): ClipEntry
