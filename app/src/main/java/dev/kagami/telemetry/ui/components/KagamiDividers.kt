package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import kotlin.math.floor

/** Structural 1dp chrome rule (bottom bar, footer). */
@Composable
fun KagamiHairline(
    modifier: Modifier = Modifier,
    color: Color = LocalKagamiColors.current.line.copy(alpha = 0.65f)
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color)
    )
}

/** Quiet 22% hairline between list rows — never heavy, never distracting. */
@Composable
fun KagamiListDivider(
    modifier: Modifier = Modifier,
    verticalPadding: Dp = KagamiSpace.xs
) {
    val colors = LocalKagamiColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = verticalPadding)
            .height(1.dp)
            .background(colors.line.copy(alpha = 0.28f))
    )
}

/**
 * Calm dashed section divider (`— — — —`) ported from ikna's Flat.kt.
 * Replaces dull solid horizontal lines between major sections.
 */
@Composable
fun KagamiDashedRule(
    modifier: Modifier = Modifier,
    verticalPadding: Dp = KagamiSpace.md,
    dashLength: Dp = 10.dp,
    gapLength: Dp = 8.dp
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val lineColor = colors.muted.copy(alpha = 0.28f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = verticalPadding)
            .height(1.dp)
            .drawWithCache {
                val strokePx = 1.dp.toPx()
                val dashPx = dashLength.toPx().coerceAtLeast(2f)
                val gapPx = gapLength.toPx().coerceAtLeast(2f)
                val step = dashPx + gapPx
                val count = floor(((size.width + gapPx) / step).toDouble()).toInt().coerceAtLeast(1)
                val totalW = count * dashPx + (count - 1) * gapPx
                val startX = ((size.width - totalW) / 2f).coerceAtLeast(0f)
                val cy = size.height / 2f
                val cap = if (rounded) StrokeCap.Round else StrokeCap.Butt

                onDrawBehind {
                    var x = startX
                    for (i in 0 until count) {
                        val endX = (x + dashPx).coerceAtMost(size.width)
                        if (endX > x) {
                            drawLine(
                                color = lineColor,
                                start = Offset(x, cy),
                                end = Offset(endX, cy),
                                strokeWidth = strokePx,
                                cap = cap
                            )
                        }
                        x += step
                    }
                }
            }
    )
}

enum class KagamiBracketDirection { DOWN, UP }

/**
 * Editorial bracket divider (`┌─── • • • ───┐` or `└─── • • • ───┘`) ported from ikna's Flat.kt.
 * Frames focal content blocks with fading corner legs instead of heavy boxed cards.
 */
