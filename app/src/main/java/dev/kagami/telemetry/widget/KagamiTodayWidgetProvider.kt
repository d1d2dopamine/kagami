package dev.kagami.telemetry.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.MainActivity
import dev.kagami.telemetry.R
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.theme.kagamiPaletteSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Minimalist dark Kagami home-screen widget (2x1 to 4x1).
 *
 * Strictly zero-polling (`updatePeriodMillis="0"`): refreshed passively whenever
 * [dev.kagami.telemetry.collector.TelemetrySyncCoordinator] finishes a sync, when the user
 * switches theme palette, or when the launcher explicitly requests an update.
 */
class KagamiTodayWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        widgetScope.launch {
            try {
                KagamiTodayWidgetUpdater.updateIds(context.applicationContext, appWidgetManager, appWidgetIds)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

object KagamiTodayWidgetUpdater {

    suspend fun refreshAll(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        val component = ComponentName(appContext, KagamiTodayWidgetProvider::class.java)
        val ids = manager.getAppWidgetIds(component)
        if (ids.isEmpty()) return
        updateIds(appContext, manager, ids)
    }

    internal suspend fun updateIds(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray
    ) {
        val app = context.applicationContext as? KagamiApplication ?: return
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val dayStartMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEndMs = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        val summaryDao = app.database.summaryDao()
        val daily = runCatching { summaryDao.observeDaily(today.toString()).first() }.getOrNull()
        val hourlies = runCatching { summaryDao.observeHourlyRange(dayStartMs, dayEndMs).first() }.getOrElse { emptyList() }

        val hourlyMs = LongArray(24)
        for (h in hourlies) {
            val hour = Instant.ofEpochMilli(h.hourStartMs).atZone(zone).hour.coerceIn(0, 23)
            hourlyMs[hour] += h.screenTimeMs.coerceAtLeast(0L)
        }

        val screenTimeMs = daily?.screenTimeMs ?: hourlyMs.sum()
        val steps = daily?.steps ?: hourlies.sumOf { it.steps }
        val unlocks = daily?.unlockCount ?: hourlies.sumOf { it.unlockCount }

        val settings = app.prefsStore.settings.value
        val colors = kagamiPaletteSpec(settings.paletteId).colors(settings.useGreyLighting)
        val bgArgb = colors.panel.toArgb()
        val inkArgb = colors.ink.toArgb()
        val mutedArgb = colors.muted.toArgb()
        val accentArgb = colors.accent.toArgb()
        val lineArgb = colors.line.toArgb()

        val currentHour = LocalTime.now(zone).hour.coerceIn(0, 23)
        val stripBitmap = renderRhythmStripBitmap(
            hourlyActiveMs = hourlyMs,
            currentHour = currentHour,
            accentArgb = accentArgb,
            inkArgb = inkArgb,
            lineArgb = lineArgb
        )

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val launchPi = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val screenText = TelemetryFormatters.formatDurationCompact(screenTimeMs)
        val stepsText = "${TelemetryFormatters.formatCount(steps)} шагов"
        val metaText = if (unlocks > 0) "kagami · ${TelemetryFormatters.formatEntriesRu(unlocks)}" else "kagami · сегодня"

        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_kagami_today).apply {
                runCatching {
                    setColorStateList(R.id.widget_root, "setBackgroundTintList", ColorStateList.valueOf(bgArgb))
                }
                setOnClickPendingIntent(R.id.widget_root, launchPi)
                setTextViewText(R.id.widget_screen_time, screenText)
                setTextColor(R.id.widget_screen_time, inkArgb)
                setTextViewText(R.id.widget_steps, stepsText)
                setTextColor(R.id.widget_steps, accentArgb)
                setTextViewText(R.id.widget_meta, metaText)
                setTextColor(R.id.widget_meta, mutedArgb)
                setImageViewBitmap(R.id.widget_rhythm_strip, stripBitmap)
            }
            manager.updateAppWidget(id, views)
        }
    }

    /**
     * Pure deterministic Canvas renderer for the widget's 24-hour rhythm mini-strip.
     */
    internal fun renderRhythmStripBitmap(
        hourlyActiveMs: LongArray,
        currentHour: Int,
        accentArgb: Int,
        inkArgb: Int,
        lineArgb: Int,
        widthPx: Int = 520,
        heightPx: Int = 64
    ): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val count = 24
        val gap = 6f
        val barW = ((widthPx - gap * (count - 1)) / count).coerceAtLeast(4f)
        val maxMs = maxOf(hourlyActiveMs.maxOrNull() ?: 0L, 15L * 60_000L)
        val bottomPad = 4f
        val usableH = (heightPx - bottomPad - 4f).coerceAtLeast(10f)
        val radius = 4f

        val inkMid = (inkArgb and 0x00FFFFFF) or (0xB8 shl 24)
        val lineSoft = (lineArgb and 0x00FFFFFF) or (0x4D shl 24)
        val futureLine = (lineArgb and 0x00FFFFFF) or (0x24 shl 24)

        val rect = RectF()
        for (h in 0 until count) {
            val ms = hourlyActiveMs.getOrElse(h) { 0L }.coerceAtLeast(0L)
            val x = h * (barW + gap)
            val isFuture = h > currentHour
            val barH = when {
                ms > 0L -> ((ms.toFloat() / maxMs.toFloat()).coerceIn(0f, 1f) * usableH).coerceAtLeast(8f)
                else -> 4f
            }
            val top = (heightPx - bottomPad) - barH
            rect.set(x, top, x + barW, heightPx - bottomPad)
            paint.color = when {
                h == currentHour && ms > 0L -> accentArgb
                h == currentHour -> (accentArgb and 0x00FFFFFF) or (0x77 shl 24)
                ms > 0L -> inkMid
                isFuture -> futureLine
                else -> lineSoft
            }
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
        return bmp
    }
}
