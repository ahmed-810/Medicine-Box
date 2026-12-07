package com.example.medicinebox

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max

/** نقطة في الرسم: وقت الجرعة، وعدد الجرعات المطلوبة والمتناولة لحد الوقت ده. */
data class ChartPoint(
    val label: String,
    val required: Int,
    val taken: Int
)

/**
 * لون الدالة حسب نسبة الجرعات الفايتة:
 * صفر فايت = أزرق، وبعدين بيتدرّج لأخضر ثم أصفر ثم أحمر لما كل الجرعات تفوت.
 */
fun scoreColor(missedRatio: Float, dark: Boolean): Color {
    val stops = if (dark) {
        listOf(Color(0xFF5B8CFF), Color(0xFF34C177), Color(0xFFF5C518), Color(0xFFFF5A5F))
    } else {
        listOf(Color(0xFF2F6BFF), Color(0xFF1FA855), Color(0xFFF2B705), Color(0xFFE5383B))
    }

    val t = missedRatio.coerceIn(0f, 1f) * (stops.size - 1)
    val i = t.toInt().coerceAtMost(stops.size - 2)

    return lerp(stops[i], stops[i + 1], t - i)
}

/**
 * رسم بياني بمحورين: الوقت أفقي، وعدد الجرعات رأسي (تراكمي).
 * خط متقطع للجرعات المطلوبة، وخط ملوّن للجرعات اللي اتاخدت. الخط بيترسم بحركة.
 */
@Composable
fun AdherenceChart(
    points: List<ChartPoint>,
    lineColor: Color,
    description: String,
    modifier: Modifier = Modifier
) {
    val k = LocalKhafagy.current
    val measurer = rememberTextMeasurer()
    val progress = remember { Animatable(0f) }

    LaunchedEffect(points, lineColor) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .semantics { contentDescription = description }
    ) {
        val n = points.size
        if (n == 0) return@Canvas

        val yMax = max(points.last().required, 1)

        val plotL = 34.dp.toPx()
        val plotR = size.width - 46.dp.toPx()
        val plotT = 14.dp.toPx()
        val plotB = size.height - 30.dp.toPx()
        val firstX = plotL + 28.dp.toPx()

        fun xAt(i: Int): Float =
            if (n == 1) (firstX + plotR) / 2f
            else firstX + (plotR - firstX) * i / (n - 1)

        fun yAt(v: Int): Float = plotB - (plotB - plotT) * v / yMax

        val axisStyle = TextStyle(
            color = k.ink2,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )

        // خطوط الشبكة الأفقية + أرقام المحور الرأسي
        for (v in 0..yMax) {
            val y = yAt(v)

            drawLine(
                color = k.line,
                start = Offset(plotL, y),
                end = Offset(plotR + 8.dp.toPx(), y),
                strokeWidth = 1.dp.toPx()
            )

            val lay = measurer.measure(v.toString(), axisStyle)
            drawText(
                textLayoutResult = lay,
                topLeft = Offset(plotL - 8.dp.toPx() - lay.size.width, y - lay.size.height / 2f)
            )
        }

        // خطوط رأسية خفيفة وأوقات الجرعات
        for (i in 0 until n) {
            val x = xAt(i)

            drawLine(
                color = k.line.copy(alpha = 0.7f),
                start = Offset(x, plotT),
                end = Offset(x, plotB),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            )

            val lay = measurer.measure(points[i].label, axisStyle)
            drawText(
                textLayoutResult = lay,
                topLeft = Offset(x - lay.size.width / 2f, plotB + 8.dp.toPx())
            )
        }

        // المحوران
        drawLine(
            color = k.ink2,
            start = Offset(plotL, plotT - 4.dp.toPx()),
            end = Offset(plotL, plotB),
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = k.ink2,
            start = Offset(plotL, plotB),
            end = Offset(plotR + 10.dp.toPx(), plotB),
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round
        )

        val p = progress.value * (n - 1)
        val dash = PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 8.dp.toPx()))

        val dark = k.isDark
        val ptColor = points.map { scoreColor((it.required - it.taken).toFloat() / yMax, dark) }

        fun drawSeries(color: Color, width: Float, dashed: Boolean, value: (ChartPoint) -> Int) {
            for (j in 0 until n - 1) {
                val f = (p - j).coerceIn(0f, 1f)
                if (f <= 0f) break

                val a = Offset(xAt(j), yAt(value(points[j])))
                val b = Offset(xAt(j + 1), yAt(value(points[j + 1])))
                val e = Offset(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)

                if (dashed) {
                    drawLine(
                        color = color,
                        start = a,
                        end = e,
                        strokeWidth = width,
                        cap = StrokeCap.Round,
                        pathEffect = dash
                    )
                } else {
                    // الخط بيتدرّج لونه على طوله زي الرسم المرجعي
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(ptColor[j], ptColor[j + 1]),
                            start = a,
                            end = b
                        ),
                        start = a,
                        end = e,
                        strokeWidth = width,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        drawSeries(k.ink2.copy(alpha = 0.85f), 2.5.dp.toPx(), true) { it.required }
        drawSeries(lineColor, 3.8.dp.toPx(), false) { it.taken }

        // النقط
        for (i in 0 until n) {
            if (p < i - 0.01f) break

            val x = xAt(i)

            val req = Offset(x, yAt(points[i].required))
            drawCircle(color = k.surface, radius = 5.5.dp.toPx(), center = req)
            drawCircle(
                color = k.ink2,
                radius = 5.5.dp.toPx(),
                center = req,
                style = Stroke(width = 2.dp.toPx())
            )

            val tak = Offset(x, yAt(points[i].taken))
            drawCircle(color = ptColor[i], radius = 7.dp.toPx(), center = tak)
            drawCircle(color = Color.White, radius = 3.dp.toPx(), center = tak)
        }

        // أرقام آخر نقطة (المطلوب والمتناول) في مربعات صغيرة
        val badgeAlpha = ((progress.value - 0.85f) / 0.15f).coerceIn(0f, 1f)

        if (badgeAlpha > 0f) {
            val last = points.last()
            val gap = 22.dp.toPx()

            var reqY = yAt(last.required)
            var takY = yAt(last.taken)

            if (abs(reqY - takY) < gap) {
                val mid = (reqY + takY) / 2f
                reqY = mid - gap / 2f
                takY = mid + gap / 2f
            }

            val left = xAt(n - 1) + 14.dp.toPx()

            fun badge(text: String, cy: Float, bg: Color) {
                val fg = if (bg.luminance() > 0.55f) Color(0xFF0C1A38) else Color.White
                val lay = measurer.measure(
                    text,
                    TextStyle(color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                )
                val w = lay.size.width + 14.dp.toPx()
                val h = lay.size.height + 6.dp.toPx()

                drawRoundRect(
                    color = bg,
                    topLeft = Offset(left, cy - h / 2f),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(7.dp.toPx()),
                    alpha = badgeAlpha
                )
                drawText(
                    textLayoutResult = lay,
                    topLeft = Offset(left + 7.dp.toPx(), cy - lay.size.height / 2f),
                    alpha = badgeAlpha
                )
            }

            badge(last.required.toString(), reqY, k.ink2)
            badge(last.taken.toString(), takY, lineColor)
        }
    }
}
