package com.archko.reader.pdf.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

internal val TextSelectionHandleWidth = 20.dp
internal val TextSelectionHandleHeight = 30.dp

/**
 * 文本选区端点手柄。
 *
 * @param isStart 起点手柄：水滴在上、竖线在下，竖线末端对准选区起点；
 *                终点手柄：竖线在上、水滴在下，竖线顶端对准选区终点。
 */
@Composable
internal fun TextSelectionHandle(
    color: Color = Color(0xFF1A73E8),
    isStart: Boolean = false,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier.size(width = TextSelectionHandleWidth, height = TextSelectionHandleHeight)
    ) {
        // 起点手柄整体上下翻转，使水滴位于上方、竖线位于下方。
        scale(
            scaleX = 1f,
            scaleY = if (isStart) -1f else 1f,
            pivot = Offset(size.width / 2f, size.height / 2f),
        ) {
            drawHandle(color)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHandle(
    color: Color
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f

    // 竖线：从选区端点向水滴方向延伸，端点处使用圆头，视觉更柔和。
    drawLine(
        color = color,
        start = Offset(cx, 0f),
        end = Offset(cx, h * 0.50f),
        strokeWidth = w * 0.12f,
        cap = StrokeCap.Round,
    )

    // 水滴：顶部收尖，底部饱满圆润。
    val drop = Path().apply {
        moveTo(cx, h * 0.38f)
        cubicTo(
            cx + w * 0.09f, h * 0.48f,
            cx + w * 0.43f, h * 0.60f,
            cx + w * 0.43f, h * 0.79f,
        )
        cubicTo(
            cx + w * 0.43f, h * 0.91f,
            cx + w * 0.24f, h,
            cx, h,
        )
        cubicTo(
            cx - w * 0.24f, h,
            cx - w * 0.43f, h * 0.91f,
            cx - w * 0.43f, h * 0.79f,
        )
        cubicTo(
            cx - w * 0.43f, h * 0.60f,
            cx - w * 0.09f, h * 0.48f,
            cx, h * 0.38f,
        )
        close()
    }

    drawPath(
        path = drop,
        color = color,
        style = Fill,
    )

    // 水滴内部的小高光，让图标更有质感。
    drawCircle(
        color = Color.White.copy(alpha = 0.35f),
        radius = w * 0.075f,
        center = Offset(cx - w * 0.14f, h * 0.72f),
    )
}
