package dev.kagami.telemetry.ui.onboarding

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.collector.MediaSessionLiveState
import dev.kagami.telemetry.diagnostics.OemDeviceProfile
import dev.kagami.telemetry.diagnostics.PermissionAudit
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiHairline
import dev.kagami.telemetry.ui.components.KagamiPrimaryButton
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.KagamiStatusDot
import dev.kagami.telemetry.ui.components.KagamiTextAction
import dev.kagami.telemetry.ui.components.KagamiWell
import dev.kagami.telemetry.ui.components.MediaSessionDiagnosticsCard
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily

private const val ADB_GRANT_CMD =
    "adb shell appops set dev.kagami.telemetry GET_USAGE_STATS allow"

@Composable
fun OnboardingScreen(
    profile: OemDeviceProfile,
    permissions: PermissionAudit?,
    mediaLiveState: MediaSessionLiveState,
    onOpenUsageSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
    onRequestActivityRecognition: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onEnableMediaTracking: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    var step by rememberSaveable { mutableIntStateOf(0) }

    val usageGranted = permissions?.usageStatsGranted == true
    val batteryOk = permissions?.batteryOptimizationIgnored == true
    val stepsGranted = permissions?.activityRecognitionGranted == true
    val hasStepHardware = permissions?.stepCounterHardwarePresent != false
    val notifGranted = permissions?.notificationAccessGranted == true

    // Automatically advance from Step 1 as soon as the user returns with Usage Access granted.
    LaunchedEffect(usageGranted) {
        if (step == 0 && usageGranted) {
            step = 1
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = KagamiSpace.edge)
    ) {
        Spacer(Modifier.height(KagamiSpace.lg))

        // Quiet header with brand mark and 3-step hairline progress
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
            ) {
                KagamiGlyphIcon(
                    glyph = KagamiGlyph.MIRROR,
                    color = colors.ink,
                    accentColor = colors.accent,
                    size = 20.dp
                )
                Text(
                    text = "kagami",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.ink
                )
            }
            Text(
                text = "Шаг ${step + 1} из 4",
                style = MaterialTheme.typography.labelMedium,
                color = colors.muted
            )
        }

        Spacer(Modifier.height(KagamiSpace.md))
        StepProgressBar(currentStep = step, totalSteps = 4)
        Spacer(Modifier.height(KagamiSpace.xl))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.lg)
        ) {
            when (step) {
                0 -> UsagePermissionStep(
                    usageGranted = usageGranted,
                    apiLevel = profile.apiLevel,
                    onOpenUsageSettings = onOpenUsageSettings,
                    onOpenAppDetails = onOpenAppDetails
                )
                1 -> BackgroundStep(
                    profile = profile,
                    batteryOk = batteryOk,
                    onRequestBatteryUnrestricted = onRequestBatteryUnrestricted,
                    onOpenAppDetails = onOpenAppDetails
                )
                2 -> StepCounterStep(
                    stepsGranted = stepsGranted,
                    hasStepHardware = hasStepHardware,
                    onRequestActivityRecognition = onRequestActivityRecognition
                )
                else -> MediaTrackingStep(
                    accessGranted = notifGranted,
                    apiLevel = profile.apiLevel,
                    liveState = mediaLiveState,
                    onOpenNotificationSettings = {
                        onEnableMediaTracking()
                        onOpenNotificationSettings()
                    },
                    onOpenAppDetails = onOpenAppDetails
                )
            }
            Spacer(Modifier.height(KagamiSpace.lg))
        }

        KagamiHairline()
        Spacer(Modifier.height(KagamiSpace.md))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = KagamiSpace.lg),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (step) {
                0 -> {
                    KagamiTextAction(
                        label = "Настроить позже",
                        onClick = onFinish
                    )
                    KagamiPrimaryButton(
                        label = if (usageGranted) "Дальше" else "Открыть статистику",
                        onClick = {
                            if (usageGranted) step = 1 else onOpenUsageSettings()
                        }
                    )
                }
                1 -> {
                    KagamiTextAction(
                        label = "Пропустить",
                        onClick = { step = 2 }
                    )
                    KagamiPrimaryButton(
                        label = "Дальше",
                        onClick = { step = 2 }
                    )
                }
                2 -> {
                    KagamiTextAction(
                        label = "Назад",
                        onClick = { step = 1 }
                    )
                    KagamiPrimaryButton(
                        label = "Дальше",
                        onClick = { step = 3 }
                    )
                }
                else -> {
                    KagamiTextAction(
                        label = "Назад",
                        onClick = { step = 2 }
                    )
                    KagamiPrimaryButton(
                        label = "Открыть kagami",
                        onClick = {
                            if (notifGranted) onEnableMediaTracking()
                            onFinish()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StepProgressBar(currentStep: Int, totalSteps: Int) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
        repeat(totalSteps) { index ->
            val color = when {
                index < currentStep -> colors.ok
                index == currentStep -> colors.accent
                else -> colors.line
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(color)
            )
        }
    }
}

@Composable
private fun UsagePermissionStep(
    usageGranted: Boolean,
    apiLevel: Int,
    onOpenUsageSettings: () -> Unit,
    onOpenAppDetails: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val context = LocalContext.current
    var showAdbHelp by remember { mutableStateOf(false) }
    var copiedAdb by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
        Text(
            text = "Доступ к активности экрана",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.ink
        )
        Text(
            text = "kagami читает готовый журнал экрана и приложений прямо на телефоне. У приложения нет доступа в интернет — данные никуда не отправляются.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.muted
        )
    }

    if (usageGranted) {
        KagamiWell {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
            ) {
                KagamiStatusDot(colors.ok)
                Text(
                    text = "Доступ выдан — можно переходить дальше",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ok
                )
            }
        }
    } else {
        KagamiPrimaryButton(
            label = "1. Открыть статистику использования",
            onClick = onOpenUsageSettings,
            modifier = Modifier.fillMaxWidth()
        )
    }

    if (apiLevel >= 33 && !usageGranted) {
        KagamiWell {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
            ) {
                KagamiGlyphIcon(
                    glyph = KagamiGlyph.MORE_VERT,
                    color = colors.accent,
                    size = 18.dp
                )
                Text(
                    text = "Android показал «Доступ запрещён»?",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink
                )
            }
            Spacer(Modifier.height(KagamiSpace.sm))
            Text(
                text = "Для приложений вне магазина Android 13–16 сначала блокирует тумблер, а ссылка в окне часто не открывается. Снимите блокировку в 3 шага:",
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted
            )
            Spacer(Modifier.height(KagamiSpace.md))
            NumberedRescueLine("1", "Один раз нажмите на kagami в «Статистике» (чтобы появилось окно «Доступ запрещён»).")
            Spacer(Modifier.height(KagamiSpace.sm))
            NumberedRescueLine("2", "Нажмите кнопку ниже — откроется «О приложении».")
            Spacer(Modifier.height(KagamiSpace.sm))
            NumberedRescueLine("3", "Нажмите ⋮ в правом верхнем углу → «Разрешить ограниченные настройки», затем вернитесь и включите тумблер.")

            Spacer(Modifier.height(KagamiSpace.lg))
            KagamiSecondaryButton(
                label = "2. Открыть «О приложении»",
                onClick = onOpenAppDetails,
                leadingGlyph = KagamiGlyph.MORE_VERT,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Optional ADB shortcut collapsed cleanly so casual users aren't distracted
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showAdbHelp = !showAdbHelp }
                    .padding(vertical = KagamiSpace.sm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Если рядом ПК — разрешить за 1 секунду через ADB",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                KagamiGlyphIcon(
                    glyph = if (showAdbHelp) KagamiGlyph.CHEVRON_DOWN else KagamiGlyph.CHEVRON_RIGHT,
                    color = colors.muted,
                    size = 16.dp
                )
            }
            AnimatedVisibility(visible = showAdbHelp) {
                KagamiWell {
                    Text(
                        text = ADB_GRANT_CMD,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = PlexMonoFamily),
                        color = colors.ink
                    )
                    Spacer(Modifier.height(KagamiSpace.md))
                    KagamiSecondaryButton(
                        label = if (copiedAdb) "Команда скопирована" else "Скопировать команду",
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("kagami adb", ADB_GRANT_CMD))
                            copiedAdb = true
                        },
                        leadingGlyph = if (copiedAdb) KagamiGlyph.CHECK else KagamiGlyph.COPY,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun NumberedRescueLine(number: String, text: String) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = "$number.",
            style = MaterialTheme.typography.labelLarge,
            color = colors.accent
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.ink
        )
    }
}

