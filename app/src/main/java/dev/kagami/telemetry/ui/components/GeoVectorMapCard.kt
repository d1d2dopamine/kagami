package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.geo.FrequentRouteSummary
import dev.kagami.telemetry.geo.GeoBBox
import dev.kagami.telemetry.geo.GeoCategory
import dev.kagami.telemetry.geo.GeoCoord
import dev.kagami.telemetry.geo.GeoDayOverview
import dev.kagami.telemetry.geo.GeoGeometry
import dev.kagami.telemetry.geo.GeoMath
import dev.kagami.telemetry.geo.GeoStateMachine
import dev.kagami.telemetry.geo.GeoZone
import dev.kagami.telemetry.geo.StoredGeoTrip
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import dev.kagami.telemetry.ui.theme.kagamiControlShape
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Calm monochrome card showing day/week places breakdown + trips & frequent routes,
 * with tap-to-open 100% offline Compose Canvas vector map.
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
            // Proportional quiet segmented bar for places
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
 * 100% offline vector map sheet rendered purely with Compose Canvas (zero Google Maps, zero internet).
 * Draws loaded GeoJSON polygons/circles and recorded trip polylines with pinch-zoom & pan.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GeoVectorMapSheet(
    title: String,
    zones: List<GeoZone>,
    trips: List<StoredGeoTrip>,
    frequentRoutes: List<FrequentRouteSummary>,
    onDismiss: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val recordingMode = LocalRecordingMode.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var showFrequentOnly by remember { mutableStateOf(false) }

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
                .padding(bottom = KagamiSpace.lg)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false
                )
                if (scale != 1f || pan != Offset.Zero) {
                    Text(
                        text = "сброс вида",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accent,
                        modifier = Modifier
                            .clip(kagamiCompactShape())
                            .clickable {
                                scale = 1f
                                pan = Offset.Zero
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            if (recordingMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(kagamiControlShape())
                        .background(colors.background),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "векторная карта скрыта в режиме записи",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                }
            } else {
                if (frequentRoutes.any { it.tripCount >= 2 } && trips.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        KagamiPill(
                            label = "все пути",
                            selected = !showFrequentOnly,
                            onClick = { showFrequentOnly = false }
                        )
                        KagamiPill(
                            label = "частые",
                            selected = showFrequentOnly,
                            onClick = { showFrequentOnly = true }
                        )
                    }
                }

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

                GeoVectorCanvas(
                    zones = zones,
                    polylines = polylines,
                    scale = scale,
                    pan = pan,
                    onTransform = { zoomDelta, panDelta ->
                        scale = (scale * zoomDelta).coerceIn(1f, 8f)
                        pan = if (scale <= 1.01f) Offset.Zero else pan + panDelta
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "зон: ${zones.size}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.muted
                    )
                    Text(
                        text = "путей: ${trips.size}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.muted
                    )
                    Text(
                        text = "100% оффлайн",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.faint
                    )
                }
            }
        }
    }
}

