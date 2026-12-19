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
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded

/**
 * Tactile 24x24 optical vector glyph set for Kagami (Lane & SF Symbols inspired).
 * Supports [filled] active states for bold navigation/emphasis icons and adapts cleanly
 * to ROUNDED / ANGULAR corner modes.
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
    BELL,
    VINYL,
    PERSON,
    HEART_FILLED,
    HEART_OUTLINE,
    REPEAT,
    ARROW_RIGHT,
    CLOSE,
    SEARCH,
    PALETTE,
    EYE_OFF,
    DATABASE,
    SYNC_LAN,
    MODULES,
    SHIELD_KEY,
    DOWNLOAD,
    INFO,
    FOOTSTEPS,
    SPARK,
    PLAY,
    GAMEPAD,
    GLOBE,
    CHAT_BUBBLE
}

@Composable
fun KagamiGlyphIcon(
    glyph: KagamiGlyph,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    accentColor: Color = color,
    filled: Boolean = false,
    strokeScale: Float = 1f,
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
        val sw = ((s * 0.092f) * strokeScale).coerceAtLeast(1.45.dp.toPx())
        val thinSw = (sw * 0.82f).coerceAtLeast(1.15.dp.toPx())
        val cap = if (rounded) StrokeCap.Round else StrokeCap.Butt
        val join = if (rounded) StrokeJoin.Round else StrokeJoin.Miter
        val stroke = Stroke(width = sw, cap = cap, join = join)
        val thinStroke = Stroke(width = thinSw, cap = cap, join = join)
        val corner = CornerRadius(if (rounded) s * 0.14f else 0f)

        when (glyph) {
            KagamiGlyph.MIRROR -> {
                val frameCorner = CornerRadius(if (rounded) s * 0.20f else 0f)
                if (filled) {
                    drawRoundRect(
                        color = color.copy(alpha = 0.18f),
                        topLeft = Offset(s * 0.15f, s * 0.10f),
                        size = Size(s * 0.70f, s * 0.80f),
                        cornerRadius = frameCorner,
                        style = Fill
                    )
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(s * 0.15f, s * 0.10f),
                    size = Size(s * 0.70f, s * 0.80f),
                    cornerRadius = frameCorner,
                    style = stroke
                )
                drawLine(accentColor, Offset(s * 0.34f, s * 0.68f), Offset(s * 0.66f, s * 0.32f), sw, cap)
                drawLine(accentColor.copy(alpha = 0.55f), Offset(s * 0.34f, s * 0.44f), Offset(s * 0.48f, s * 0.28f), thinSw, cap)
            }

            // Today tab: bold tactile clock / day-dial (duotone filled when active)
            KagamiGlyph.RHYTHM -> {
                if (filled) {
                    drawCircle(color.copy(alpha = 0.20f), radius = s * 0.40f, center = Offset(s * 0.50f, s * 0.50f), style = Fill)
                }
                drawCircle(color, radius = s * 0.40f, center = Offset(s * 0.50f, s * 0.50f), style = stroke)
                // Crisp 12/3/6/9 dial ticks for watch-instrument feel
                drawLine(color.copy(alpha = 0.45f), Offset(s * 0.50f, s * 0.16f), Offset(s * 0.50f, s * 0.21f), thinSw, cap)
                drawLine(color.copy(alpha = 0.45f), Offset(s * 0.50f, s * 0.79f), Offset(s * 0.50f, s * 0.84f), thinSw, cap)
                drawLine(color.copy(alpha = 0.45f), Offset(s * 0.16f, s * 0.50f), Offset(s * 0.21f, s * 0.50f), thinSw, cap)
                drawLine(color.copy(alpha = 0.45f), Offset(s * 0.79f, s * 0.50f), Offset(s * 0.84f, s * 0.50f), thinSw, cap)
                // Hands
                drawLine(color, Offset(s * 0.50f, s * 0.28f), Offset(s * 0.50f, s * 0.50f), sw * 1.05f, cap)
                drawLine(accentColor, Offset(s * 0.50f, s * 0.50f), Offset(s * 0.68f, s * 0.60f), sw * 1.05f, cap)
                drawCircle(accentColor, radius = s * 0.068f, center = Offset(s * 0.50f, s * 0.50f))
            }

            // Music tab: richer beamed eighth notes with slanted solid beam & tilted noteheads (Apple Music / Lane craft)
            KagamiGlyph.VINYL -> {
                // Thick angled top beam polygon
                val beamBar = Path().apply {
                    moveTo(s * 0.34f, s * 0.22f)
                    lineTo(s * 0.82f, s * 0.13f)
                    lineTo(s * 0.82f, s * 0.27f)
                    lineTo(s * 0.34f, s * 0.36f)
                    close()
                }
                drawPath(beamBar, if (filled) accentColor else color, style = Fill)
                // Crisp stems
                drawLine(color, Offset(s * 0.365f, s * 0.28f), Offset(s * 0.365f, s * 0.72f), sw * 1.05f, cap)
                drawLine(if (filled) accentColor else color, Offset(s * 0.795f, s * 0.19f), Offset(s * 0.795f, s * 0.64f), sw * 1.05f, cap)
                // Tilted optical noteheads (-18 deg)
                rotate(degrees = -18f, pivot = Offset(s * 0.26f, s * 0.74f)) {
                    drawOval(
                        color = color,
                        topLeft = Offset(s * 0.13f, s * 0.64f),
                        size = Size(s * 0.26f, s * 0.20f),
                        style = Fill
                    )
                }
                rotate(degrees = -18f, pivot = Offset(s * 0.69f, s * 0.65f)) {
                    drawOval(
                        color = accentColor,
                        topLeft = Offset(s * 0.56f, s * 0.55f),
                        size = Size(s * 0.26f, s * 0.20f),
                        style = Fill
                    )
                }
            }

            // Profile tab: solid/duotone sculpted bust when active, crisp stroke when idle
            KagamiGlyph.PERSON -> {
                val headCenter = Offset(s * 0.50f, s * 0.30f)
                val shoulders = Path().apply {
                    moveTo(s * 0.17f, s * 0.84f)
                    cubicTo(s * 0.18f, s * 0.57f, s * 0.82f, s * 0.57f, s * 0.83f, s * 0.84f)
                    if (filled) close()
                }
                if (filled) {
                    drawCircle(accentColor, radius = s * 0.18f, center = headCenter, style = Fill)
                    drawPath(shoulders, color.copy(alpha = 0.24f), style = Fill)
                    drawPath(shoulders, color, style = stroke)
                } else {
                    drawCircle(color, radius = s * 0.175f, center = headCenter, style = stroke)
                    drawPath(shoulders, color, style = stroke)
                }
            }

            // System tab: bold precision mixer knobs
            KagamiGlyph.SLIDERS -> {
                val y1 = s * 0.25f
                val y2 = s * 0.50f
                val y3 = s * 0.75f
                drawLine(color.copy(alpha = if (filled) 0.55f else 0.85f), Offset(s * 0.14f, y1), Offset(s * 0.86f, y1), sw * 0.9f, cap)
                drawLine(color.copy(alpha = if (filled) 0.55f else 0.85f), Offset(s * 0.14f, y2), Offset(s * 0.86f, y2), sw * 0.9f, cap)
                drawLine(color.copy(alpha = if (filled) 0.55f else 0.85f), Offset(s * 0.14f, y3), Offset(s * 0.86f, y3), sw * 0.9f, cap)
                val r = if (filled) s * 0.115f else s * 0.095f
                drawCircle(accentColor, r, Offset(s * 0.34f, y1))
                drawCircle(color, r, Offset(s * 0.66f, y2))
                drawCircle(if (filled) accentColor else color, r, Offset(s * 0.42f, y3))
            }

            // Plush, Apple Music / Lane-proportioned heart (soft full lobes, clean tip)
            KagamiGlyph.HEART_FILLED -> {
                val heart = plushHeartPath(s)
                drawPath(heart, accentColor, style = Fill)
            }

            KagamiGlyph.HEART_OUTLINE -> {
                val heart = plushHeartPath(s)
                drawPath(heart, color, style = stroke)
            }

            KagamiGlyph.REPEAT -> {
                val top = Path().apply {
                    moveTo(s * 0.20f, s * 0.44f)
                    lineTo(s * 0.20f, s * 0.32f)
                    lineTo(s * 0.78f, s * 0.32f)
                }
                drawPath(top, color, style = stroke)
                val topHead = Path().apply {
                    moveTo(s * 0.66f, s * 0.20f)
                    lineTo(s * 0.79f, s * 0.32f)
                    lineTo(s * 0.66f, s * 0.44f)
                }
                drawPath(topHead, color, style = stroke)
                val bot = Path().apply {
                    moveTo(s * 0.80f, s * 0.56f)
                    lineTo(s * 0.80f, s * 0.68f)
                    lineTo(s * 0.22f, s * 0.68f)
                }
                drawPath(bot, color, style = stroke)
                val botHead = Path().apply {
                    moveTo(s * 0.34f, s * 0.56f)
                    lineTo(s * 0.21f, s * 0.68f)
                    lineTo(s * 0.34f, s * 0.80f)
                }
                drawPath(botHead, color, style = stroke)
            }

            KagamiGlyph.ARROW_RIGHT -> {
                drawLine(color, Offset(s * 0.18f, s * 0.50f), Offset(s * 0.78f, s * 0.50f), sw, cap)
                val head = Path().apply {
                    moveTo(s * 0.56f, s * 0.28f)
                    lineTo(s * 0.80f, s * 0.50f)
                    lineTo(s * 0.56f, s * 0.72f)
                }
                drawPath(head, color, style = stroke)
            }

            KagamiGlyph.CLOSE -> {
                drawLine(color, Offset(s * 0.24f, s * 0.24f), Offset(s * 0.76f, s * 0.76f), sw, cap)
                drawLine(color, Offset(s * 0.76f, s * 0.24f), Offset(s * 0.24f, s * 0.76f), sw, cap)
            }

            KagamiGlyph.SEARCH -> {
                drawCircle(color, radius = s * 0.28f, center = Offset(s * 0.44f, s * 0.44f), style = stroke)
                drawLine(color, Offset(s * 0.65f, s * 0.65f), Offset(s * 0.84f, s * 0.84f), sw, cap)
            }

            // Appearance: crisp layered color-swatch fan (SF Symbols `swatchpalette` inspired)
            KagamiGlyph.PALETTE -> {
                val cardCorner = CornerRadius(if (rounded) s * 0.11f else 0f)
                // Back swatch card tilted right
                rotate(degrees = 22f, pivot = Offset(s * 0.42f, s * 0.78f)) {
                    drawRoundRect(
                        color = accentColor.copy(alpha = 0.32f),
                        topLeft = Offset(s * 0.32f, s * 0.18f),
                        size = Size(s * 0.32f, s * 0.66f),
                        cornerRadius = cardCorner,
                        style = Fill
                    )
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(s * 0.32f, s * 0.18f),
                        size = Size(s * 0.32f, s * 0.66f),
                        cornerRadius = cardCorner,
                        style = thinStroke
                    )
                }
                // Front upright swatch card
                drawRoundRect(
                    color = color.copy(alpha = 0.14f),
                    topLeft = Offset(s * 0.20f, s * 0.16f),
                    size = Size(s * 0.36f, s * 0.68f),
                    cornerRadius = cardCorner,
                    style = Fill
                )
                drawRoundRect(
                    color = color,
                    topLeft = Offset(s * 0.20f, s * 0.16f),
                    size = Size(s * 0.36f, s * 0.68f),
                    cornerRadius = cardCorner,
                    style = stroke
                )
                // Pivot rivet dot at bottom of fan
                drawCircle(accentColor, radius = s * 0.055f, center = Offset(s * 0.38f, s * 0.70f))
            }

            KagamiGlyph.EYE_OFF -> {
                val eye = Path().apply {
                    moveTo(s * 0.12f, s * 0.50f)
                    cubicTo(s * 0.28f, s * 0.24f, s * 0.72f, s * 0.24f, s * 0.88f, s * 0.50f)
                    cubicTo(s * 0.72f, s * 0.76f, s * 0.28f, s * 0.76f, s * 0.12f, s * 0.50f)
                }
                drawPath(eye, color, style = stroke)
                drawCircle(color, radius = s * 0.11f, center = Offset(s * 0.50f, s * 0.50f), style = thinStroke)
                drawLine(accentColor, Offset(s * 0.18f, s * 0.82f), Offset(s * 0.82f, s * 0.18f), sw, cap)
            }

            KagamiGlyph.DATABASE -> {
                drawOval(color, Offset(s * 0.18f, s * 0.14f), Size(s * 0.64f, s * 0.22f), style = stroke)
                drawLine(color, Offset(s * 0.18f, s * 0.25f), Offset(s * 0.18f, s * 0.75f), sw, cap)
                drawLine(color, Offset(s * 0.82f, s * 0.25f), Offset(s * 0.82f, s * 0.75f), sw, cap)
                drawArc(color, 0f, 180f, false, Offset(s * 0.18f, s * 0.40f), Size(s * 0.64f, s * 0.20f), style = thinStroke)
                drawArc(color, 0f, 180f, false, Offset(s * 0.18f, s * 0.64f), Size(s * 0.64f, s * 0.22f), style = stroke)
            }

            KagamiGlyph.SYNC_LAN -> {
                drawRoundRect(color, Offset(s * 0.14f, s * 0.20f), Size(s * 0.72f, s * 0.46f), corner, style = stroke)
                drawLine(color, Offset(s * 0.34f, s * 0.80f), Offset(s * 0.66f, s * 0.80f), sw, cap)
                drawLine(color, Offset(s * 0.50f, s * 0.66f), Offset(s * 0.50f, s * 0.80f), sw, cap)
                drawCircle(accentColor, radius = s * 0.06f, center = Offset(s * 0.50f, s * 0.43f))
            }

            KagamiGlyph.MODULES -> {
                val box = s * 0.30f
                val r = CornerRadius(if (rounded) s * 0.08f else 0f)
                drawRoundRect(color, Offset(s * 0.16f, s * 0.16f), Size(box, box), r, style = stroke)
                drawRoundRect(accentColor, Offset(s * 0.54f, s * 0.16f), Size(box, box), r, style = stroke)
                drawRoundRect(color, Offset(s * 0.16f, s * 0.54f), Size(box, box), r, style = stroke)
                drawRoundRect(color, Offset(s * 0.54f, s * 0.54f), Size(box, box), r, style = stroke)
            }

            KagamiGlyph.SHIELD_KEY -> {
                val shield = Path().apply {
                    moveTo(s * 0.50f, s * 0.12f)
                    lineTo(s * 0.82f, s * 0.24f)
                    lineTo(s * 0.82f, s * 0.50f)
                    cubicTo(s * 0.82f, s * 0.70f, s * 0.66f, s * 0.82f, s * 0.50f, s * 0.88f)
                    cubicTo(s * 0.34f, s * 0.82f, s * 0.18f, s * 0.70f, s * 0.18f, s * 0.50f)
                    lineTo(s * 0.18f, s * 0.24f)
                    close()
                }
                drawPath(shield, color, style = stroke)
                val tick = Path().apply {
                    moveTo(s * 0.36f, s * 0.50f)
                    lineTo(s * 0.47f, s * 0.61f)
                    lineTo(s * 0.66f, s * 0.40f)
                }
                drawPath(tick, accentColor, style = stroke)
            }

            KagamiGlyph.DOWNLOAD -> {
                drawLine(color, Offset(s * 0.50f, s * 0.16f), Offset(s * 0.50f, s * 0.66f), sw, cap)
                val head = Path().apply {
                    moveTo(s * 0.30f, s * 0.48f)
                    lineTo(s * 0.50f, s * 0.68f)
                    lineTo(s * 0.70f, s * 0.48f)
                }
                drawPath(head, color, style = stroke)
                drawLine(color, Offset(s * 0.20f, s * 0.84f), Offset(s * 0.80f, s * 0.84f), sw, cap)
            }

            KagamiGlyph.INFO -> {
                drawCircle(color, radius = s * 0.38f, center = Offset(s * 0.50f, s * 0.50f), style = stroke)
                drawCircle(accentColor, radius = s * 0.055f, center = Offset(s * 0.50f, s * 0.33f))
                drawLine(color, Offset(s * 0.50f, s * 0.46f), Offset(s * 0.50f, s * 0.70f), sw, cap)
            }

            // Movement: crisp Apple Health `figure.walk` silhouette (replaces crude double ovals)
            KagamiGlyph.FOOTSTEPS -> {
                // Head
                drawCircle(accentColor, radius = s * 0.095f, center = Offset(s * 0.56f, s * 0.20f), style = Fill)
                // Torso leaning slightly forward
                drawLine(color, Offset(s * 0.52f, s * 0.34f), Offset(s * 0.46f, s * 0.57f), sw * 1.15f, cap)
                // Arms in natural stride
                val arms = Path().apply {
                    moveTo(s * 0.28f, s * 0.50f)
                    lineTo(s * 0.42f, s * 0.38f)
                    lineTo(s * 0.54f, s * 0.36f)
                    lineTo(s * 0.66f, s * 0.46f)
                    lineTo(s * 0.75f, s * 0.44f)
                }
                drawPath(arms, color, style = Stroke(width = sw * 0.92f, cap = cap, join = join))
                // Front leg striding forward
                val frontLeg = Path().apply {
                    moveTo(s * 0.47f, s * 0.56f)
                    lineTo(s * 0.62f, s * 0.68f)
                    lineTo(s * 0.68f, s * 0.86f)
                }
                drawPath(frontLeg, accentColor, style = Stroke(width = sw * 1.05f, cap = cap, join = join))
                // Back leg pushing off
                val backLeg = Path().apply {
                    moveTo(s * 0.46f, s * 0.57f)
                    lineTo(s * 0.38f, s * 0.72f)
                    lineTo(s * 0.27f, s * 0.85f)
                }
                drawPath(backLeg, color, style = Stroke(width = sw * 1.05f, cap = cap, join = join))
            }

            KagamiGlyph.SPARK -> {
                val star = Path().apply {
                    moveTo(s * 0.50f, s * 0.12f)
                    quadraticTo(s * 0.54f, s * 0.46f, s * 0.88f, s * 0.50f)
                    quadraticTo(s * 0.54f, s * 0.54f, s * 0.50f, s * 0.88f)
                    quadraticTo(s * 0.46f, s * 0.54f, s * 0.12f, s * 0.50f)
                    quadraticTo(s * 0.46f, s * 0.46f, s * 0.50f, s * 0.12f)
                    close()
                }
                drawPath(star, accentColor, style = if (filled) Fill else stroke)
            }

            KagamiGlyph.PLAY -> {
                val tri = Path().apply {
                    moveTo(s * 0.32f, s * 0.22f)
                    lineTo(s * 0.78f, s * 0.50f)
                    lineTo(s * 0.32f, s * 0.78f)
                    close()
                }
                drawPath(tri, color, style = Fill)
            }

            KagamiGlyph.GAMEPAD -> {
                val pad = Path().apply {
                    moveTo(s * 0.28f, s * 0.32f)
                    lineTo(s * 0.72f, s * 0.32f)
                    cubicTo(s * 0.86f, s * 0.32f, s * 0.90f, s * 0.52f, s * 0.84f, s * 0.70f)
                    cubicTo(s * 0.80f, s * 0.80f, s * 0.68f, s * 0.78f, s * 0.62f, s * 0.66f)
                    lineTo(s * 0.38f, s * 0.66f)
                    cubicTo(s * 0.32f, s * 0.78f, s * 0.20f, s * 0.80f, s * 0.16f, s * 0.70f)
                    cubicTo(s * 0.10f, s * 0.52f, s * 0.14f, s * 0.32f, s * 0.28f, s * 0.32f)
                    close()
                }
                drawPath(pad, color, style = stroke)
                drawLine(color, Offset(s * 0.28f, s * 0.49f), Offset(s * 0.40f, s * 0.49f), thinSw, cap)
                drawLine(color, Offset(s * 0.34f, s * 0.43f), Offset(s * 0.34f, s * 0.55f), thinSw, cap)
                drawCircle(accentColor, radius = s * 0.045f, center = Offset(s * 0.66f, s * 0.46f))
                drawCircle(accentColor, radius = s * 0.045f, center = Offset(s * 0.74f, s * 0.53f))
            }

            KagamiGlyph.GLOBE -> {
                drawCircle(color, radius = s * 0.36f, center = Offset(s * 0.50f, s * 0.50f), style = stroke)
                drawOval(color, Offset(s * 0.34f, s * 0.14f), Size(s * 0.32f, s * 0.72f), style = thinStroke)
                drawLine(color, Offset(s * 0.15f, s * 0.50f), Offset(s * 0.85f, s * 0.50f), thinSw, cap)
            }

            KagamiGlyph.CHAT_BUBBLE -> {
                val bubble = Path().apply {
                    moveTo(s * 0.20f, s * 0.22f)
                    lineTo(s * 0.80f, s * 0.22f)
                    cubicTo(s * 0.86f, s * 0.22f, s * 0.88f, s * 0.26f, s * 0.88f, s * 0.32f)
                    lineTo(s * 0.88f, s * 0.60f)
                    cubicTo(s * 0.88f, s * 0.66f, s * 0.84f, s * 0.70f, s * 0.78f, s * 0.70f)
                    lineTo(s * 0.42f, s * 0.70f)
                    lineTo(s * 0.22f, s * 0.84f)
                    lineTo(s * 0.22f, s * 0.70f)
                    cubicTo(s * 0.16f, s * 0.70f, s * 0.12f, s * 0.66f, s * 0.12f, s * 0.60f)
                    lineTo(s * 0.12f, s * 0.32f)
                    cubicTo(s * 0.12f, s * 0.26f, s * 0.15f, s * 0.22f, s * 0.20f, s * 0.22f)
                    close()
                }
                drawPath(bubble, color, style = stroke)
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
                val d = s * 0.14f
                val x = (s - d) / 2f
                val r = CornerRadius(if (rounded) d / 2f else 0f)
                drawRoundRect(color, Offset(x, s * 0.16f), Size(d, d), r)
                drawRoundRect(color, Offset(x, s * 0.43f), Size(d, d), r)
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
                drawPath(path, color, style = if (filled) Fill else stroke)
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
                val w = s * 0.13f
                val r = CornerRadius(if (rounded) w * 0.4f else 0f)
                listOf(0.28f, 0.50f, 0.72f, 0.90f).forEachIndexed { i, frac ->
                    val h = s * 0.72f * frac
                    drawRoundRect(color, Offset(s * 0.11f + i * (w + s * 0.085f), s * 0.86f - h), Size(w, h), r)
                }
            }

            KagamiGlyph.OFFLINE -> {
                drawCircle(color, radius = s * 0.34f, center = Offset(s * 0.50f, s * 0.50f), style = stroke)
                drawLine(color, Offset(s * 0.24f, s * 0.76f), Offset(s * 0.76f, s * 0.24f), sw, cap)
            }

            KagamiGlyph.HEADPHONES -> {
                drawArc(color, 180f, 180f, false, Offset(s * 0.16f, s * 0.18f), Size(s * 0.68f, s * 0.64f), style = stroke)
                drawRoundRect(color, Offset(s * 0.12f, s * 0.50f), Size(s * 0.18f, s * 0.30f), corner, style = stroke)
                drawRoundRect(color, Offset(s * 0.70f, s * 0.50f), Size(s * 0.18f, s * 0.30f), corner, style = stroke)
            }

            KagamiGlyph.SPEAKER -> {
                val cone = Path().apply {
                    moveTo(s * 0.14f, s * 0.38f)
                    lineTo(s * 0.30f, s * 0.38f)
                    lineTo(s * 0.52f, s * 0.20f)
                    lineTo(s * 0.52f, s * 0.80f)
                    lineTo(s * 0.30f, s * 0.62f)
                    lineTo(s * 0.14f, s * 0.62f)
                    close()
                }
                drawPath(cone, color, style = stroke)
                drawArc(color, -45f, 90f, false, Offset(s * 0.46f, s * 0.28f), Size(s * 0.34f, s * 0.44f), style = stroke)
            }

            KagamiGlyph.VOLUME -> {
                val cone = Path().apply {
                    moveTo(s * 0.12f, s * 0.38f)
                    lineTo(s * 0.28f, s * 0.38f)
                    lineTo(s * 0.48f, s * 0.20f)
                    lineTo(s * 0.48f, s * 0.80f)
                    lineTo(s * 0.28f, s * 0.62f)
                    lineTo(s * 0.12f, s * 0.62f)
                    close()
                }
                drawPath(cone, color, style = stroke)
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
                drawPath(cone, color, style = stroke)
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

/**
 * Full, balanced Apple Music / SF Symbols style heart contour.
 */
private fun plushHeartPath(s: Float): Path = Path().apply {
    moveTo(s * 0.50f, s * 0.86f)
    cubicTo(s * 0.47f, s * 0.84f, s * 0.10f, s * 0.60f, s * 0.10f, s * 0.35f)
    cubicTo(s * 0.10f, s * 0.20f, s * 0.22f, s * 0.12f, s * 0.34f, s * 0.15f)
    cubicTo(s * 0.42f, s * 0.17f, s * 0.47f, s * 0.23f, s * 0.50f, s * 0.29f)
    cubicTo(s * 0.53f, s * 0.23f, s * 0.58f, s * 0.17f, s * 0.66f, s * 0.15f)
    cubicTo(s * 0.78f, s * 0.12f, s * 0.90f, s * 0.20f, s * 0.90f, s * 0.35f)
    cubicTo(s * 0.90f, s * 0.60f, s * 0.53f, s * 0.84f, s * 0.50f, s * 0.86f)
    close()
}
