package dev.kagami.telemetry.ui.components

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.profile.BadgeDifficulty
import dev.kagami.telemetry.data.profile.KagamiBadge
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import dev.kagami.telemetry.ui.theme.kagamiControlShape
import kotlin.math.roundToInt

/**
 * Interactive 3D badge inspection sheet inspired by Lane's badge viewer:
 * - Drag in any direction to tilt in 3D perspective with layered extrusion thickness + live specular highlight.
 * - Releases smoothly back to center with spring physics.
 * - Shows personal difficulty tier (`TIER I..IV`), progress, and real unlock metric — zero circulation/supply.
 * - Automatically renders custom PNG stickers from `assets/badges/<artAssetName>` when present,
 *   or falls back to an optical metallic vector medallion.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Badge3DViewerSheet(
    badge: KagamiBadge,
    onDismiss: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var targetRotX by remember { mutableFloatStateOf(0f) }
    var targetRotY by remember { mutableFloatStateOf(0f) }
    var expandedStage by remember { mutableStateOf(false) }

    val rotX by animateFloatAsState(
        targetValue = targetRotX,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMediumLow),
        label = "badge-rot-x"
    )
    val rotY by animateFloatAsState(
        targetValue = targetRotY,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMediumLow),
        label = "badge-rot-y"
    )

    val tierAccent = badgeTierColor(badge.difficulty)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.panel,
        dragHandle = null
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            tierAccent.copy(alpha = if (badge.unlocked) 0.22f else 0.08f),
                            colors.panel,
                            colors.background
                        ),
                        radius = 720f
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = KagamiSpace.edge, vertical = KagamiSpace.lg),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top bar: difficulty tag + expand stage button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = badge.difficulty.signalTag,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = PlexMonoFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = tierAccent,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = if (expandedStage) "свернуть" else "3D осмотр",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(kagamiCompactShape())
                            .clickable { expandedStage = !expandedStage }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                // Interactive 3D touch stage
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (expandedStage) 320.dp else 230.dp)
                        .pointerInput(badge.id) {
                            detectDragGestures(
                                onDragEnd = {
                                    targetRotX = 0f
                                    targetRotY = 0f
                                },
                                onDragCancel = {
                                    targetRotX = 0f
                                    targetRotY = 0f
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    targetRotY = (targetRotY + dragAmount.x * 0.24f).coerceIn(-34f, 34f)
                                    targetRotX = (targetRotX - dragAmount.y * 0.24f).coerceIn(-34f, 34f)
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Badge3DObject(
                        badge = badge,
                        rotX = rotX,
                        rotY = rotY,
                        size = if (expandedStage) 210.dp else 164.dp
                    )
                }

                Spacer(Modifier.height(KagamiSpace.sm))

                // Footer metadata matching Lane's crisp layout (difficulty bars instead of circulation)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = badge.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = badge.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DifficultySignalBars(
                        difficulty = badge.difficulty,
                        accent = tierAccent
                    )
                }

                Spacer(Modifier.height(KagamiSpace.md))

                // Progress bar + factual metric
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (badge.unlocked) "получен" else "в процессе",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (badge.unlocked) colors.ok else colors.muted,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = badge.metricText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(kagamiCompactShape())
                            .background(colors.line.copy(alpha = 0.4f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(badge.progress.coerceIn(0.03f, 1f))
                                .height(4.dp)
                                .clip(kagamiCompactShape())
                                .background(if (badge.unlocked) tierAccent else colors.muted)
                        )
                    }
                }

                Spacer(Modifier.height(KagamiSpace.lg))

                KagamiSecondaryButton(
                    label = "Закрыть",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(KagamiSpace.md))
            }
        }
    }
}

@Composable
fun BadgeThumbnailTile(
    badge: KagamiBadge,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val shape = kagamiControlShape()
    val tierColor = badgeTierColor(badge.difficulty)

    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.panel)
            .border(
                width = 0.8.dp,
                color = if (badge.unlocked) tierColor.copy(alpha = 0.45f) else colors.line.copy(alpha = 0.35f),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Badge3DObject(
            badge = badge,
            rotX = 0f,
            rotY = 0f,
            size = 54.dp,
            showExtrusion = false
        )
        Text(
            text = badge.title,
            style = MaterialTheme.typography.labelSmall,
            color = if (badge.unlocked) colors.ink else colors.faint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Layered 3D sticker/medallion renderer:
 * - Renders stacked extrusion layers behind the front face offset opposite the tilt vector so
 *   the badge visibly exhibits physical thickness when rotated with a finger.
 * - Overlays a dynamic specular highlight moving across the surface with [rotX]/[rotY].
 */
