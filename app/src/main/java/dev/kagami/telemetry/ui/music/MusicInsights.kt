package dev.kagami.telemetry.ui.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.music.SOURCE_ALL
import dev.kagami.telemetry.data.music.SOURCE_NO_VIDEO
import dev.kagami.telemetry.data.music.SOURCE_VIDEO
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded

@Composable
internal fun PlayerPicker(
    players: Map<String, String>,
    source: String,
    isVideo: Boolean,
    select: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val defaultKey = if (isVideo) SOURCE_VIDEO else SOURCE_NO_VIDEO
    val defaultLabel = if (isVideo) "Все источники" else "Все плееры"
    val choices = remember(players, isVideo) {
        linkedMapOf(defaultKey to defaultLabel) + players
    }
    var expanded by remember { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.CenterEnd) {
        Row(
            Modifier.heightIn(min = 44.dp).clickable { expanded = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.xs)
        ) {
            val isDefault = source == defaultKey || source == SOURCE_ALL
            val tint = if (isDefault) colors.muted else colors.accent
            Text(
                choices[source] ?: defaultLabel,
                style = MaterialTheme.typography.bodySmall,
                color = tint,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            KagamiGlyphIcon(KagamiGlyph.CHEVRON_DOWN, tint, size = 14.dp)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
            containerColor = colors.panelRaised, modifier = Modifier.heightIn(max = 360.dp)) {
            choices.forEach { (id, name) ->
                DropdownMenuItem(
                    text = {
                        Text(name, style = MaterialTheme.typography.bodyMedium,
                            color = if (source == id) colors.accent else colors.ink)
                    },
                    onClick = { expanded = false; select(id) }
                )
            }
        }
    }
}

@Composable
internal fun MusicHours(
    hours: List<Long>,
    peakLabel: String = "пик прослушиваний"
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val type = MaterialTheme.typography
    val peak = hours.indices.maxByOrNull { hours[it] } ?: return
    if (hours[peak] <= 0L) return
    var inspected by remember { mutableIntStateOf(-1) }
    val index = if (inspected in 0..23) inspected else peak
    fun label(hour: Int) = hour.toString().padStart(2, '0') + ":00"
    val description = hours.indices.filter { hours[it] > 0 }.joinToString(", ") {
        label(it) + " — " + duration(hours[it])
    }
    Spacer(Modifier.height(KagamiSpace.md))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (inspected < 0) peakLabel else "за этот час",
            Modifier.weight(1f),
            color = colors.muted,
            style = type.bodySmall,
            maxLines = 1,
            softWrap = false
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                label(index),
                color = colors.muted,
                style = type.labelMedium.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false
            )
            Text(
                duration(hours[index]),
                color = colors.ink,
                style = type.labelLarge.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false
            )
        }
    }
    Canvas(
        Modifier.fillMaxWidth().padding(top = KagamiSpace.sm).height(56.dp)
            .semantics { contentDescription = description }
            .pointerInput(hours) {
                detectTapGestures { point ->
                    val hour = (point.x * 24 / size.width).toInt().coerceIn(0, 23)
                    inspected = if (inspected == hour) -1 else hour
                }
            }
    ) {
        val step = size.width / 24f
        val width = step * 0.62f
        val radius = if (rounded) CornerRadius(2.dp.toPx()) else CornerRadius.Zero
        hours.forEachIndexed { h, value ->
            val fraction = value.toFloat() / hours[peak]
            val bar = (size.height * fraction).coerceAtLeast(if (value == 0L) 1.dp.toPx() else 3.dp.toPx())
            drawRoundRect(
                color = when {
                    h == index -> colors.ink
                    value == 0L -> colors.line
                    else -> colors.accent
                },
                topLeft = Offset(h * step + (step - width) / 2, size.height - bar),
                size = Size(width, bar), cornerRadius = radius
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = KagamiSpace.xs), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("00", "06", "12", "18", "24").forEach {
            Text(it, color = colors.muted, style = type.labelMedium)
        }
    }
}
