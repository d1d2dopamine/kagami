package dev.kagami.telemetry.ui.components

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.geo.FrequentRouteSummary
import dev.kagami.telemetry.geo.GeoBBox
import dev.kagami.telemetry.geo.GeoCategory
import dev.kagami.telemetry.geo.GeoCoord
import dev.kagami.telemetry.geo.GeoDayOverview
import dev.kagami.telemetry.geo.GeoGeometry
import dev.kagami.telemetry.geo.GeoJsonCodec
import dev.kagami.telemetry.geo.GeoLiveStatus
import dev.kagami.telemetry.geo.GeoMath
import dev.kagami.telemetry.geo.GeoStateMachine
import dev.kagami.telemetry.geo.GeoZone
import dev.kagami.telemetry.geo.StoredGeoTrip
import dev.kagami.telemetry.geo.ZONE_ID_HOME
import dev.kagami.telemetry.geo.ZoneVisitStats
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCardShape
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import dev.kagami.telemetry.ui.theme.kagamiControlShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure projection, zoom-tier label selection, and hit-test utilities for the offline vector map.
 */
object GeoMapEngine {

    data class MapViewport(
        val widthPx: Float,
        val heightPx: Float,
        val padPx: Float,
        val midLat: Double,
        val midLon: Double,
        val lonScale: Double,
        val baseScale: Float,
        val scale: Float,
        val pan: Offset
    ) {
        fun project(pt: GeoCoord): Offset {
            val dx = ((pt.lon - midLon) * lonScale).toFloat() * baseScale * scale
            val dy = -((pt.lat - midLat).toFloat() * baseScale * scale)
            return Offset(widthPx * 0.5f + dx + pan.x, heightPx * 0.5f + dy + pan.y)
        }

        fun unproject(offset: Offset): GeoCoord {
            val denom = (baseScale * scale).coerceAtLeast(1e-6f)
            val dx = (offset.x - widthPx * 0.5f - pan.x) / denom
            val dy = -(offset.y - heightPx * 0.5f - pan.y) / denom
            val lat = (midLat + dy.toDouble()).coerceIn(-90.0, 90.0)
            val lon = (midLon + dx.toDouble() / lonScale.coerceAtLeast(0.05)).coerceIn(-180.0, 180.0)
            return GeoCoord(lat, lon)
        }

        fun metersToPx(meters: Double): Float {
            val degLat = meters / 111_320.0
            return (degLat.toFloat() * baseScale * scale).coerceAtLeast(0f)
        }

        fun panToCenter(pt: GeoCoord, targetScale: Float): Offset {
            val dx = ((pt.lon - midLon) * lonScale).toFloat() * baseScale * targetScale
            val dy = -((pt.lat - midLat).toFloat() * baseScale * targetScale)
            return Offset(-dx, -dy)
        }
    }

    fun buildViewport(
        bbox: GeoBBox,
        widthPx: Float,
        heightPx: Float,
        padPx: Float,
        scale: Float,
        pan: Offset
    ): MapViewport {
        val meanLatRad = Math.toRadians((bbox.minLat + bbox.maxLat) * 0.5)
        val lonScale = cos(meanLatRad).coerceAtLeast(0.1)
        val spanLon = ((bbox.maxLon - bbox.minLon) * lonScale).coerceAtLeast(0.001)
        val spanLat = (bbox.maxLat - bbox.minLat).coerceAtLeast(0.001)
        val availW = (widthPx - padPx * 2f).coerceAtLeast(10f)
        val availH = (heightPx - padPx * 2f).coerceAtLeast(10f)
        val baseScale = min(availW / spanLon.toFloat(), availH / spanLat.toFloat())
        return MapViewport(
            widthPx = widthPx,
            heightPx = heightPx,
            padPx = padPx,
            midLat = (bbox.minLat + bbox.maxLat) * 0.5,
            midLon = (bbox.minLon + bbox.maxLon) * 0.5,
            lonScale = lonScale,
            baseScale = baseScale,
            scale = scale,
            pan = pan
        )
    }

    /**
     * Determines whether a zone/road/water label should be eligible for rendering at the current [scale].
     * Prevents text clutter when zoomed out while revealing full building & street detail on zoom-in.
     */
    fun isLabelVisibleAtScale(zone: GeoZone, scale: Float): Boolean {
        if (zone.label.isBlank()) return false
        return when (zone.category) {
            GeoCategory.HOME -> true
            GeoCategory.VILLAGE -> scale < 3.4f
            GeoCategory.WATER -> true
            GeoCategory.ROAD -> when (zone.roadClass?.lowercase(Locale.ROOT)) {
                "primary" -> true
                "secondary" -> scale >= 1.55f
                else -> scale >= 2.85f
            }
            GeoCategory.SCHOOL, GeoCategory.MEDICAL -> zone.priority >= 100 || scale >= 1.75f
            else -> when {
                zone.priority >= 98 -> true
                zone.priority >= 96 -> scale >= 1.75f
                zone.priority >= 85 -> scale >= 2.45f
                else -> scale >= 3.1f
            }
        }
    }

    fun labelSortWeight(zone: GeoZone): Int = when (zone.category) {
        GeoCategory.HOME -> 1000
        GeoCategory.SCHOOL -> 900 + zone.priority
        GeoCategory.MEDICAL -> 890 + zone.priority
        GeoCategory.WATER -> 820
        GeoCategory.ROAD -> when (zone.roadClass?.lowercase(Locale.ROOT)) {
            "primary" -> 760
            "secondary" -> 520
            else -> 320
        }
        GeoCategory.CIVIC, GeoCategory.LEISURE -> 640 + zone.priority
        GeoCategory.SHOP, GeoCategory.PICKUP -> 580 + zone.priority
        GeoCategory.VILLAGE -> 450
        GeoCategory.CUSTOM -> 650 + zone.priority
        GeoCategory.OUTSIDE -> 0
    }