@Composable
private fun BackgroundStep(
    profile: OemDeviceProfile,
    batteryOk: Boolean,
    onRequestBatteryUnrestricted: () -> Unit,
    onOpenAppDetails: () -> Unit
) {
    val colors = LocalKagamiColors.current

    Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
        Text(
            text = "Чтобы не засыпать в фоне",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.ink
        )
        Text(
            text = "kagami не держит постоянный сервис и почти не тратит батарею, но оболочка телефона может замораживать даже короткие запуски.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.muted
        )
    }

    if (batteryOk) {
        KagamiWell {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
            ) {
                KagamiStatusDot(colors.ok)
                Text(
                    text = "Ограничения батареи сняты",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ok
                )
            }
        }
    } else {
        KagamiPrimaryButton(
            label = "Убрать ограничения батареи",
            onClick = onRequestBatteryUnrestricted,
            modifier = Modifier.fillMaxWidth()
        )
    }

    val oemTips = profile.checklist.filter { !it.title.contains("Ограниченные настройки") }.take(2)
    if (oemTips.isNotEmpty()) {
        KagamiWell {
            Text(
                text = "Для ${profile.family.displayName}",
                style = MaterialTheme.typography.titleSmall,
                color = colors.accent
            )
            Spacer(Modifier.height(KagamiSpace.md))
            oemTips.forEachIndexed { idx, tip ->
                Text(
                    text = tip.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ink
                )
                Spacer(Modifier.height(KagamiSpace.xs))
                Text(
                    text = tip.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted
                )
                if (idx < oemTips.lastIndex) {
                    Spacer(Modifier.height(KagamiSpace.md))
                }
            }
            Spacer(Modifier.height(KagamiSpace.lg))
            KagamiSecondaryButton(
                label = "Открыть «О приложении»",
                onClick = onOpenAppDetails,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun StepCounterStep(
    stepsGranted: Boolean,
    hasStepHardware: Boolean,
    onRequestActivityRecognition: () -> Unit
) {
    val colors = LocalKagamiColors.current

    Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
        Text(
            text = "Аппаратный шагомер",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.ink
        )
        Text(
            text = if (hasStepHardware) {
                "Шаги считает отдельный энергосберегающий чип телефона. kagami просто снимает накопленное число раз в несколько часов — без нагрузки на батарею."
            } else {
                "На этом устройстве не найден аппаратный датчик шагов. Приложение будет спокойно работать без него."
            },
            style = MaterialTheme.typography.bodyLarge,
            color = colors.muted
        )
    }

    if (hasStepHardware) {
        if (stepsGranted) {
            KagamiWell {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    KagamiStatusDot(colors.ok)
                    Text(
                        text = "Доступ к шагомеру выдан",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.ok
                    )
                }
            }
        } else {
            KagamiPrimaryButton(
                label = "Разрешить шагомер",
                onClick = onRequestActivityRecognition,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun MediaTrackingStep(
    accessGranted: Boolean,
    apiLevel: Int,
    liveState: MediaSessionLiveState,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppDetails: () -> Unit
) {
    val colors = LocalKagamiColors.current

    Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
        Text(
            text = "Музыка и медиа (по желанию)",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.ink
        )
        Text(
            text = "kagami умеет пассивно фиксировать прослушанные треки и видео (Lane, YouTube, Chrome) через MediaSessionManager — без опроса и без чтения уведомлений.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.muted
        )
    }

    MediaSessionDiagnosticsCard(
        accessGranted = accessGranted,
        apiLevel = apiLevel,
        liveState = liveState,
        onOpenNotificationSettings = onOpenNotificationSettings,
        onOpenAppDetails = onOpenAppDetails
    )
}
