package dev.kagami.telemetry.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.collector.DeviceSnapshotMeta
import dev.kagami.telemetry.collector.HomePresenceSummary
import dev.kagami.telemetry.collector.PresenceState
import dev.kagami.telemetry.ui.theme.KagamiPaletteSpec
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCardShape
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import dev.kagami.telemetry.ui.theme.kagamiControlShape
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

@Composable
fun KagamiWell(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(kagamiCardShape())
            .background(colors.panel)
            .padding(KagamiSpace.lg),
        content = content
    )
}

@Composable
fun KagamiStatusDot(
    color: Color,
    modifier: Modifier = Modifier
) {
    val rounded = LocalKagamiRounded.current
    Box(
        modifier = modifier
            .size(7.dp)
            .clip(if (rounded) CircleShape else RoundedCornerShape(0.dp))
            .background(color)
    )
}

@Composable
fun KagamiPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalKagamiColors.current
    val shape = kagamiControlShape()
    val bg by animateColorAsState(
        targetValue = if (enabled) colors.ink else colors.panelRaised,
        animationSpec = tween(120),
        label = "primary-btn-bg"
    )
    val fg = if (enabled) colors.background else colors.muted

    Surface(
        modifier = modifier
            .height(46.dp)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
        color = bg,
        shape = shape
    ) {
        Box(
            modifier = Modifier.padding(horizontal = KagamiSpace.lg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = fg,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun KagamiSecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingGlyph: KagamiGlyph? = null
) {
    val colors = LocalKagamiColors.current
    val shape = kagamiControlShape()

    Surface(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
        color = colors.panel,
        shape = shape,
        border = BorderStroke(KagamiSpace.hair, colors.line.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingGlyph != null) {
                KagamiGlyphIcon(
                    glyph = leadingGlyph,
                    color = if (enabled) colors.ink else colors.muted,
                    size = 15.dp
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) colors.ink else colors.muted,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun KagamiTextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = LocalKagamiColors.current.muted
) {
    Box(
        modifier = modifier
            .height(KagamiSpace.touchTarget)
            .clip(kagamiControlShape())
            .clickable(onClick = onClick)
            .padding(horizontal = KagamiSpace.md),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun KagamiToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val trackShape = if (rounded) RoundedCornerShape(8.dp) else RoundedCornerShape(0.dp)
    val knobShape = if (rounded) RoundedCornerShape(5.dp) else RoundedCornerShape(0.dp)
    val trackBg by animateColorAsState(
        targetValue = if (checked) colors.accent else colors.panelRaised,
        animationSpec = tween(110),
        label = "toggle-bg"
    )
    val knobX by animateDpAsState(
        targetValue = if (checked) 20.dp else 3.dp,
        animationSpec = tween(110),
        label = "toggle-knob"
    )

    Box(
        modifier = modifier
            .size(width = 42.dp, height = 24.dp)
            .clip(trackShape)
            .background(trackBg)
            .border(1.dp, if (checked) colors.accent else colors.line.copy(alpha = 0.6f), trackShape)
            .clickable { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = knobX)
                .size(18.dp)
                .clip(knobShape)
                .background(if (checked) colors.background else colors.ink)
        )
    }
}

@Composable
fun <T> KagamiSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val outerShape = kagamiControlShape()
    val innerShape = kagamiCompactShape()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup()
            .clip(outerShape)
            .background(colors.panel)
            .border(1.dp, colors.line.copy(alpha = 0.45f), outerShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(innerShape)
                    .background(if (isSelected) colors.panelRaised else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(value) })
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    color = if (isSelected) colors.accent else colors.muted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Compact palette swatch matching Ikna's exact visual grammar (`IknaPaletteTiles`):
 * 58.dp tile with palette background, 14.dp 2x2 pixel color cluster (ink, accent, muted, ink@45%),
 * subtle 7.dp accent indicator dot when selected, and clean title below.
 */
@Composable
fun KagamiPaletteSwatch(
    spec: KagamiPaletteSpec,
    useGrey: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val preview = spec.colors(useGrey)
    val rounded = LocalKagamiRounded.current
    val shape = kagamiControlShape()
    val dotShape = if (rounded) CircleShape else RoundedCornerShape(0.dp)
    val borderColor = if (selected) preview.accent else preview.line.copy(alpha = if (spec.vivid) 0.65f else 0.50f)
    val borderWidth = if (selected) 1.5.dp else 1.dp

    Column(
        modifier = modifier
            .height(58.dp)
            .clip(shape)
            .background(preview.background)
            .border(borderWidth, borderColor, shape)
            .kagamiTactileClick(pressedScale = 0.95f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Canvas(modifier = Modifier.size(15.dp)) {
                val gapPx = 2.dp.toPx()
                val cell = (size.minDimension - gapPx) / 2f
                val cr = if (rounded && spec.vivid) androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()) else androidx.compose.ui.geometry.CornerRadius.Zero
                drawRoundRect(preview.ink, Offset(0f, 0f), Size(cell, cell), cr)
                drawRoundRect(preview.accent, Offset(cell + gapPx, 0f), Size(cell, cell), cr)
                drawRoundRect(preview.muted, Offset(0f, cell + gapPx), Size(cell, cell), cr)
                drawRoundRect(
                    if (spec.vivid) preview.ok else preview.ink.copy(alpha = 0.45f),
                    Offset(cell + gapPx, cell + gapPx),
                    Size(cell, cell),
                    cr
                )
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(dotShape)
                        .background(preview.accent)
                )
            }
        }
        Text(
            text = spec.nameRu,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = preview.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Compact icon-only device status row replacing verbose labels ("Батарея", "Сеть", "Аудио и звук").
 */
@Composable
fun DeviceStatusIconStrip(
    snap: DeviceSnapshotMeta,
    homePresence: HomePresenceSummary? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val recordingMode = LocalRecordingMode.current
    val isCharging = snap.chargeState != "none"
    val netGlyph = when (snap.networkType) {
        "wifi" -> KagamiGlyph.WIFI
        "cellular" -> KagamiGlyph.CELLULAR
        else -> KagamiGlyph.OFFLINE
    }
    val audioGlyph = when (snap.audioOutput) {
        "bluetooth", "wired", "usb" -> KagamiGlyph.HEADPHONES
        else -> KagamiGlyph.SPEAKER
    }
    val ringerGlyph = when (snap.ringerMode) {
        "silent" -> KagamiGlyph.SILENT
        "vibrate" -> KagamiGlyph.VIBRATE
        else -> KagamiGlyph.VOLUME
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.lg),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KagamiGlyphIcon(
                glyph = if (isCharging) KagamiGlyph.CHARGING else KagamiGlyph.BATTERY,
                color = colors.muted,
                accentColor = colors.accent,
                size = 15.dp,
                contentDescription = "Заряд батареи"
            )
            Text(
                text = "${snap.batteryPct}%",
                style = MaterialTheme.typography.labelMedium,
                color = if (isCharging) colors.accent else colors.muted
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KagamiGlyphIcon(
                glyph = netGlyph,
                color = if (snap.networkType == "offline") colors.faint else colors.muted,
                size = 15.dp,
                contentDescription = "Сеть"
            )
            if (snap.vpnActive) {
                Text(
                    text = "vpn",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.muted
                )
            }
        }

        KagamiGlyphIcon(
            glyph = audioGlyph,
            color = if (audioGlyph == KagamiGlyph.HEADPHONES) colors.ink else colors.muted,
            size = 15.dp,
            contentDescription = "Аудио"
        )

        KagamiGlyphIcon(
            glyph = ringerGlyph,
            color = colors.muted,
            size = 15.dp,
            contentDescription = "Режим звука"
        )

        if (homePresence != null && !recordingMode) {
            val isHome = homePresence.currentState == PresenceState.HOME
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                KagamiGlyphIcon(
                    glyph = if (isHome) KagamiGlyph.HOME else KagamiGlyph.OUTSIDE,
                    color = if (isHome) colors.muted else colors.accent,
                    accentColor = colors.accent,
                    size = 14.dp,
                    contentDescription = "Локация по Wi-Fi"
                )
                Text(
                    text = homePresence.compactLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isHome) colors.muted else colors.accent,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
fun KagamiSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    glyph: KagamiGlyph? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
        ) {
            if (glyph != null) {
                KagamiGlyphIcon(
                    glyph = glyph,
                    color = colors.muted,
                    accentColor = colors.accent,
                    size = 18.dp
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(KagamiSpace.sm))
            trailing()
        }
    }
}

@Composable
fun KagamiSettingsJumpRow(
    glyph: KagamiGlyph,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(kagamiControlShape())
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            KagamiGlyphIcon(
                glyph = glyph,
                color = colors.muted,
                accentColor = colors.accent,
                size = 18.dp
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.width(KagamiSpace.sm))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!value.isNullOrBlank()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = PlexMonoFamily,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
            }
            KagamiGlyphIcon(
                glyph = KagamiGlyph.CHEVRON_RIGHT,
                color = colors.muted,
                size = 15.dp
            )
        }
    }
}

@Composable
fun KagamiKeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = LocalKagamiColors.current.ink
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.muted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(KagamiSpace.md))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = valueColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

object TelemetryFormatters {
    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "0 мин"
        val totalMin = ms / 60_000L
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return when {
            hours > 0L && mins > 0L -> "${hours} ч ${mins} м"
            hours > 0L -> "${hours} ч"
            totalMin > 0L -> "${mins} мин"
            else -> "${(ms / 1000L).coerceAtLeast(1L)} с"
        }
    }

    fun formatStorageMb(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 0.1) {
            String.format(Locale.US, "%.2f МБ", mb)
        } else {
            val kb = bytes.toDouble() / 1024.0
            String.format(Locale.US, "%.1f КБ", kb)
        }
    }

    fun formatTimeHm(tsMs: Long): String {
        if (tsMs <= 0L) return "—"
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(tsMs))
    }

    fun formatTimeHms(tsMs: Long): String {
        if (tsMs <= 0L) return "—"
        return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(tsMs))
    }

    fun formatDateShort(tsMs: Long): String {
        if (tsMs <= 0L) return "—"
        return SimpleDateFormat("d MMM", Locale("ru")).format(Date(tsMs))
    }

    /**
     * Formats the database record period:
     * - <= 30 days: concise date range ("17 дек — 19 дек")
     * - > 30 days (> 1 month): shows total span in days ("45 дней", "31 день", "32 дня")
     */
    fun formatRecordSpan(
        firstTsMs: Long?,
        lastTsMs: Long?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        if (firstTsMs == null || lastTsMs == null || firstTsMs <= 0L || lastTsMs <= 0L) {
            return "пока пусто"
        }
        val start = minOf(firstTsMs, lastTsMs)
        val end = maxOf(firstTsMs, lastTsMs)
        val startDate = Instant.ofEpochMilli(start).atZone(zoneId).toLocalDate()
        val endDate = Instant.ofEpochMilli(end).atZone(zoneId).toLocalDate()
        val days = (ChronoUnit.DAYS.between(startDate, endDate).toInt() + 1).coerceAtLeast(1)
        return if (days > 30) {
            formatDaysRu(days)
        } else {
            "${formatDateShort(start)} — ${formatDateShort(end)}"
        }
    }

    fun formatDaysRu(days: Int): String {
        val mod100 = days % 100
        val mod10 = days % 10
        val word = when {
            mod100 in 11..14 -> "дней"
            mod10 == 1 -> "день"
            mod10 in 2..4 -> "дня"
            else -> "дней"
        }
        return "$days $word"
    }

    fun formatDateTimeShort(tsMs: Long): String {
        if (tsMs <= 0L) return "—"
        return SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(tsMs))
    }

    fun formatCount(n: Int): String {
        return String.format(Locale("ru"), "%,d", n).replace(',', ' ')
    }

    fun formatDurationCompact(ms: Long): String {
        if (ms <= 0L) return "0м"
        val totalMin = ms / 60_000L
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return when {
            hours > 0L && mins > 0L -> "${hours}ч ${mins}м"
            hours > 0L -> "${hours}ч"
            else -> "${mins.coerceAtLeast(1L)}м"
        }
    }

    fun formatDeltaDuration(deltaMs: Long): String? {
        val absMin = kotlin.math.abs(deltaMs) / 60_000L
        if (absMin < 5L) return "как обычно"
        val sign = if (deltaMs > 0L) "+" else "−"
        val hours = absMin / 60L
        val mins = absMin % 60L
        val body = when {
            hours > 0L && mins > 0L -> "${hours} ч ${mins} м"
            hours > 0L -> "${hours} ч"
            else -> "${mins} м"
        }
        return "$sign$body к ср."
    }

    fun formatDeltaSteps(deltaSteps: Int): String? {
        val abs = kotlin.math.abs(deltaSteps)
        if (abs < 200) return null
        val sign = if (deltaSteps > 0) "+" else "−"
        return "$sign${formatCount(abs)} к ср."
    }

    /**
     * Human-readable comparison against the user's multi-day average screen time.
     * For an unfinished "today", shows the usual daily reference unless already exceeded
     * (never shows a confusing "-5ч 8м" at 3 AM against a full 24h average).
     */
    fun formatBaselineHint(currentMs: Long, avgMs: Long, isToday: Boolean): String? {
        if (avgMs <= 0L) return null
        if (isToday) {
            val overMs = currentMs - avgMs
            return if (overMs >= 10L * 60_000L) {
                "+${formatDurationCompact(overMs)} выше обычного"
            } else {
                "обычно ${formatDurationCompact(avgMs)}"
            }
        }
        val deltaMs = currentMs - avgMs
        val absMin = kotlin.math.abs(deltaMs) / 60_000L
        if (absMin < 10L) return "как обычно"
        return if (deltaMs > 0L) {
            "+${formatDurationCompact(deltaMs)} к обычному"
        } else {
            "−${formatDurationCompact(-deltaMs)} от обычного"
        }
    }

    fun formatWakeupsRu(count: Int): String {
        val word = when {
            count % 100 in 11..14 -> "просыпаний"
            count % 10 == 1 -> "просыпание"
            count % 10 in 2..4 -> "просыпания"
            else -> "просыпаний"
        }
        return "$count $word"
    }

    fun formatEntriesRu(count: Int): String {
        val word = when {
            count % 100 in 11..14 -> "входов"
            count % 10 == 1 -> "вход"
            count % 10 in 2..4 -> "входа"
            else -> "входов"
        }
        return "$count $word"
    }
}