    /**
     * Shortens parenthetical street suffixes (e.g. "Пятёрочка (Первомайская, 13)") at low/mid zoom
     * while preserving full names at high zoom and in the inspector sheet.
     */
    fun compactMapLabel(raw: String, scale: Float): String {
        val trimmed = raw.trim()
        if (scale >= 3.4f || trimmed.length <= 20) return trimmed
        val noParen = trimmed.replace(Regex("""\s*\([^)]*\)\s*"""), " ").trim()
        val chosen = if (noParen.length >= 4) noParen else trimmed
        return if (chosen.length > 22) chosen.take(21).trimEnd() + "…" else chosen
    }

    /**
     * Hit-tests a screen tap against navigable zones (buildings, places, home).
     * Ignores roads, water, and large village boundaries unless nothing specific is near.
     * Falls back to a forgiving [touchRadiusPx] screen-space radius for compact building polygons.
     */
    fun hitTestZone(
        tapOffset: Offset,
        viewport: MapViewport,
        zones: List<GeoZone>,
        touchRadiusPx: Float
    ): GeoZone? {
        val navigable = zones.filter { it.category.isNavigableZone }
        if (navigable.isEmpty()) return null
        val coord = viewport.unproject(tapOffset)

        // 1. Exact containment match (prefer specific non-village buildings first)
        val specificZones = navigable.filter { it.category != GeoCategory.VILLAGE }
        GeoMath.resolveZone(coord.lat, coord.lon, specificZones)?.let { return it }

        // 2. Forgiving touch-radius match to the nearest specific building center
        var nearest: GeoZone? = null
        var bestDist = touchRadiusPx
        for (z in specificZones) {
            val pt = viewport.project(GeoMath.geometryCenter(z.geometry))
            val d = hypot(pt.x - tapOffset.x, pt.y - tapOffset.y)
            if (d <= bestDist) {
                bestDist = d
                nearest = z
            }
        }
        if (nearest != null) return nearest

        // 3. Fallback to village boundary if tapped on empty street inside village
        return GeoMath.resolveZone(coord.lat, coord.lon, navigable)
    }

    data class CurrentMarker(
        val coord: GeoCoord,
        val accuracyM: Float?,
        val isHomeWifi: Boolean,
        val statusText: String
    )

    fun resolveCurrentMarker(
        liveStatus: GeoLiveStatus,
        zones: List<GeoZone>,
        nowMs: Long = System.currentTimeMillis()
    ): CurrentMarker? {
        val homeZone = zones.firstOrNull { it.category == GeoCategory.HOME || it.id == ZONE_ID_HOME }

        if (liveStatus.onHomeWifi) {
            val coord = when {
                homeZone != null -> GeoMath.geometryCenter(homeZone.geometry)
                liveStatus.lastFixLat != null && liveStatus.lastFixLon != null ->
                    GeoCoord(liveStatus.lastFixLat, liveStatus.lastFixLon)
                else -> null
            } ?: return null
            return CurrentMarker(
                coord = coord,
                accuracyM = null,
                isHomeWifi = true,
                statusText = "сейчас · дома по Wi-Fi"
            )
        }

        if (liveStatus.lastFixLat != null && liveStatus.lastFixLon != null) {
            val ageMs = if (liveStatus.lastFixTsMs > 0L) (nowMs - liveStatus.lastFixTsMs).coerceAtLeast(0L) else -1L
            val freshness = formatPositionFreshness(ageMs, liveStatus.lastFixProvider, liveStatus.lastFixAccuracyM)
            return CurrentMarker(
                coord = GeoCoord(liveStatus.lastFixLat, liveStatus.lastFixLon),
                accuracyM = liveStatus.lastFixAccuracyM,
                isHomeWifi = false,
                statusText = freshness
            )
        }

        return null
    }

    fun formatPositionFreshness(ageMs: Long, provider: String?, accuracyM: Float?): String {
        val src = when (provider?.lowercase(Locale.ROOT)) {
            "network" -> "Сеть"
            else -> "GPS"
        }
        val accPart = if (accuracyM != null && accuracyM > 0f && ageMs in 0L..10L * 60_000L) {
            " · ±${accuracyM.roundToInt()} м"
        } else {
            ""
        }
        return when {
            ageMs < 0L -> "последняя позиция"
            ageMs < 60_000L -> "$src · только что$accPart"
            ageMs < 3_600_000L -> "$src · ${ageMs / 60_000L} мин назад$accPart"
            ageMs < 24L * 3_600_000L -> "последняя точка · ${ageMs / 3_600_000L} ч назад"
            else -> "последняя точка · ${ageMs / (24L * 3_600_000L)} дн. назад"
        }
    }

    fun categoryAccentColor(category: GeoCategory, defaultAccent: Color, okColor: Color): Color = when (category) {
        GeoCategory.HOME -> okColor
        GeoCategory.SCHOOL -> Color(0xFFF5A623)
        GeoCategory.MEDICAL -> Color(0xFFFF5E7E)
        GeoCategory.SHOP -> Color(0xFF38BDF8)
        GeoCategory.PICKUP -> Color(0xFFA78BFA)
        GeoCategory.LEISURE -> Color(0xFF2DD4BF)
        GeoCategory.CIVIC -> Color(0xFF818CF8)
        GeoCategory.WATER -> Color(0xFF3B82F6)
        GeoCategory.ROAD -> Color(0xFF94A3B8)
        GeoCategory.VILLAGE -> Color(0xFF8E909C)
        GeoCategory.CUSTOM -> defaultAccent
        GeoCategory.OUTSIDE -> Color(0xFF8E909C)
    }
}

