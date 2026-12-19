package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded

/**
 * Geometric Canvas glyph set adapting to ROUNDED / ANGULAR appearance just like ikna.
 */
enum class KagamiGlyph {
    MIRROR,
    RHYTHM,
    SLIDERS,
    CHECK,
    CHEVRON_LEFT,
    CHEVRON_RIGHT,
    CHEVRON_DOWN,
    MORE_VERT,
    COPY,
    PLUS,
    MOON,
    BATTERY,
    CHARGING,
    WIFI,
    CELLULAR,
    OFFLINE,
    HEADPHONES,
    SPEAKER,
    VOLUME,
    VIBRATE,
    SILENT,
    HOME,
    OUTSIDE,
    BELL
}

@Composable
fun KagamiGlyphIcon(
    glyph: KagamiGlyph,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    accentColor: Color = color,
    contentDescription: String? = null
) {
    val rounded = LocalKagamiRounded.current
    val a11y = if (contentDescription == null) {
        Modifier
    } else {
        Modifier.semantics { this.contentDescription = contentDescription }
    }

    Canvas(modifier = modifier.size(size).then(a11y)) {
        val s = this.size.minDimension
        val sw = (s * 0.095f).coerceAtLeast(1.4.dp.toPx())
        val cap = if (rounded) StrokeCap.Round else StrokeCap.Butt
        val join = if (rounded) StrokeJoin.Round else StrokeJoin.Miter
        val stroke = Stroke(width = sw, cap = cap, join = join)
        val corner = CornerRadius(if (rounded) s * 0.12f else 0f)

        when (glyph) {
            KagamiGlyph.MIRROR -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(s * 0.16f, s * 0.10f),
                    size = Size(s * 0.68f, s * 0.80f),
                    cornerRadius = corner,
                    style = stroke
                )
                drawLine(accentColor, Offset(s * 0.34f, s * 0.68f), Offset(s * 0.66f, s * 0.34f), sw, cap)
            }

            KagamiGlyph.RHYTHM -> {
                val barW = s * 0.16f
                val barCorner = CornerRadius(if (rounded) barW * 0.45f else 0f)
                val heights = listOf(0.42f, 0.84f, 0.58f, 0.30f)
                val gap = (s - barW * heights.size) / (heights.size + 1)
                heights.forEachIndexed { idx, frac ->
                    val h = s * frac
                    val x = gap + idx * (barW + gap)
                    drawRoundRect(color, Offset(x, s - h - s * 0.08f), Size(barW, h), barCorner)
                }
            }

            KagamiGlyph.SLIDERS -> {
                val y1 = s * 0.30f
                val y2 = s * 0.70f
                drawLine(color, Offset(s * 0.12f, y1), Offset(s * 0.88f, y1), sw, cap)
                drawLine(color, Offset(s * 0.12f, y2), Offset(s * 0.88f, y2), sw, cap)
                val k = s * 0.22f
                drawRoundRect(color, Offset(s * 0.25f, y1 - k / 2f), Size(k, k), CornerRadius(if (rounded) k / 2f else 0f))
                drawRoundRect(color, Offset(s * 0.56f, y2 - k / 2f), Size(k, k), CornerRadius(if (rounded) k / 2f else 0f))
            }

            KagamiGlyph.CHECK -> {
                val path = Path().apply {
                    moveTo(s * 0.20f, s * 0.52f)
                    lineTo(s * 0.42f, s * 0.74f)
                    lineTo(s * 0.82f, s * 0.28f)
                }
                drawPath(path, color, style = stroke)
            }

            KagamiGlyph.CHEVRON_LEFT -> {
                val path = Path().apply {
                    moveTo(s * 0.62f, s * 0.24f)
                    lineTo(s * 0.34f, s * 0.50f)
                    lineTo(s * 0.62f, s * 0.76f)
                }
                drawPath(path, color, style = stroke)
            }

            KagamiGlyph.CHEVRON_RIGHT -> {
                val path = Path().apply {
                    moveTo(s * 0.38f, s * 0.24f)
                    lineTo(s * 0.66f, s * 0.50f)
                    lineTo(s * 0.38f, s * 0.76f)
                }
                drawPath(path, color, style = stroke)
            }

            KagamiGlyph.CHEVRON_DOWN -> {
                val path = Path().apply {
                    moveTo(s * 0.24f, s * 0.38f)
                    lineTo(s * 0.50f, s * 0.66f)
                    lineTo(s * 0.76f, s * 0.38f)
                }
                drawPath(path, color, style = stroke)
            }

            KagamiGlyph.MORE_VERT -> {
                val d = s * 0.16f
                val x = (s - d) / 2f
                val r = CornerRadius(if (rounded) d / 2f else 0f)
                drawRoundRect(color, Offset(x, s * 0.14f), Size(d, d), r)
                drawRoundRect(color, Offset(x, s * 0.42f), Size(d, d), r)
                drawRoundRect(color, Offset(x, s * 0.70f), Size(d, d), r)
            }

            KagamiGlyph.COPY -> {
                drawRoundRect(color, Offset(s * 0.32f, s * 0.32f), Size(s * 0.52f, s * 0.54f), corner, style = stroke)
                val back = Path().apply {
                    moveTo(s * 0.62f, s * 0.30f)
                    lineTo(s * 0.62f, s * 0.16f)
                    lineTo(s * 0.16f, s * 0.16f)
                    lineTo(s * 0.16f, s * 0.68f)
                    lineTo(s * 0.30f, s * 0.68f)
                }
                drawPath(back, color, style = stroke)
            }

            KagamiGlyph.PLUS -> {
                drawLine(color, Offset(s * 0.50f, s * 0.20f), Offset(s * 0.50f, s * 0.80f), sw, cap)
                drawLine(color, Offset(s * 0.20f, s * 0.50f), Offset(s * 0.80f, s * 0.50f), sw, cap)
            }

            KagamiGlyph.MOON -> {
                val path = Path().apply {
                    moveTo(s * 0.68f, s * 0.18f)
                    cubicTo(s * 0.36f, s * 0.22f, s * 0.20f, s * 0.54f, s * 0.36f, s * 0.76f)
                    cubicTo(s * 0.50f, s * 0.90f, s * 0.76f, s * 0.84f, s * 0.84f, s * 0.66f)
                    cubicTo(s * 0.60f, s * 0.70f, s * 0.46f, s * 0.48f, s * 0.68f, s * 0.18f)
                    close()
                }
                drawPath(path, color, style = stroke)
            }

            KagamiGlyph.BATTERY -> {
                drawRoundRect(color, Offset(s * 0.10f, s * 0.26f), Size(s * 0.72f, s * 0.48f), corner, style = stroke)
                drawRoundRect(color, Offset(s * 0.85f, s * 0.39f), Size(s * 0.08f, s * 0.22f), CornerRadius(if (rounded) s * 0.04f else 0f))
                drawRoundRect(color, Offset(s * 0.20f, s * 0.36f), Size(s * 0.44f, s * 0.28f), CornerRadius(if (rounded) s * 0.04f else 0f))
            }

            KagamiGlyph.CHARGING -> {
                val bolt = Path().apply {
                    moveTo(s * 0.56f, s * 0.12f)
                    lineTo(s * 0.26f, s * 0.54f)
                    lineTo(s * 0.48f, s * 0.54f)
                    lineTo(s * 0.42f, s * 0.88f)
                    lineTo(s * 0.74f, s * 0.44f)
                    lineTo(s * 0.52f, s * 0.44f)
                    close()
                }
                drawPath(bolt, accentColor)
            }

            KagamiGlyph.WIFI -> {
                drawArc(color, 225f, 90f, false, Offset(s * 0.08f, s * 0.24f), Size(s * 0.84f, s * 0.84f), style = stroke)
                drawArc(color, 225f, 90f, false, Offset(s * 0.24f, s * 0.42f), Size(s * 0.52f, s * 0.52f), style = stroke)
                drawCircle(color, radius = s * 0.07f, center = Offset(s * 0.50f, s * 0.76f))
            }

            KagamiGlyph.CELLULAR -> {
                val w = s * 0.14f
                val r = CornerRadius(if (rounded) w * 0.4f else 0f)
                listOf(0.28f, 0.50f, 0.72f, 0.90f).forEachIndexed { i, frac ->
                    val h = s * 0.72f * frac
                    drawRoundRect(color, Offset(s * 0.10f + i * (w + s * 0.08f), s * 0.86f - h), Size(w, h), r)
                }
            }

            KagamiGlyph.OFFLINE -> {
                drawCircle(color, radius = s * 0.34f, center = Offset(s * 0.50f, s * 0.50f), style = stroke)
                drawLine(color, Offset(s * 0.24f, s * 0.76f), Offset(s * 0.76f, s * 0.24f), sw, cap)
            }

            KagamiGlyph.HEADPHONES -> {
                drawArc(color, 180f, 180f, false, Offset(s * 0.16f, s * 0.18f), Size(s * 0.68f, s * 0.64f), style = stroke)
                drawRoundRect(color, Offset(s * 0.12f, s * 0.50f), Size(s * 0.18f, s * 0.30f), corner)
                drawRoundRect(color, Offset(s * 0.70f, s * 0.50f), Size(s * 0.18f, s * 0.30f), corner)
            }

            KagamiGlyph.SPEAKER -> {
                val cone = Path().apply {
                    moveTo(s * 0.12f, s * 0.38f)
                    lineTo(s * 0.30f, s * 0.38f)
                    lineTo(s * 0.52f, s * 0.18f)
                    lineTo(s * 0.52f, s * 0.82f)
                    lineTo(s * 0.30f, s * 0.62f)
                    lineTo(s * 0.12f, s * 0.62f)
                    close()
                }
                drawPath(cone, color)
                drawArc(color, -45f, 90f, false, Offset(s * 0.44f, s * 0.28f), Size(s * 0.36f, s * 0.44f), style = stroke)
            }

            KagamiGlyph.VOLUME -> {
                val cone = Path().apply {
                    moveTo(s * 0.10f, s * 0.38f)
                    lineTo(s * 0.28f, s * 0.38f)
                    lineTo(s * 0.48f, s * 0.20f)
                    lineTo(s * 0.48f, s * 0.80f)
                    lineTo(s * 0.28f, s * 0.62f)
                    lineTo(s * 0.10f, s * 0.62f)
                    close()
                }
                drawPath(cone, color)
                drawLine(color, Offset(s * 0.64f, s * 0.36f), Offset(s * 0.64f, s * 0.64f), sw, cap)
                drawLine(color, Offset(s * 0.80f, s * 0.26f), Offset(s * 0.80f, s * 0.74f), sw, cap)
            }

            KagamiGlyph.VIBRATE -> {
                drawRoundRect(color, Offset(s * 0.32f, s * 0.20f), Size(s * 0.36f, s * 0.60f), corner, style = stroke)
                drawLine(color, Offset(s * 0.16f, s * 0.32f), Offset(s * 0.16f, s * 0.68f), sw, cap)
                drawLine(color, Offset(s * 0.84f, s * 0.32f), Offset(s * 0.84f, s * 0.68f), sw, cap)
            }

            KagamiGlyph.SILENT -> {
                val cone = Path().apply {
                    moveTo(s * 0.12f, s * 0.38f)
                    lineTo(s * 0.28f, s * 0.38f)
                    lineTo(s * 0.48f, s * 0.20f)
                    lineTo(s * 0.48f, s * 0.80f)
                    lineTo(s * 0.28f, s * 0.62f)
                    lineTo(s * 0.12f, s * 0.62f)
                    close()
                }
                drawPath(cone, color)
                drawLine(color, Offset(s * 0.64f, s * 0.38f), Offset(s * 0.86f, s * 0.62f), sw, cap)
                drawLine(color, Offset(s * 0.86f, s * 0.38f), Offset(s * 0.64f, s * 0.62f), sw, cap)
            }

            KagamiGlyph.HOME -> {
                val roof = Path().apply {
                    moveTo(s * 0.14f, s * 0.48f)
                    lineTo(s * 0.50f, s * 0.16f)
                    lineTo(s * 0.86f, s * 0.48f)
                }
                drawPath(roof, color, style = stroke)
                val walls = Path().apply {
                    moveTo(s * 0.24f, s * 0.44f)
                    lineTo(s * 0.24f, s * 0.84f)
                    lineTo(s * 0.76f, s * 0.84f)
                    lineTo(s * 0.76f, s * 0.44f)
                }
                drawPath(walls, color, style = stroke)
            }

            KagamiGlyph.OUTSIDE -> {
                drawCircle(color, radius = s * 0.34f, center = Offset(s * 0.50f, s * 0.50f), style = stroke)
                drawLine(accentColor, Offset(s * 0.36f, s * 0.64f), Offset(s * 0.66f, s * 0.34f), sw, cap)
                val arrow = Path().apply {
                    moveTo(s * 0.48f, s * 0.34f)
                    lineTo(s * 0.66f, s * 0.34f)
                    lineTo(s * 0.66f, s * 0.52f)
                }
                drawPath(arrow, accentColor, style = stroke)
            }

            KagamiGlyph.BELL -> {
                val bell = Path().apply {
                    moveTo(s * 0.24f, s * 0.70f)
                    lineTo(s * 0.76f, s * 0.70f)
                    lineTo(s * 0.70f, s * 0.60f)
                    lineTo(s * 0.70f, s * 0.44f)
                    cubicTo(s * 0.70f, s * 0.24f, s * 0.30f, s * 0.24f, s * 0.30f, s * 0.44f)
                    lineTo(s * 0.30f, s * 0.60f)
                    close()
                }
                drawPath(bell, color, style = stroke)
                drawLine(color, Offset(s * 0.44f, s * 0.82f), Offset(s * 0.56f, s * 0.82f), sw, cap)
            }
        }
    }
}
