package com.qingji.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun DonutChart(
    slices: List<Pair<Color, Float>>,
    modifier: Modifier = Modifier,
    stroke: Dp = 13.dp,
    trackColor: Color = Color(0xFFF4F1EA),
    centerContent: @Composable () -> Unit = {}
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = stroke.toPx()
            val r = (minOf(size.width, size.height) - w) / 2f
            val topLeft = Offset((size.width - r * 2) / 2f, (size.height - r * 2) / 2f)
            val arcSize = Size(r * 2, r * 2)

            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = w, cap = StrokeCap.Butt)
            )

            if (slices.isEmpty()) return@Canvas

            val gap = if (slices.size > 1) 2.6f else 0f
            var start = -90f
            slices.forEach { (color, fraction) ->
                val sweep = fraction * 360f
                val draw = (sweep - gap).coerceAtLeast(0.8f)
                drawArc(
                    color = color,
                    startAngle = start + gap / 2f,
                    sweepAngle = draw,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = w, cap = StrokeCap.Butt)
                )
                start += sweep
            }
        }
        centerContent()
    }
}

/** 折线 + 淡色面积，用于趋势 */
@Composable
fun TrendLine(
    values: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = Color(0xFF2F6A54),
    fillColor: Color = Color(0x142F6A54),
    baselineColor: Color = Color(0xFFECE8E0)
) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val maxV = (values.maxOrNull() ?: 0f).coerceAtLeast(0.01f)
        val n = values.size
        val padTop = size.height * 0.12f
        val usableH = size.height - padTop
        val stepX = if (n > 1) size.width / (n - 1) else size.width

        drawLine(
            color = baselineColor,
            start = Offset(0f, size.height),
            end = Offset(size.width, size.height),
            strokeWidth = 1f
        )

        fun x(i: Int) = if (n > 1) i * stepX else size.width / 2f
        fun y(v: Float) = padTop + usableH * (1f - v / maxV)

        val line = Path()
        val area = Path()
        values.forEachIndexed { i, v ->
            val px = x(i)
            val py = y(v)
            if (i == 0) {
                line.moveTo(px, py)
                area.moveTo(px, size.height)
                area.lineTo(px, py)
            } else {
                line.lineTo(px, py)
                area.lineTo(px, py)
            }
        }
        area.lineTo(x(n - 1), size.height)
        area.close()

        drawPath(area, fillColor)
        drawPath(line, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** 竖柱状，用于每日对比 */
@Composable
fun TrendBars(
    values: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = Color(0xFF2F6A54),
    dimColor: Color = Color(0xFFDCE7E0)
) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val maxV = (values.maxOrNull() ?: 0f).coerceAtLeast(0.01f)
        val n = values.size
        val gap = size.width * 0.012f
        val barW = (size.width - gap * (n - 1)) / n
        val minH = 2.dp.toPx()
        values.forEachIndexed { i, v ->
            val h = (size.height * (v / maxV)).coerceAtLeast(minH)
            val x = i * (barW + gap)
            val isMax = v >= maxV * 0.995f
            drawRoundRect(
                color = if (isMax) color else dimColor,
                topLeft = Offset(x, size.height - h),
                size = Size(barW, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}
