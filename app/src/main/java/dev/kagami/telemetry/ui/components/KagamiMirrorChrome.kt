package dev.kagami.telemetry.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.sync.DualScreenDaySplit
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCardShape
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import java.time.LocalTime
import java.util.Locale

/**
 * Kagami's own visual identity primitives (independent from ikna's dashed-bracket grammar):
 * - Subtle top atmospheric aura derived from the active palette's accent color.
 * - Mirror-edge cards with a delicate top specular hairline and quiet matte depth.
 * - Tactile pill filters inspired by Lane without social/promotional clutter.
 */

fun timeOfDayGreeting(hour: Int = LocalTime.now().hour): String = when (hour) {
    in 0..4 -> "доброй ночи"
    in 5..11 -> "доброе утро"
    in 12..17 -> "добрый день"
    else -> "добрый вечер"
}

@Composable
fun KagamiAuraHeaderBackdrop(
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(210.dp)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.accent.copy(alpha = 0.14f),
                        colors.accent.copy(alpha = 0.04f),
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
            if (emphasized) colors.accent.copy(alpha = 0.34f) else colors.ink.copy(alpha = 0.12f),
            colors.line.copy(alpha = 0.24f),
            Color.Transparent
        )
    )
    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            if (emphasized) colors.panelRaised else colors.panel,
            colors.panel.copy(alpha = 0.88f)
        )
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgBrush)
            .border(0.85.dp, borderBrush, shape)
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
                color = if (selected) colors.ink else colors.line.copy(alpha = 0.55f),
                shape = shape
            )
            .clickable(onClick = onClick)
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KagamiGlyphIcon(
                    glyph = KagamiGlyph.SYNC_LAN,
                    color = colors.muted,
                    accentColor = colors.accent,
                    size = 15.dp
                )
                Text(
                    text = "экран · пк и телефон",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false
                )
            }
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

        // 3-segment proportional bar: PC-only (ink) | Simultaneous (accent) | Phone-only (muted)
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
                label = "тел.",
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
                val preview = split.pcTopApps.take(2).joinToString(" · ") {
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