/**
 * Calm card showing day/week places breakdown + trips & frequent routes,
 * with tap-to-open 100% offline interactive Compose Canvas vector map.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeoPlacesAndRoutesCard(
    title: String,
    overview: GeoDayOverview,
    zones: List<GeoZone>,
    onOpenMap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val recordingMode = LocalRecordingMode.current

    KagamiMirrorCard(modifier = modifier) {
        KagamiSectionHeader(
            title = title,
            glyph = KagamiGlyph.ROUTE,
            trailing = if (!recordingMode && (zones.isNotEmpty() || overview.trips.isNotEmpty())) {
                {
                    Row(
                        modifier = Modifier
                            .clip(kagamiCompactShape())
                            .clickable(onClick = onOpenMap)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        KagamiGlyphIcon(KagamiGlyph.MAP, colors.ink, size = 14.dp)
                        Text(
                            text = "карта",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            } else null
        )

        if (recordingMode) {
            Spacer(Modifier.height(KagamiSpace.sm))
            Text(
                text = "геозоны и маршруты скрыты в режиме записи",
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted
            )
            return@KagamiMirrorCard
        }

        val totalSliceMs = overview.zoneSlices.sumOf { it.durationMs }.coerceAtLeast(1L)
        if (overview.zoneSlices.isNotEmpty()) {
            Spacer(Modifier.height(KagamiSpace.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(kagamiCompactShape())
                    .background(colors.line.copy(alpha = 0.4f)),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                overview.zoneSlices.take(5).forEachIndexed { idx, slice ->
                    val weight = (slice.durationMs.toFloat() / totalSliceMs.toFloat()).coerceAtLeast(0.06f)
                    val segColor = when (idx) {
                        0 -> colors.accent
                        1 -> colors.ink.copy(alpha = 0.72f)
                        2 -> colors.ink.copy(alpha = 0.46f)
                        else -> colors.muted.copy(alpha = 0.45f)
                    }
                    Box(
                        modifier = Modifier
                            .weight(weight)
                            .height(6.dp)
                            .background(segColor)
                    )
                }
            }

            Spacer(Modifier.height(KagamiSpace.sm))
            overview.zoneSlices.take(5).forEachIndexed { idx, slice ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = slice.label.lowercase(Locale.getDefault()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = slice.category.labelRu,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.faint,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Spacer(Modifier.width(KagamiSpace.sm))
                    Text(
                        text = if (slice.durationMs > 0L) {
                            TelemetryFormatters.formatDurationCompact(slice.durationMs)
                        } else {
                            "сейчас"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (idx == 0) colors.accent else colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                if (idx < min(overview.zoneSlices.size, 5) - 1) {
                    KagamiListDivider(verticalPadding = 0.dp)
                }
            }
        }

        if (overview.trips.isNotEmpty()) {
            Spacer(Modifier.height(KagamiSpace.md))
            KagamiHairline()
            Spacer(Modifier.height(KagamiSpace.sm))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "пути",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = formatDistanceRu(overview.totalDistanceM),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = PlexMonoFamily,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Spacer(Modifier.height(KagamiSpace.xs))
            overview.trips.take(4).forEachIndexed { idx, trip ->
                TripSummaryRow(trip = trip, onClick = onOpenMap)
                if (idx < min(overview.trips.size, 4) - 1) {
                    KagamiListDivider(verticalPadding = 0.dp)
                }
            }
        }

        val frequent = overview.frequentRoutes.filter { it.tripCount >= 2 }
        if (frequent.isNotEmpty()) {
            Spacer(Modifier.height(KagamiSpace.md))
            KagamiHairline()
            Spacer(Modifier.height(KagamiSpace.sm))
            Text(
                text = "частые маршруты",
                style = MaterialTheme.typography.labelMedium,
                color = colors.muted,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.height(KagamiSpace.xs))
            frequent.take(4).forEachIndexed { idx, route ->
                FrequentRouteRow(route = route, onClick = onOpenMap)
                if (idx < min(frequent.size, 4) - 1) {
                    KagamiListDivider(verticalPadding = 0.dp)
                }
            }
        }
    }
}

@Composable
private fun TripSummaryRow(
    trip: StoredGeoTrip,
    onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "${trip.fromLabel.lowercase(Locale.getDefault())} → ${trip.toLabel.lowercase(Locale.getDefault())}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val metaBits = buildList {
                add(GeoStateMachine.travelModeLabelRu(trip.travelMode))
                add(formatDistanceRu(trip.distM))
                if (trip.steps > 0) add("${TelemetryFormatters.formatCount(trip.steps)} шагов")
            }.joinToString(", ")
            Text(
                text = metaBits,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.muted,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(KagamiSpace.sm))
        Text(
            text = TelemetryFormatters.formatDurationCompact(trip.durMs),
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.ink,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun FrequentRouteRow(
    route: FrequentRouteSummary,
    onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "${route.fromLabel.lowercase(Locale.getDefault())} ↔ ${route.toLabel.lowercase(Locale.getDefault())}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val sub = buildList {
                add("ср. ${TelemetryFormatters.formatDurationCompact(route.avgDurationMs)}")
                add(formatDistanceRu(route.avgDistanceM))
                if (route.avgSteps > 0) add("${TelemetryFormatters.formatCount(route.avgSteps)} шагов")
            }.joinToString(", ")
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.muted,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(KagamiSpace.sm))
        Text(
            text = "${route.tripCount}×",
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.accent,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * Redesigned 100% offline interactive vector map sheet matching Kagami's modern OLED UI:
 * - Current position marker ("Где я сейчас") with accuracy ring, freshness status & one-tap refresh.
 * - Distinct category colors for buildings/places, river, and street hierarchy.
 * - Smart zoom-dependent labels with screen-space collision avoidance (zero text overlap).
 * - Tap any building or geozone to open a detail bottom sheet with local visit history.
 * - Layer toggles: Зоны / Маршруты / Ориентиры.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GeoVectorMapSheet(
    title: String,
    zones: List<GeoZone>,
    trips: List<StoredGeoTrip>,
    frequentRoutes: List<FrequentRouteSummary>,
    onDismiss: () -> Unit,
    liveStatusOverride: GeoLiveStatus? = null
) {
    val colors = LocalKagamiColors.current
    val recordingMode = LocalRecordingMode.current
    val context = LocalContext.current
    val app = context.applicationContext as? KagamiApplication
    val scope = rememberCoroutineScope()

    val collectedLive by (app?.geoCollector?.liveStatus?.collectAsState()
        ?: remember { mutableStateOf(GeoLiveStatus()) })
    val liveStatus = liveStatusOverride ?: collectedLive

    val visitStats by produceState<Map<String, ZoneVisitStats>>(emptyMap(), app, zones.size) {
        value = if (app != null) {
            withContext(Dispatchers.IO) {
                runCatching { app.repository.getZoneVisitStats(lookbackDays = 90) }.getOrDefault(emptyMap())
            }
        } else {
            emptyMap()
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    var showZonesLayer by remember { mutableStateOf(true) }
    var showRoutesLayer by remember { mutableStateOf(true) }
    var showLandmarksLayer by remember { mutableStateOf(true) }
    var showFrequentOnly by remember { mutableStateOf(false) }

    var selectedZone by remember { mutableStateOf<GeoZone?>(null) }
    var refreshingFix by remember { mutableStateOf(false) }

    val navigableZones = remember(zones) { zones.filter { it.category.isNavigableZone } }
    val streetCount = remember(zones) { zones.count { it.category == GeoCategory.ROAD && it.label.isNotBlank() } }

    val polylines: List<Pair<List<GeoCoord>, Boolean>> = remember(trips, frequentRoutes, showFrequentOnly) {
        if (showFrequentOnly) {
            frequentRoutes
                .filter { it.samplePoints.size >= 2 }
                .map { it.samplePoints to (it.tripCount >= 2) }
        } else {
            trips
                .filter { it.points.size >= 2 }
                .map { t -> t.points.map { GeoCoord(it.lat, it.lon) } to false }
        }
    }

    val bbox = remember(zones, polylines) { computeViewportBBox(zones, polylines.map { it.first }) }
    val currentMarker = remember(liveStatus, zones) {
        GeoMapEngine.resolveCurrentMarker(liveStatus, zones)
    }

    val density = LocalDensity.current
    val padPx = with(density) { 18.dp.toPx() }

    fun centerOnCoord(coord: GeoCoord, targetScale: Float = 3.2f) {
        val box = bbox ?: return
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return
        val clampedScale = targetScale.coerceIn(1f, 10f)
        val vp = GeoMapEngine.buildViewport(
            bbox = box,
            widthPx = canvasSize.width.toFloat(),
            heightPx = canvasSize.height.toFloat(),
            padPx = padPx,
            scale = clampedScale,
            pan = Offset.Zero
        )
        scale = clampedScale
        pan = vp.panToCenter(coord, clampedScale)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.panel,
        contentColor = colors.ink,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = KagamiSpace.edge, vertical = KagamiSpace.lg)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            // Header row: title + live freshness subtitle + close button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() },
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!recordingMode) {
                        val subText = when {
                            refreshingFix -> "определяем текущую позицию…"
                            currentMarker != null -> currentMarker.statusText
                            liveStatus.onHomeWifi -> "сейчас · дома по Wi-Fi (задайте точку дома)"
                            else -> "нет свежей геопозиции · нажмите «Обновить»"
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            KagamiStatusDot(
                                color = when {
                                    refreshingFix -> colors.accent
                                    currentMarker?.isHomeWifi == true -> colors.ok
                                    currentMarker != null -> colors.accent
                                    else -> colors.faint
                                }
                            )
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = PlexMonoFamily,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(kagamiCompactShape())
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    KagamiGlyphIcon(KagamiGlyph.CLOSE, colors.muted, size = 18.dp, contentDescription = "Закрыть")
                }
            }

            if (recordingMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .clip(kagamiCardShape())
                        .background(colors.background),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "офлайн-карта скрыта в режиме записи",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                }
            } else {
                // Layer toggle pills
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    KagamiPill(
                        label = "Зоны",
                        selected = showZonesLayer,
                        onClick = { showZonesLayer = !showZonesLayer }
                    )
                    KagamiPill(
                        label = "Маршруты",
                        selected = showRoutesLayer,
                        onClick = { showRoutesLayer = !showRoutesLayer }
                    )
                    KagamiPill(
                        label = "Ориентиры",
                        selected = showLandmarksLayer,
                        onClick = { showLandmarksLayer = !showLandmarksLayer }
                    )
                    if (showRoutesLayer && frequentRoutes.any { it.tripCount >= 2 } && trips.isNotEmpty()) {
                        KagamiPill(
                            label = if (showFrequentOnly) "Только частые" else "Все пути",
                            selected = showFrequentOnly,
                            onClick = { showFrequentOnly = !showFrequentOnly }
                        )
                    }
                }

                // Spacious interactive vector canvas + floating controls
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                ) {
                    GeoVectorCanvas(
                        zones = zones,
                        polylines = if (showRoutesLayer) polylines else emptyList(),
                        bbox = bbox,
                        scale = scale,
                        pan = pan,
                        showZonesLayer = showZonesLayer,
                        showLandmarksLayer = showLandmarksLayer,
                        currentMarker = currentMarker,
                        selectedZoneId = selectedZone?.id,
                        onSizeMeasured = { canvasSize = it },
                        onTransform = { centroid, zoomDelta, panDelta ->
                            val newScale = (scale * zoomDelta).coerceIn(1f, 10f)
                            if (newScale <= 1.01f) {
                                scale = 1f
                                pan = Offset.Zero
                            } else {
                                val actualZoom = newScale / scale
                                val center = Offset(canvasSize.width * 0.5f, canvasSize.height * 0.5f)
                                val nextPan = (pan + center - centroid) * actualZoom + centroid - center + panDelta
                                scale = newScale
                                pan = nextPan
                            }
                        },
                        onTapZone = { zone ->
                            selectedZone = zone
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Floating OLED map controls (top-right: zoom reset; bottom-right: center on me + refresh GPS)
                    if (scale > 1.05f || pan != Offset.Zero) {
                        MapFloatingPill(
                            label = "×${String.format(Locale.US, "%.1f", scale)} · сброс",
                            onClick = {
                                scale = 1f
                                pan = Offset.Zero
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        // Zoom +/- quick controls for one-handed use
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MapIconFab(
                                labelText = "−",
                                enabled = scale > 1.05f,
                                onClick = {
                                    val target = (scale / 1.6f).coerceAtLeast(1f)
                                    if (target <= 1.02f) {
                                        scale = 1f
                                        pan = Offset.Zero
                                    } else {
                                        val ratio = target / scale
                                        scale = target
                                        pan = pan * ratio
                                    }
                                }
                            )
                            MapIconFab(
                                labelText = "+",
                                enabled = scale < 9.5f,
                                onClick = {
                                    val target = (scale * 1.6f).coerceAtMost(10f)
                                    val ratio = target / scale
                                    scale = target
                                    pan = pan * ratio
                                }
                            )
                        }

                        // Find / Center on me
                        if (currentMarker != null) {
                            MapIconFab(
                                glyph = KagamiGlyph.MY_LOCATION,
                                tint = if (currentMarker.isHomeWifi) colors.ok else colors.accent,
                                contentDescription = "Центрировать на мне",
                                onClick = {
                                    centerOnCoord(currentMarker.coord, targetScale = maxOf(scale, 3.2f))
                                }
                            )
                        }

                        // Single-shot position refresh
                        if (app != null) {
                            MapFloatingPill(
                                label = if (refreshingFix) "ищем…" else "обновить",
                                glyph = KagamiGlyph.LOCATION,
                                enabled = !refreshingFix,
                                onClick = {
                                    scope.launch {
                                        refreshingFix = true
                                        val updated = runCatching {
                                            app.geoCollector.refreshSingleFixNow()
                                        }.getOrNull()
                                        refreshingFix = false
                                        if (updated != null) {
                                            GeoMapEngine.resolveCurrentMarker(updated, zones)?.let { m ->
                                                centerOnCoord(m.coord, targetScale = maxOf(scale, 3.2f))
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                // Compact legend + hint line
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "мест: ${navigableZones.size}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.muted
                    )
                    if (streetCount > 0) {
                        Text(
                            text = "улиц: $streetCount",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.muted
                        )
                    }
                    if (trips.isNotEmpty()) {
                        Text(
                            text = "путей: ${trips.size}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.muted
                        )
                    }
                    Text(
                        text = "нажмите на здание для деталей",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.faint
                    )
                }
            }
        }
    }

    selectedZone?.let { zone ->
        val stats = visitStats[zone.id]
        val isCurrent = liveStatus.currentZoneId == zone.id ||
            (liveStatus.onHomeWifi && (zone.category == GeoCategory.HOME || zone.id == ZONE_ID_HOME))
        GeoZoneInspectorSheet(
            zone = zone,
            stats = stats,
            isCurrentHere = isCurrent,
            onFocusOnMap = {
                centerOnCoord(GeoMath.geometryCenter(zone.geometry), targetScale = 4.6f)
                selectedZone = null
            },
            onDismiss = { selectedZone = null }
        )
    }
}

@Composable
private fun MapFloatingPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: KagamiGlyph? = null,
    enabled: Boolean = true
) {
    val colors = LocalKagamiColors.current
    val shape = kagamiControlShape()
    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.panel.copy(alpha = 0.92f))
            .border(0.75.dp, colors.line.copy(alpha = 0.7f), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (glyph != null) {
            KagamiGlyphIcon(glyph, if (enabled) colors.ink else colors.muted, size = 14.dp)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = if (enabled) colors.ink else colors.muted,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun MapIconFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: KagamiGlyph? = null,
    labelText: String? = null,
    tint: Color = LocalKagamiColors.current.ink,
    enabled: Boolean = true,
    contentDescription: String? = null
) {
    val colors = LocalKagamiColors.current
    val shape = kagamiControlShape()
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(shape)
            .background(colors.panel.copy(alpha = 0.92f))
            .border(0.75.dp, colors.line.copy(alpha = 0.7f), shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (glyph != null) {
            KagamiGlyphIcon(
                glyph = glyph,
                color = if (enabled) tint else colors.faint,
                size = 18.dp,
                contentDescription = contentDescription
            )
        } else if (labelText != null) {
            Text(
                text = labelText,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = PlexMonoFamily),
                color = if (enabled) tint else colors.faint
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GeoZoneInspectorSheet(
    zone: GeoZone,
    stats: ZoneVisitStats?,
    isCurrentHere: Boolean,
    onFocusOnMap: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val catColor = GeoMapEngine.categoryAccentColor(zone.category, colors.accent, colors.ok)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.panel,
        contentColor = colors.ink,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = KagamiSpace.edge, vertical = KagamiSpace.lg),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(if (rounded) CircleShape else kagamiCompactShape())
                            .background(catColor)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = zone.label,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val geomNote = when (val g = zone.geometry) {
                            is GeoGeometry.Circle -> "${zone.category.labelRu} · радиус ${g.radiusM.roundToInt()} м"
                            else -> zone.category.labelRu
                        }
                        Text(
                            text = geomNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                if (isCurrentHere) {
                    Row(
                        modifier = Modifier
                            .clip(kagamiCompactShape())
                            .background(colors.ok.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        KagamiStatusDot(colors.ok)
                        Text(
                            text = "вы здесь",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.ok,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ZoneMetricTile(
                    label = "визитов",
                    value = stats?.totalVisits?.toString() ?: "0",
                    modifier = Modifier.weight(1f)
                )
                ZoneMetricTile(
                    label = "всего",
                    value = if (stats != null && stats.totalDurationMs > 0L) {
                        TelemetryFormatters.formatDurationCompact(stats.totalDurationMs)
                    } else "—",
                    modifier = Modifier.weight(1f)
                )
                ZoneMetricTile(
                    label = "последний",
                    value = stats?.lastVisitTsMs?.let { TelemetryFormatters.formatDateTimeShort(it) } ?: "нет",
                    modifier = Modifier.weight(1.35f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
            ) {
                KagamiSecondaryButton(
                    label = "Приблизить",
                    onClick = onFocusOnMap,
                    leadingGlyph = KagamiGlyph.MY_LOCATION,
                    modifier = Modifier.weight(1f)
                )
                KagamiSecondaryButton(
                    label = "Закрыть",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ZoneMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = modifier
            .clip(kagamiControlShape())
            .background(colors.background)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.faint,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun GeoVectorCanvas(
    zones: List<GeoZone>,
    polylines: List<Pair<List<GeoCoord>, Boolean>>,
    bbox: GeoBBox?,
    scale: Float,
    pan: Offset,
    showZonesLayer: Boolean,
    showLandmarksLayer: Boolean,
    currentMarker: GeoMapEngine.CurrentMarker?,
    selectedZoneId: String?,
    onSizeMeasured: (IntSize) -> Unit,
    onTransform: (centroid: Offset, zoomDelta: Float, panDelta: Offset) -> Unit,
    onTapZone: (GeoZone) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val density = LocalDensity.current
    val padPx = with(density) { 18.dp.toPx() }
    val touchRadiusPx = with(density) { 24.dp.toPx() }

    val waterZones = remember(zones) { zones.filter { it.category == GeoCategory.WATER } }
    val villageZones = remember(zones) { zones.filter { it.category == GeoCategory.VILLAGE } }
    val roadZones = remember(zones) { zones.filter { it.category == GeoCategory.ROAD } }
    val buildingZones = remember(zones) {
        zones.filter { it.category.isNavigableZone && it.category != GeoCategory.VILLAGE }
            .sortedBy { it.priority }
    }
    val labelCandidates = remember(zones) {
        zones.filter { it.label.isNotBlank() }
            .sortedByDescending { GeoMapEngine.labelSortWeight(it) }
    }

    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
    }
    val haloPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
    }

    var localSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = modifier
            .clip(kagamiCardShape())
            .background(colors.background)
            .border(0.75.dp, colors.line.copy(alpha = 0.65f), kagamiCardShape()),
        contentAlignment = Alignment.Center
    ) {
        if (bbox == null) {
            Text(
                text = "импортируйте GeoJSON или запишите первый путь",
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted
            )
            return@Box
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged {
                    localSize = it
                    onSizeMeasured(it)
                }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, panChange, zoom, _ ->
                        onTransform(centroid, zoom, panChange)
                    }
                }
                .pointerInput(bbox, zones, showZonesLayer, scale, pan, localSize) {
                    detectTapGestures { tapOffset ->
                        if (!showZonesLayer || localSize.width <= 0 || localSize.height <= 0) return@detectTapGestures
                        val vp = GeoMapEngine.buildViewport(
                            bbox = bbox,
                            widthPx = localSize.width.toFloat(),
                            heightPx = localSize.height.toFloat(),
                            padPx = padPx,
                            scale = scale,
                            pan = pan
                        )
                        GeoMapEngine.hitTestZone(tapOffset, vp, zones, touchRadiusPx)?.let(onTapZone)
                    }
                }
        ) {
            val vp = GeoMapEngine.buildViewport(
                bbox = bbox,
                widthPx = size.width,
                heightPx = size.height,
                padPx = padPx,
                scale = scale,
                pan = pan
            )

            // 1. Subtle coordinate grid
            val gridColor = colors.line.copy(alpha = 0.16f)
            val gridStep = size.width / 6f
            var gx = gridStep
            while (gx < size.width) {
                drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 0.6.dp.toPx())
                gx += gridStep
            }
            var gy = gridStep
            while (gy < size.height) {
                drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 0.6.dp.toPx())
                gy += gridStep
            }

            fun drawRing(ring: List<GeoCoord>, fill: Color, strokeColor: Color, stroke: Stroke) {
                if (ring.size < 3) return
                val path = Path()
                val first = vp.project(ring[0])
                path.moveTo(first.x, first.y)
                for (i in 1 until ring.size) {
                    val p = vp.project(ring[i])
                    path.lineTo(p.x, p.y)
                }
                path.close()
                if (fill.alpha > 0f) drawPath(path, color = fill)
                if (strokeColor.alpha > 0f) drawPath(path, color = strokeColor, style = stroke)
            }

            fun drawPolyline(pts: List<GeoCoord>, color: Color, widthPx: Float) {
                if (pts.size < 2) return
                val path = Path()
                val p0 = vp.project(pts[0])
                path.moveTo(p0.x, p0.y)
                for (i in 1 until pts.size) {
                    val pi = vp.project(pts[i])
                    path.lineTo(pi.x, pi.y)
                }
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // 2. Water layer (river Ufa / lakes)
            if (showLandmarksLayer) {
                val waterFill = Color(0xFF132C47).copy(alpha = 0.72f)
                val waterStroke = Color(0xFF326FA8).copy(alpha = 0.65f)
                val waterLineStroke = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                for (w in waterZones) {
                    when (val g = w.geometry) {
                        is GeoGeometry.Polygon -> drawRing(g.rings.firstOrNull().orEmpty(), waterFill, waterStroke, waterLineStroke)
                        is GeoGeometry.MultiPolygon -> g.polygons.forEach { poly ->
                            drawRing(poly.firstOrNull().orEmpty(), waterFill, waterStroke, waterLineStroke)
                        }
                        is GeoGeometry.LineString -> drawPolyline(g.points, waterStroke, (3.2f * min(scale, 2.5f)).dp.toPx())
                        is GeoGeometry.MultiLineString -> g.lines.forEach { ln ->
                            drawPolyline(ln, waterStroke, (3.2f * min(scale, 2.5f)).dp.toPx())
                        }
                        is GeoGeometry.Circle -> {
                            drawRing(GeoMath.circleRing(g.lat, g.lon, g.radiusM, 24), waterFill, waterStroke, waterLineStroke)
                        }
                    }
                }
            }

            // 3. Village boundaries (dashed, subtle)
            if (showZonesLayer) {
                val dashedVillage = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                val villageStroke = Stroke(
                    width = 1.1.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = dashedVillage
                )
                for (v in villageZones) {
                    val fill = colors.panel.copy(alpha = 0.22f)
                    val border = colors.muted.copy(alpha = 0.36f)
                    when (val g = v.geometry) {
                        is GeoGeometry.Polygon -> drawRing(g.rings.firstOrNull().orEmpty(), fill, border, villageStroke)
                        is GeoGeometry.MultiPolygon -> g.polygons.forEach { poly ->
                            drawRing(poly.firstOrNull().orEmpty(), fill, border, villageStroke)
                        }
                        else -> Unit
                    }
                }
            }

            // 4. Road network (visual hierarchy by roadClass & zoom)
            if (showLandmarksLayer) {
                for (road in roadZones) {
                    val rClass = road.roadClass?.lowercase(Locale.ROOT) ?: "residential"
                    if (rClass == "residential" && scale < 1.35f) continue
                    val (roadColor, roadWidthDp) = when (rClass) {
                        "primary" -> colors.ink.copy(alpha = 0.32f) to (2.4f + min(scale - 1f, 3f) * 0.45f)
                        "secondary" -> colors.ink.copy(alpha = 0.20f) to (1.55f + min(scale - 1f, 3f) * 0.3f)
                        else -> colors.muted.copy(alpha = 0.24f) to (1.0f + min(scale - 1f, 3f) * 0.2f)
                    }
                    val widthPx = roadWidthDp.dp.toPx()
                    when (val g = road.geometry) {
                        is GeoGeometry.LineString -> drawPolyline(g.points, roadColor, widthPx)
                        is GeoGeometry.MultiLineString -> g.lines.forEach { ln -> drawPolyline(ln, roadColor, widthPx) }
                        else -> Unit
                    }
                }
            }

            // 5. Buildings & Geozones with distinct category styling
            if (showZonesLayer) {
                for (zone in buildingZones) {
                    val isSelected = zone.id == selectedZoneId
                    val catColor = GeoMapEngine.categoryAccentColor(zone.category, colors.accent, colors.ok)
                    val isAreaWalk = zone.priority <= 65 && zone.category == GeoCategory.LEISURE
                    val fillAlpha = when {
                        isSelected -> 0.36f
                        zone.category == GeoCategory.HOME -> 0.24f
                        isAreaWalk -> 0.08f
                        else -> 0.20f
                    }
                    val strokeAlpha = when {
                        isSelected -> 1.0f
                        isAreaWalk -> 0.40f
                        else -> 0.85f
                    }
                    val stroke = Stroke(
                        width = if (isSelected) 2.4.dp.toPx() else 1.4.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    val fillColor = catColor.copy(alpha = fillAlpha)
                    val strokeColor = if (isSelected) colors.ink else catColor.copy(alpha = strokeAlpha)

                    when (val g = zone.geometry) {
                        is GeoGeometry.Polygon -> drawRing(g.rings.firstOrNull().orEmpty(), fillColor, strokeColor, stroke)
                        is GeoGeometry.MultiPolygon -> g.polygons.forEach { poly ->
                            drawRing(poly.firstOrNull().orEmpty(), fillColor, strokeColor, stroke)
                        }
                        is GeoGeometry.Circle -> {
                            val ring = GeoMath.circleRing(g.lat, g.lon, g.radiusM, segments = 28)
                            drawRing(ring, fillColor, strokeColor, stroke)
                            val center = vp.project(GeoCoord(g.lat, g.lon))
                            drawCircle(color = catColor, radius = 3.dp.toPx(), center = center)
                        }
                        else -> Unit
                    }
                }
            }

            // 6. Recorded trips / frequent routes polylines
            for ((pts, highlighted) in polylines) {
                if (pts.size < 2) continue
                drawPolyline(
                    pts = pts,
                    color = if (highlighted) colors.accent else colors.ink.copy(alpha = 0.84f),
                    widthPx = if (highlighted) 3.0.dp.toPx() else 2.2.dp.toPx()
                )
                drawCircle(color = colors.accent, radius = 3.5.dp.toPx(), center = vp.project(pts.first()))
                drawCircle(color = colors.ink, radius = 3.5.dp.toPx(), center = vp.project(pts.last()))
            }

            // 7. Smart zoom-dependent labels with screen-space collision avoidance
            if (showLandmarksLayer || showZonesLayer) {
                val placedRects = ArrayList<RectF>(36)
                val padLabelPx = 5.dp.toPx()
                val bgArgb = colors.background.toArgb()

                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    for (zone in labelCandidates) {
                        if (zone.category == GeoCategory.ROAD || zone.category == GeoCategory.WATER) {
                            if (!showLandmarksLayer) continue
                        } else if (!showZonesLayer) {
                            continue
                        }
                        if (!GeoMapEngine.isLabelVisibleAtScale(zone, scale)) continue

                        val pt = resolveLabelAnchor(zone.geometry, vp, size.width, size.height)
                            ?: continue
                        if (pt.x < -30f || pt.x > size.width + 30f || pt.y < -16f || pt.y > size.height + 16f) {
                            continue
                        }

                        val displayText = GeoMapEngine.compactMapLabel(zone.label, scale)
                        val isRoad = zone.category == GeoCategory.ROAD
                        val isWater = zone.category == GeoCategory.WATER
                        val isVillage = zone.category == GeoCategory.VILLAGE
                        val isHome = zone.category == GeoCategory.HOME

                        val textSizeDp = when {
                            isHome -> 12f
                            isVillage -> 11.5f
                            isWater -> 11f
                            isRoad && zone.roadClass == "primary" -> 10.5f
                            isRoad -> 9.5f
                            zone.priority >= 98 -> 11f
                            else -> 10f
                        }
                        textPaint.textSize = textSizeDp.dp.toPx()
                        textPaint.typeface = Typeface.create(
                            Typeface.SANS_SERIF,
                            if (isHome || zone.priority >= 98) Typeface.BOLD else Typeface.NORMAL
                        )
                        textPaint.color = when {
                            isHome -> colors.ok.toArgb()
                            isWater -> Color(0xFF7CC4FA).toArgb()
                            isVillage -> colors.muted.copy(alpha = 0.80f).toArgb()
                            isRoad -> colors.ink.copy(alpha = 0.72f).toArgb()
                            else -> colors.ink.copy(alpha = 0.94f).toArgb()
                        }

                        haloPaint.textSize = textPaint.textSize
                        haloPaint.typeface = textPaint.typeface
                        haloPaint.strokeWidth = 3.2.dp.toPx()
                        haloPaint.color = bgArgb

                        val textW = textPaint.measureText(displayText)
                        val textH = textPaint.textSize
                        val baselineY = pt.y - 4.dp.toPx()
                        val candidateRect = RectF(
                            pt.x - textW * 0.5f - padLabelPx,
                            baselineY - textH - padLabelPx * 0.5f,
                            pt.x + textW * 0.5f + padLabelPx,
                            baselineY + padLabelPx
                        )

                        // Skip if overlapping any higher-priority label
                        var collides = false
                        for (r in placedRects) {
                            if (RectF.intersects(r, candidateRect)) {
                                collides = true
                                break
                            }
                        }
                        if (collides) continue
                        placedRects.add(candidateRect)

                        nc.drawText(displayText, pt.x, baselineY, haloPaint)
                        nc.drawText(displayText, pt.x, baselineY, textPaint)
                    }
                }
            }

            // 8. Prominent "Where am I now" marker on top of everything
            if (currentMarker != null) {
                val pos = vp.project(currentMarker.coord)
                val markerColor = if (currentMarker.isHomeWifi) colors.ok else colors.accent
                val accMeters = currentMarker.accuracyM?.coerceIn(12f, 150f)?.toDouble() ?: 35.0
                val accRadiusPx = vp.metersToPx(accMeters).coerceIn(14.dp.toPx(), 64.dp.toPx())

                // Accuracy halo circle
                drawCircle(
                    color = markerColor.copy(alpha = 0.16f),
                    radius = accRadiusPx,
                    center = pos
                )
                drawCircle(
                    color = markerColor.copy(alpha = 0.45f),
                    radius = accRadiusPx,
                    center = pos,
                    style = Stroke(width = 1.dp.toPx())
                )
                // Crisp outer white ring + core position dot
                drawCircle(color = colors.background, radius = 8.dp.toPx(), center = pos)
                drawCircle(color = colors.ink, radius = 6.5.dp.toPx(), center = pos)
                drawCircle(color = markerColor, radius = 4.2.dp.toPx(), center = pos)
            }
        }
    }
}

private fun resolveLabelAnchor(
    geometry: GeoGeometry,
    vp: GeoMapEngine.MapViewport,
    widthPx: Float,
    heightPx: Float
): Offset? {
    val margin = 16f
    fun inView(o: Offset): Boolean =
        o.x in margin..(widthPx - margin) && o.y in margin..(heightPx - margin)

    return when (geometry) {
        is GeoGeometry.LineString -> {
            val visible = geometry.points.map { vp.project(it) }.filter(::inView)
            visible.getOrNull(visible.size / 2) ?: vp.project(GeoMath.geometryCenter(geometry))
        }
        is GeoGeometry.MultiLineString -> {
            val bestVisible = geometry.lines
                .map { line -> line.map { vp.project(it) }.filter(::inView) }
                .maxByOrNull { it.size }
            if (!bestVisible.isNullOrEmpty()) {
                bestVisible[bestVisible.size / 2]
            } else {
                vp.project(GeoMath.geometryCenter(geometry))
            }
        }
        else -> vp.project(GeoMath.geometryCenter(geometry))
    }
}

private fun computeViewportBBox(
    zones: List<GeoZone>,
    polylines: List<List<GeoCoord>>
): GeoBBox? {
    // Prefer framing navigable zones + polylines so distant road edges don't shrink the village
    val primaryZones = zones.filter { it.category.isNavigableZone }
    val sourceZones = if (primaryZones.isNotEmpty()) primaryZones else zones
    var box: GeoBBox? = null
    for (z in sourceZones) {
        box = box?.union(z.geometry.bbox) ?: z.geometry.bbox
    }
    for (line in polylines) {
        for (pt in line) {
            val ptBox = GeoBBox(pt.lat, pt.lat, pt.lon, pt.lon)
            box = box?.union(ptBox) ?: ptBox
        }
    }
    return box
}

/**
 * Modal bottom sheet for saving the user's current GPS position as a personal circular hitbox
 * ("Запомнить текущее место": compact 40m default for Home to catch short 3-10m outings).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RememberPlaceSheet(
    busy: Boolean,
    feedback: String?,
    onSave: (label: String, category: GeoCategory, radiusM: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var label by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(GeoCategory.HOME) }
    var radius by remember { mutableFloatStateOf(GeoJsonCodec.DEFAULT_HOME_RADIUS_M.toFloat()) }
    var userTouchedRadius by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.panel,
        contentColor = colors.ink
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = KagamiSpace.edge)
                .padding(bottom = KagamiSpace.lg),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            Text(
                text = "Запомнить текущее место",
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink
            )

            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = if (category == GeoCategory.HOME) "например: дом" else "название места",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.faint
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.line,
                    focusedTextColor = colors.ink,
                    unfocusedTextColor = colors.ink,
                    cursorColor = colors.accent
                ),
                shape = kagamiControlShape(),
                modifier = Modifier.fillMaxWidth()
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GeoCategory.editableCategories.forEach { cat ->
                    KagamiPill(
                        label = cat.labelRu,
                        selected = category == cat,
                        onClick = {
                            category = cat
                            if (!userTouchedRadius) {
                                radius = if (cat == GeoCategory.HOME) {
                                    GeoJsonCodec.DEFAULT_HOME_RADIUS_M.toFloat()
                                } else {
                                    GeoJsonCodec.DEFAULT_CIRCLE_RADIUS_M.toFloat()
                                }
                            }
                        }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "радиус зоны",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                    Text(
                        text = "${radius.roundToInt()} м",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.ink
                    )
                }
                Slider(
                    value = radius,
                    onValueChange = {
                        userTouchedRadius = true
                        radius = it
                    },
                    valueRange = 30f..150f,
                    steps = 23,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.ink,
                        activeTrackColor = colors.accent,
                        inactiveTrackColor = colors.line
                    )
                )
                if (category == GeoCategory.HOME) {
                    Text(
                        text = "Для дома рекомендуется 35–50 м, чтобы фиксировать короткие выходы.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.muted
                    )
                }
            }

            if (!feedback.isNullOrBlank()) {
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.accent
                )
            }

            KagamiPrimaryButton(
                label = if (busy) "Определяем координаты…" else "Сохранить место",
                enabled = !busy,
                onClick = {
                    val effectiveLabel = label.trim().ifBlank { category.labelRu }
                    onSave(effectiveLabel, category, radius.roundToInt())
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

fun formatDistanceRu(meters: Int): String {
    if (meters <= 0) return "0 м"
    return if (meters >= 1000) {
        val km = meters.toDouble() / 1000.0
        String.format(Locale("ru"), "%.1f км", km)
    } else {
        "$meters м"
    }
}