@Composable
fun GeoVectorCanvas(
    zones: List<GeoZone>,
    polylines: List<Pair<List<GeoCoord>, Boolean>>,
    scale: Float,
    pan: Offset,
    onTransform: (zoomDelta: Float, panDelta: Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val bbox = remember(zones, polylines) { computeViewportBBox(zones, polylines.map { it.first }) }

    Box(
        modifier = modifier
            .clip(kagamiControlShape())
            .background(colors.background)
            .border(0.75.dp, colors.line.copy(alpha = 0.65f), kagamiControlShape()),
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

        val meanLatRad = Math.toRadians((bbox.minLat + bbox.maxLat) * 0.5)
        val lonScale = cos(meanLatRad).coerceAtLeast(0.1)
        val spanLon = ((bbox.maxLon - bbox.minLon) * lonScale).coerceAtLeast(0.001)
        val spanLat = (bbox.maxLat - bbox.minLat).coerceAtLeast(0.001)

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .pointerInput(Unit) {
                    detectTransformGestures { _, panChange, zoom, _ ->
                        onTransform(zoom, panChange)
                    }
                }
        ) {
            val pad = 18.dp.toPx()
            val availW = (size.width - pad * 2f).coerceAtLeast(10f)
            val availH = (size.height - pad * 2f).coerceAtLeast(10f)
            val baseScale = min(availW / spanLon.toFloat(), availH / spanLat.toFloat())
            val centerX = size.width * 0.5f
            val centerY = size.height * 0.5f
            val midLon = (bbox.minLon + bbox.maxLon) * 0.5
            val midLat = (bbox.minLat + bbox.maxLat) * 0.5

            fun project(pt: GeoCoord): Offset {
                val dx = ((pt.lon - midLon) * lonScale).toFloat() * baseScale * scale
                val dy = -((pt.lat - midLat).toFloat() * baseScale * scale)
                return Offset(centerX + dx + pan.x, centerY + dy + pan.y)
            }

            // Subtle geometric grid
            val gridColor = colors.line.copy(alpha = 0.25f)
            val gridStep = size.width / 6f
            var gx = gridStep
            while (gx < size.width) {
                drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 0.7.dp.toPx())
                gx += gridStep
            }
            var gy = gridStep
            while (gy < size.height) {
                drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 0.7.dp.toPx())
                gy += gridStep
            }

            // Draw zones sorted by priority ascending so village boundary renders underneath buildings
            val orderedZones = zones.sortedBy { it.priority }
            val dashedVillage = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            for (zone in orderedZones) {
                val isVillage = zone.category == GeoCategory.VILLAGE
                val isHome = zone.category == GeoCategory.HOME
                val strokeColor = when {
                    isHome -> colors.ok
                    isVillage -> colors.muted.copy(alpha = 0.55f)
                    zone.category == GeoCategory.SCHOOL -> colors.accent
                    zone.category == GeoCategory.MEDICAL -> colors.ink.copy(alpha = 0.85f)
                    else -> colors.ink.copy(alpha = 0.62f)
                }
                val fillColor = when {
                    isHome -> colors.ok.copy(alpha = 0.16f)
                    isVillage -> colors.panel.copy(alpha = 0.28f)
                    zone.category == GeoCategory.SCHOOL -> colors.accent.copy(alpha = 0.16f)
                    else -> colors.ink.copy(alpha = 0.09f)
                }
                val stroke = Stroke(
                    width = if (isVillage) 1.2.dp.toPx() else 1.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = if (isVillage) dashedVillage else null
                )

                fun drawRing(ring: List<GeoCoord>) {
                    if (ring.size < 3) return
                    val path = Path()
                    val first = project(ring[0])
                    path.moveTo(first.x, first.y)
                    for (i in 1 until ring.size) {
                        val p = project(ring[i])
                        path.lineTo(p.x, p.y)
                    }
                    path.close()
                    drawPath(path, color = fillColor)
                    drawPath(path, color = strokeColor, style = stroke)
                }

                when (val g = zone.geometry) {
                    is GeoGeometry.Polygon -> drawRing(g.rings.firstOrNull().orEmpty())
                    is GeoGeometry.MultiPolygon -> g.polygons.forEach { poly -> drawRing(poly.firstOrNull().orEmpty()) }
                    is GeoGeometry.Circle -> {
                        val ring = GeoMath.circleRing(g.lat, g.lon, g.radiusM, segments = 24)
                        drawRing(ring)
                    }
                }
            }

            // Draw recorded trip polylines on top
            for ((pts, highlighted) in polylines) {
                if (pts.size < 2) continue
                val path = Path()
                val p0 = project(pts[0])
                path.moveTo(p0.x, p0.y)
                for (i in 1 until pts.size) {
                    val pi = project(pts[i])
                    path.lineTo(pi.x, pi.y)
                }
                drawPath(
                    path = path,
                    color = if (highlighted) colors.accent else colors.ink.copy(alpha = 0.82f),
                    style = Stroke(
                        width = if (highlighted) 3.0.dp.toPx() else 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                val pLast = project(pts.last())
                drawCircle(color = colors.accent, radius = 3.5.dp.toPx(), center = p0)
                drawCircle(color = colors.ink, radius = 3.5.dp.toPx(), center = pLast)
            }
        }
    }
}

private fun computeViewportBBox(
    zones: List<GeoZone>,
    polylines: List<List<GeoCoord>>
): GeoBBox? {
    var box: GeoBBox? = null
    for (z in zones) {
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
 * ("Запомнить текущее место": label, category, radius 40-150 m).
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
    var radius by remember { mutableFloatStateOf(70f) }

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
                text = "запомнить текущее место",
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
                        onClick = { category = cat }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "радиус хитбокса",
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
                    onValueChange = { radius = it },
                    valueRange = 40f..150f,
                    steps = 10,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.ink,
                        activeTrackColor = colors.accent,
                        inactiveTrackColor = colors.line
                    )
                )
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
    if (meters < 1_000) return "$meters м"
    return String.format(Locale.US, "%.1f км", meters / 1000.0)
}
