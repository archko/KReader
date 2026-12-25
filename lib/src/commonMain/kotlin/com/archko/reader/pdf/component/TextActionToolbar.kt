package com.archko.reader.pdf.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kreader.lib.generated.resources.Res
import kreader.lib.generated.resources.select_cancel
import kreader.lib.generated.resources.select_copy
import org.jetbrains.compose.resources.stringResource

/**
 * @author: archko 2026/2/3 :08:34
 */
/**
 * 文本操作工具栏（紧凑浮条，由外层负责定位）
 */
@Composable
public fun TextActionToolbar(
    selectedPage: Page?,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
): Unit {
    val selectedText = selectedPage?.currentSelection?.text ?: ""
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = {
                    coroutineScope.launch {
                        clipboard.setClipEntry(createTextClipEntry(selectedText))
                    }
                    onCopy(selectedText)
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(stringResource(Res.string.select_copy))
            }

            TextButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(stringResource(Res.string.select_cancel))
            }
        }
    }
}