@Composable
fun Badge3DObject(
    badge: KagamiBadge,
    rotX: Float,
    rotY: Float,
    size: Dp,
    showExtrusion: Boolean = true
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val tierColor = badgeTierColor(badge.difficulty)
    val shape = if (rounded) RoundedCornerShape(percent = 24) else RoundedCornerShape(0.dp)

    val customArt: ImageBitmap? = remember(badge.artAssetName) {
        runCatching {
            context.assets.open("badges/${badge.artAssetName}").use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()
    }

    val glyph = remember(badge.id) { badgeFallbackGlyph(badge.id) }
    val alphaMod = if (badge.unlocked) 1f else 0.42f

    Box(
        modifier = Modifier
            .size(size)
            .alpha(alphaMod)
            .graphicsLayer {
                rotationX = rotX
                rotationY = rotY
                cameraDistance = 14f * density
            },
        contentAlignment = Alignment.Center
    ) {
        // Extrusion thickness slices (visible depth when tilted)
        if (showExtrusion) {
            for (layer in 5 downTo 1) {
                val dx = (-rotY * 0.28f * layer).roundToInt()
                val dy = (rotX * 0.28f * layer).roundToInt()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset { IntOffset(dx, dy) }
                        .clip(shape)
                        .background(
                            if (badge.unlocked) {
                                tierColor.copy(alpha = 0.22f - layer * 0.025f)
                            } else {
                                colors.line.copy(alpha = 0.28f)
                            }
                        )
                )
            }
        }

        // Front face
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            colors.panelRaised,
                            colors.background
                        )
                    )
                )
                .border(
                    width = 1.4.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            tierColor.copy(alpha = 0.85f),
                            colors.ink.copy(alpha = 0.22f),
                            tierColor.copy(alpha = 0.40f)
                        )
                    ),
                    shape = shape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (customArt != null) {
                Image(
                    bitmap = customArt,
                    contentDescription = badge.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                KagamiGlyphIcon(
                    glyph = glyph,
                    color = colors.ink,
                    accentColor = tierColor,
                    size = size * 0.44f
                )
            }

            // Dynamic specular light sheen tracking the 3D tilt angle
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = this.size.width * (0.5f + (rotY / 55f))
                val cy = this.size.height * (0.38f - (rotX / 55f))
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (badge.unlocked) 0.24f else 0.08f),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = this.size.minDimension * 0.72f
                    )
                )
            }
        }
    }
}

@Composable
private fun DifficultySignalBars(
    difficulty: BadgeDifficulty,
    accent: Color
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Canvas(modifier = Modifier.size(width = 24.dp, height = 14.dp)) {
            val barW = size.width / 6.5f
            val gap = barW * 0.65f
            val r = if (rounded) CornerRadius(barW * 0.4f) else CornerRadius.Zero
            for (i in 0 until 4) {
                val frac = 0.34f + i * 0.22f
                val h = size.height * frac
                val active = (i + 1) <= difficulty.level
                drawRoundRect(
                    color = if (active) accent else colors.line.copy(alpha = 0.55f),
                    topLeft = Offset(i * (barW + gap), size.height - h),
                    size = Size(barW, h),
                    cornerRadius = r
                )
            }
        }
        Text(
            text = difficulty.labelRu,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun badgeTierColor(difficulty: BadgeDifficulty): Color {
    val colors = LocalKagamiColors.current
    return when (difficulty) {
        BadgeDifficulty.BASE -> colors.muted
        BadgeDifficulty.RARE -> colors.ok
        BadgeDifficulty.HARD -> colors.accent
        BadgeDifficulty.LEGEND -> colors.ink
    }
}

private fun badgeFallbackGlyph(id: String): KagamiGlyph = when (id) {
    "on_repeat" -> KagamiGlyph.REPEAT
    "max_volume" -> KagamiGlyph.VOLUME
    "night_soundtrack" -> KagamiGlyph.VINYL
    "dual_screen" -> KagamiGlyph.SYNC_LAN
    "night_owl" -> KagamiGlyph.MOON
    "deep_focus" -> KagamiGlyph.SPARK
    "collector" -> KagamiGlyph.HEART_FILLED
    "ten_k_steps" -> KagamiGlyph.FOOTSTEPS
    else -> KagamiGlyph.MIRROR
}
