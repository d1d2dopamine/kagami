package dev.kagami.telemetry.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.sync.DualScreenDaySplit
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCardShape
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import java.util.Locale

/**
 * Unified top header shared across all 4 Kagami tabs so title typography, baseline,
 * and spacing stay 100% consistent when switching screens.
 */
@Composable
fun KagamiScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (trailing != null) {
            Spacer(Modifier.size(KagamiSpace.sm))
            trailing()
        }
    }
}

/**
 * Subtle spring press feedback inspired by Lane & iOS tactile controls.
 */
fun Modifier.kagamiTactileClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.97f,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "kagami-press-scale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

/**
 * Animated plush favorite heart with spring pop on toggle.
 */
@Composable
fun AnimatedFavoriteHeart(
    liked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    locked: Boolean = false
) {
    val colors = LocalKagamiColors.current
    val scale by animateFloatAsState(
        targetValue = if (liked) 1.08f else 0.94f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "fav-heart-pop"
    )
    val interactive = !(liked && locked)
    Box(
        modifier = modifier
            .size((size + 12.dp).coerceAtLeast(28.dp))
            .clip(kagamiCompactShape())
            .then(
                if (interactive) Modifier.kagamiTactileClick(pressedScale = 0.84f, onClick = onClick)
                else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        KagamiGlyphIcon(
            glyph = if (liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
            color = if (liked) colors.ink else colors.muted,
            size = size,
            modifier = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
            contentDescription = when {
                liked && locked -> "Зафиксировано в любимых"
                liked -> "Убрать из любимых"
                else -> "Добавить в любимые"
            }
        )
    }
}

@Composable
fun KagamiAuraHeaderBackdrop(
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val topAlpha = if (colors.monochrome) 0.04f else 0.135f
    val midAlpha = if (colors.monochrome) 0.01f else 0.03f
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(if (colors.monochrome) 120.dp else 164.dp)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.accent.copy(alpha = topAlpha),
                        colors.accent.copy(alpha = midAlpha),
                        Color.Transparent
                    )
                )
            )
    )
}

@Composable
fun KagamiMirrorCard(
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalKagamiColors.current
    val shape = kagamiCardShape()
    val borderBrush = Brush.verticalGradient(
        colors = listOf(
            when {
                !colors.monochrome && emphasized -> colors.accent.copy(alpha = 0.24f)
                emphasized -> colors.ink.copy(alpha = 0.14f)
                else -> colors.ink.copy(alpha = 0.09f)
            },
            colors.line.copy(alpha = 0.20f),
            Color.Transparent
        )
    )
    val bgColor = if (emphasized) colors.panelRaised else colors.panel

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor)
            .border(0.8.dp, borderBrush, shape)
            .padding(KagamiSpace.lg),
        content = content
    )
}

