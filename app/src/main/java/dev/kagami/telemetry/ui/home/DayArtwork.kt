package dev.kagami.telemetry.ui.home

import android.app.TimePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kagami.telemetry.R
import dev.kagami.telemetry.data.prefs.KagamiSettings
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatDuration
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatTimeHm
import dev.kagami.telemetry.ui.theme.*
import java.time.*
import kotlin.math.*
import kotlinx.coroutines.delay

// Both feeds reserve horizontal space for text. Let artwork reach their actual edges.
internal fun Modifier.artworkWidth() = layout { measurable, constraints ->
    val edge = if (constraints.hasBoundedWidth) KagamiSpace.edge.roundToPx() else 0
    val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + 2 * edge))
    layout(placeable.width - 2 * edge, placeable.height) { placeable.placeRelative(-edge, 0) }
}

internal val scenes =
    listOf(
        Triple("shrine", "Озеро", R.drawable.kagami_shrine),
        Triple("city", "Дождь", R.drawable.kagami_city),
        Triple("snow", "Снег", R.drawable.kagami_snow),
        Triple("stars", "Звёзды", R.drawable.kagami_stars),
        Triple("ocean", "Океан", R.drawable.kagami_ocean),
        Triple("forest", "Светлячки", R.drawable.kagami_forest),
        Triple("waves", "Волны", R.drawable.kagami_waves),
    )

private fun sceneRes(key: String) =
    if (key == "daily")
        scenes[Math.floorMod(LocalDate.now().toEpochDay(), scenes.size.toLong()).toInt()].third
    else scenes.firstOrNull { it.first == key }?.third ?: scenes.first().third