@Composable
fun KagamiEditorialBracket(
    direction: KagamiBracketDirection = KagamiBracketDirection.DOWN,
    modifier: Modifier = Modifier,
    verticalPadding: Dp = KagamiSpace.xs,
    legHeight: Dp = 14.dp
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val outerDotColor = colors.muted.copy(alpha = 0.44f)
    val centreDotColor = colors.accent.copy(alpha = 0.78f)
    val lineColor = colors.muted.copy(alpha = 0.30f)
    val legDash1 = colors.muted.copy(alpha = 0.20f)
    val legDash2 = colors.muted.copy(alpha = 0.09f)
    val totalHeight = legHeight + 6.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = verticalPadding)
            .height(totalHeight)
            .drawWithCache {
                val strokePx = 1.dp.toPx()
                val cap = if (rounded) StrokeCap.Round else StrokeCap.Butt
                val join = if (rounded) StrokeJoin.Round else StrokeJoin.Miter
                val stroke = Stroke(width = strokePx, cap = cap, join = join)
                val sideDot = 3.dp.toPx()
                val centreDot = 4.2.dp.toPx()
                val pitch = 12.dp.toPx()
                val sideRadius = if (rounded) CornerRadius(sideDot / 2f) else CornerRadius.Zero
                val centreRadius = if (rounded) CornerRadius(centreDot / 2f) else CornerRadius.Zero

                val cx = size.width / 2f
                val down = direction == KagamiBracketDirection.DOWN
                val barY = if (down) 3.dp.toPx() else size.height - 3.dp.toPx()
                val sign = if (down) 1f else -1f

                val innerGap = pitch + sideDot / 2f + 14.dp.toPx()
                val edgeX = 1.dp.toPx()
                val leftInnerX = cx - innerGap
                val rightInnerX = cx + innerGap
                val rightEdgeX = size.width - edgeX
                val hasArms = leftInnerX > edgeX + 18.dp.toPx()

                val cornerR = if (rounded) {
                    7.dp.toPx().coerceAtMost((leftInnerX - edgeX) * 0.35f).coerceAtLeast(0f)
                } else {
                    0f
                }
                val solidLegEnd = (if (rounded) cornerR + 1.5.dp.toPx() else 4.dp.toPx())
                    .coerceAtMost(size.height * 0.45f)
                val dashLen = 3.dp.toPx()
                val dashGap = 2.8.dp.toPx()
                val dash1Start = solidLegEnd + dashGap
                val dash1End = (dash1Start + dashLen).coerceAtMost(size.height - 1.dp.toPx())
                val dash2Start = dash1End + dashGap
                val dash2End = (dash2Start + dashLen).coerceAtMost(size.height - 1.dp.toPx())

                val leftPath = if (hasArms) {
                    Path().apply {
                        moveTo(leftInnerX, barY)
                        if (cornerR > 0f) {
                            lineTo(edgeX + cornerR, barY)
                            quadraticTo(edgeX, barY, edgeX, barY + sign * cornerR)
                        } else {
                            lineTo(edgeX, barY)
                        }
                        lineTo(edgeX, barY + sign * solidLegEnd)
                    }
                } else null

                val rightPath = if (hasArms) {
                    Path().apply {
                        moveTo(rightInnerX, barY)
                        if (cornerR > 0f) {
                            lineTo(rightEdgeX - cornerR, barY)
                            quadraticTo(rightEdgeX, barY, rightEdgeX, barY + sign * cornerR)
                        } else {
                            lineTo(rightEdgeX, barY)
                        }
                        lineTo(rightEdgeX, barY + sign * solidLegEnd)
                    }
                } else null

                onDrawBehind {
                    if (leftPath != null && rightPath != null) {
                        drawPath(leftPath, color = lineColor, style = stroke)
                        drawPath(rightPath, color = lineColor, style = stroke)
                        if (dash1End > dash1Start) {
                            drawLine(legDash1, Offset(edgeX, barY + sign * dash1Start), Offset(edgeX, barY + sign * dash1End), strokePx, cap)
                            drawLine(legDash1, Offset(rightEdgeX, barY + sign * dash1Start), Offset(rightEdgeX, barY + sign * dash1End), strokePx, cap)
                        }
                        if (dash2End > dash2Start) {
                            drawLine(legDash2, Offset(edgeX, barY + sign * dash2Start), Offset(edgeX, barY + sign * dash2End), strokePx, cap)
                            drawLine(legDash2, Offset(rightEdgeX, barY + sign * dash2Start), Offset(rightEdgeX, barY + sign * dash2End), strokePx, cap)
                        }
                    }

                    // Three centred dots: muted · accent · muted
                    drawRoundRect(
                        color = outerDotColor,
                        topLeft = Offset(cx - pitch - sideDot / 2f, barY - sideDot / 2f),
                        size = Size(sideDot, sideDot),
                        cornerRadius = sideRadius
                    )
                    drawRoundRect(
                        color = centreDotColor,
                        topLeft = Offset(cx - centreDot / 2f, barY - centreDot / 2f),
                        size = Size(centreDot, centreDot),
                        cornerRadius = centreRadius
                    )
                    drawRoundRect(
                        color = outerDotColor,
                        topLeft = Offset(cx + pitch - sideDot / 2f, barY - sideDot / 2f),
                        size = Size(sideDot, sideDot),
                        cornerRadius = sideRadius
                    )
                }
            }
    )
}