@Composable
fun KagamiPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingGlyph: KagamiGlyph? = null
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val shape = if (rounded) RoundedCornerShape(percent = 50) else RoundedCornerShape(0.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(if (selected) colors.ink else colors.panel)
            .border(
                width = 0.75.dp,
                color = if (selected) colors.ink else colors.line.copy(alpha = 0.50f),
                shape = shape
            )
            .kagamiTactileClick(pressedScale = 0.94f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (leadingGlyph != null) {
            KagamiGlyphIcon(
                glyph = leadingGlyph,
                color = if (selected) colors.background else colors.muted,
                accentColor = if (selected) colors.background else colors.accent,
                size = 13.dp
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) colors.background else colors.muted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Clean 3-segment bar separating Phone-only, PC-only, and Simultaneous dual-screen time.
 * Displayed on Today whenever `hitaru` LAN sync has delivered PC intervals for the selected day.
 */
@Composable
fun DualScreenSplitCard(
    split: DualScreenDaySplit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val total = split.unionTotalMs.coerceAtLeast(1L)
    val phoneFrac = (split.phoneOnlyMs.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val overlapFrac = (split.overlapMs.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val pcFrac = (split.pcOnlyMs.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val dotShape = if (rounded) CircleShape else RoundedCornerShape(0.dp)

    KagamiMirrorCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "пк и телефон",
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = TelemetryFormatters.formatDurationCompact(split.unionTotalMs),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = PlexMonoFamily,
                    fontFeatureSettings = "tnum"
                ),
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )
        }

        Spacer(Modifier.height(KagamiSpace.sm))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(kagamiCompactShape())
                .background(colors.line.copy(alpha = 0.35f)),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (pcFrac > 0.01f) {
                Box(
                    modifier = Modifier
                        .weight(pcFrac)
                        .height(6.dp)
                        .background(colors.ink.copy(alpha = 0.78f))
                )
            }
            if (overlapFrac > 0.01f) {
                Box(
                    modifier = Modifier
                        .weight(overlapFrac)
                        .height(6.dp)
                        .background(colors.accent)
                )
            }
            if (phoneFrac > 0.01f) {
                Box(
                    modifier = Modifier
                        .weight(phoneFrac)
                        .height(6.dp)
                        .background(colors.muted.copy(alpha = 0.72f))
                )
            }
        }

        Spacer(Modifier.height(KagamiSpace.sm))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SplitLegendItem(
                dotColor = colors.ink.copy(alpha = 0.78f),
                dotShape = dotShape,
                label = "пк",
                value = TelemetryFormatters.formatDurationCompact(split.pcOnlyMs)
            )
            SplitLegendItem(
                dotColor = colors.accent,
                dotShape = dotShape,
                label = "вместе",
                value = TelemetryFormatters.formatDurationCompact(split.overlapMs)
            )
            SplitLegendItem(
                dotColor = colors.muted.copy(alpha = 0.72f),
                dotShape = dotShape,
                label = "телефон",
                value = TelemetryFormatters.formatDurationCompact(split.phoneOnlyMs)
            )
        }

        if (split.pcTopApps.isNotEmpty()) {
            var expanded by remember(split.pcTotalMs, split.pcTopApps.size) { mutableStateOf(false) }
            Spacer(Modifier.height(KagamiSpace.sm))
            KagamiHairline()
            Spacer(Modifier.height(KagamiSpace.xs))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(kagamiCompactShape())
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val preview = split.pcTopApps.take(2).joinToString(", ") {
                    "${it.name.lowercase(Locale.getDefault())} ${TelemetryFormatters.formatDurationCompact(it.ms)}"
                }
                Text(
                    text = if (expanded) "приложения пк (${split.pcTopApps.size})" else "пк: $preview",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = PlexMonoFamily,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                KagamiGlyphIcon(
                    glyph = if (expanded) KagamiGlyph.CHEVRON_DOWN else KagamiGlyph.CHEVRON_RIGHT,
                    color = colors.accent,
                    size = 13.dp
                )
            }
            AnimatedVisibility(visible = expanded) {
                val maxPcMs = split.pcTopApps.maxOfOrNull { it.ms }?.coerceAtLeast(1L) ?: 1L
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = KagamiSpace.xs),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    split.pcTopApps.take(6).forEachIndexed { idx, app ->
                        val frac = (app.ms.toFloat() / maxPcMs.toFloat()).coerceIn(0.05f, 1f)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = app.name.lowercase(Locale.getDefault()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.ink,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = TelemetryFormatters.formatDurationCompact(app.ms),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = PlexMonoFamily,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = if (idx == 0) colors.accent else colors.muted,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .clip(kagamiCompactShape())
                                    .background(colors.line.copy(alpha = 0.30f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(frac)
                                        .height(2.dp)
                                        .clip(kagamiCompactShape())
                                        .background(if (idx == 0) colors.ink.copy(alpha = 0.78f) else colors.muted.copy(alpha = 0.55f))
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitLegendItem(
    dotColor: Color,
    dotShape: androidx.compose.ui.graphics.Shape,
    label: String,
    value: String
) {
    val colors = LocalKagamiColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(dotShape)
                .background(dotColor)
        )
        Text(
            text = "$label $value",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.muted,
            maxLines = 1,
            softWrap = false
        )
    }
}