@Composable
internal fun FocusOptions(settings: KagamiSettings, choose: (String) -> Unit) {
    val c = LocalKagamiColors.current
    Text("Акцент на главной", color = c.muted, style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("sleep" to "Сон", "pulse" to "Пульс", "music" to "Музыка").forEach { (key, title) ->
            val selected = key == settings.homeFocus
            Column(
                Modifier.weight(1f).clickable { choose(key) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val shape = kagamiCompactShape()
                Box(
                    Modifier.fillMaxWidth()
                        .aspectRatio(1.13f)
                        .clip(shape)
                        .background(c.panel)
                        .then(if (selected) Modifier.border(1.dp, c.accent, shape) else Modifier)
                ) {
                    if (key == "pulse")
                        Canvas(Modifier.fillMaxSize()) {
                            listOf(Color(0xff83ecda), Color(0xffb3a1ff), Color(0xffffb288))
                                .forEachIndexed { j, tint ->
                                    repeat(84) { i ->
                                        val x = size.width * i / 84
                                        val y = size.height * (j + 1) / 4
                                        val h =
                                            size.height *
                                                (.012f +
                                                    .078f *
                                                        abs(sin(i * .12f + j) * cos(i * .22f - j)))
                                        drawLine(
                                            tint,
                                            Offset(x, y - h),
                                            Offset(x, y + h),
                                            size.width / 80,
                                        )
                                    }
                                }
                        }
                    else
                        Image(
                            painterResource(
                                if (key == "sleep") sceneRes(settings.sleepScene)
                                else R.drawable.kagami_vinyl
                            ),
                            null,
                            Modifier.fillMaxSize(),
                            alignment = Alignment.CenterEnd,
                            contentScale = ContentScale.Crop,
                        )
                    if (selected)
                        Box(
                            Modifier.align(Alignment.BottomEnd)
                                .padding(6.dp)
                                .background(c.accent, androidx.compose.foundation.shape.CircleShape)
                                .padding(3.dp)
                        ) {
                            KagamiGlyphIcon(KagamiGlyph.CHECK, c.background, size = 16.dp)
                        }
                }
                Text(
                    title,
                    Modifier.padding(vertical = 7.dp),
                    color = if (selected) c.accent else c.ink,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
internal fun SceneOptions(
    settings: KagamiSettings,
    choose: (String) -> Unit,
    motion: (Boolean) -> Unit,
) {
    val c = LocalKagamiColors.current
    Text("Фон сна", color = c.ink, style = MaterialTheme.typography.titleMedium)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        (listOf(Triple("daily", "Каждый день", sceneRes("daily"))) + scenes).forEach {
            (key, title, res) ->
            item(key = key) {
                Column(Modifier.width(116.dp).clickable { choose(key) }) {
                    Image(
                        painterResource(res),
                        null,
                        Modifier.fillMaxWidth().height(78.dp).clip(kagamiCompactShape()),
                        contentScale = ContentScale.Crop,
                    )
                    Text(
                        (if (key == settings.sleepScene) "✓ " else "") + title,
                        color = if (key == settings.sleepScene) c.accent else c.ink,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Движение пейзажа", Modifier.weight(1f), color = c.ink)
        Switch(checked = settings.sceneMotion, onCheckedChange = motion)
    }
}

@Composable
private fun Sparkles() {
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos {}
            time.floatValue =
                (android.os.SystemClock.elapsedRealtime() % 60000L) / 60000f * 2f * PI.toFloat()
            delay(65)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val t = time.floatValue
        repeat(24) { i ->
            val alpha = .42f + .38f * sin(t * 9 + i * 5)
            val x = size.width * (.51f + (i * 29 % 46) * .01f + sin(t * 3 + i) * .012f)
            val y = size.height * (.14f + (i * 17 % 61) * .01f + cos(t * 6 + i) * .035f)
            drawCircle(
                Color(0xffffe0b0).copy(alpha = alpha),
                (.6f + i % 3 * .42f).dp.toPx(),
                Offset(x, y),
            )
        }
    }
}

@Composable
internal fun SleepArtwork(
    day: PersonalDay,
    settings: KagamiSettings,
    today: Boolean,
    active: Boolean,
    inspect: () -> Unit,
) {
    val c = LocalKagamiColors.current
    val sleep = day.sleep
    var fraction by remember(sleep) { mutableStateOf<Float?>(null) }
    val progress = fraction
    val time =
        if (sleep != null && progress != null) ((sleep.end - sleep.start) * progress).toLong()
        else null
    Box(
        Modifier.artworkWidth()
            .fillMaxWidth()
            .heightIn(min = 205.dp)
            .clickable(onClick = inspect)
            .pointerInput(sleep) {
                if (sleep != null)
                    detectHorizontalDragGestures(
                        onDragEnd = { fraction = null },
                        onDragCancel = { fraction = null },
                    ) { change, _ ->
                        fraction = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
            }
    ) {
        Image(
            painterResource(sceneRes(settings.sleepScene)),
            null,
            Modifier.matchParentSize().graphicsLayer {
                scaleX = 1.04f
                translationX = ((progress ?: .5f) - .5f) * size.width * .035f
            },
            contentScale = ContentScale.FillBounds,
        )
        Box(
            Modifier.matchParentSize()
                .background(
                    Brush.horizontalGradient(listOf(Color.Black.copy(.51f), Color.Transparent))
                )
                .background(
                    Brush.verticalGradient(
                        0f to c.background,
                        .18f to Color.Transparent,
                        .7f to Color.Transparent,
                        1f to c.background,
                    )
                )
        )
        if (settings.sceneMotion && active) Sparkles()
        Column(Modifier.padding(horizontal = KagamiSpace.edge, vertical = 14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                KagamiGlyphIcon(KagamiGlyph.MOON, Color(0xffffacaf))
                Text(
                    if (today) "Последний сон" else "Сон за день",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
                KagamiGlyphIcon(KagamiGlyph.CHEVRON_RIGHT, Color.White, size = 16.dp)
            }
            Spacer(Modifier.height(9.dp))
            Text(
                if (sleep == null) "Нет данных" else formatDuration(sleep.asleep),
                style = MaterialTheme.typography.displaySmall,
                fontSize = if (sleep == null) 28.sp else 39.sp,
                color = Color.White,
            )
            Text(
                if (sleep == null) if (today) "Указать время" else "Сон не определён"
                else formatTimeHm(sleep.start) + " – " + formatTimeHm(sleep.end),
                color = Color.White,
            )
            Text(
                sleep?.source.orEmpty(),
                color = Color(0xffded8e5),
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(26.dp))
            if (sleep != null && time != null) {
                Text(
                    formatTimeHm(sleep.start + time) + "  ·  прошло " + formatDuration(time),
                    color = Color.White,
                )
                Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(.35f))) {
                    Box(Modifier.fillMaxWidth(progress ?: 0f).height(3.dp).background(c.accent))
                }
            } else
                Text(
                    if (today && sleep != null)
                        "С пробуждения · " + formatDuration(day.to - sleep.end)
                    else "За календарный день",
                    color = c.ink,
                    style = MaterialTheme.typography.bodyMedium,
                )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepEditor(
    day: PersonalDay,
    today: Boolean,
    save: (Long, Long) -> Unit,
    close: () -> Unit,
) {
    val c = LocalKagamiColors.current
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val now = LocalDateTime.now()
    val sleep = day.sleep
    var end by remember {
        mutableStateOf(
            sleep?.let { Instant.ofEpochMilli(it.end).atZone(zone).toLocalTime() }
                ?: now.toLocalTime()
        )
    }
    var start by remember {
        mutableStateOf(
            sleep?.let { Instant.ofEpochMilli(it.start).atZone(zone).toLocalTime() }
                ?: end.minusHours(8)
        )
    }
    ModalBottomSheet(onDismissRequest = close, containerColor = c.panel) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Сон", color = c.ink, style = MaterialTheme.typography.titleLarge)
            Text(
                when (sleep?.source) {
                    "Vespian" -> "Время сна из Vespian учитывает перерывы."
                    "Вручную" -> "Время задано вручную."
                    else ->
                        "Оценка по паузам в использовании телефона может отличаться от реального сна."
                },
                color = c.muted,
            )
            if (today) {
                val todayEnd = now.toLocalDate().atTime(end.withSecond(0).withNano(0))
                val wake = if (todayEnd > now) todayEnd.minusDays(1) else todayEnd
                val bed =
                    wake.toLocalDate().atTime(start.withSecond(0).withNano(0)).let {
                        if (it > wake) it.minusDays(1) else it
                    }
                listOf("Засыпание" to bed, "Подъём" to wake).forEachIndexed { i, (label, t) ->
                    KagamiSecondaryButton(
                        label +
                            "  ·  " +
                            t.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM   HH:mm")),
                        {
                            TimePickerDialog(
                                    context,
                                    { _, h, m ->
                                        if (i == 0) start = LocalTime.of(h, m)
                                        else end = LocalTime.of(h, m)
                                    },
                                    t.hour,
                                    t.minute,
                                    true,
                                )
                                .show()
                        },
                        Modifier.fillMaxWidth(),
                    )
                }
                val a = bed.atZone(zone).toInstant().toEpochMilli()
                val b = wake.atZone(zone).toInstant().toEpochMilli()
                Text(
                    "После подъёма начинается новый день. Полночь его не прерывает.",
                    color = c.muted,
                )
                KagamiPrimaryButton(
                    "Применить · " + formatDuration(b - a),
                    {
                        save(a, b)
                        close()
                    },
                    enabled = b > a,
                )
                KagamiTextAction(
                    "Определять автоматически",
                    {
                        save(0, 0)
                        close()
                    },
                    color = c.accent,
                )
            }
        }
    }
}
