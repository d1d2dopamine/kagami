package dev.kagami.telemetry.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kagami.telemetry.R
import dev.kagami.telemetry.data.prefs.DEFAULT_PALETTE_ID
import dev.kagami.telemetry.data.prefs.KagamiSettings

/**
 * Strict 4dp spacing scale ported from ikna's Metrics.kt.
 */
object KagamiSpace {
    val hair = 1.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 20.dp
    val xl = 32.dp
    val xxl = 44.dp

    val edge = 20.dp
    val touchTarget = 44.dp
}

private fun mixColor(a: Color, b: Color, t: Float): Color = Color(
    red = (a.red + (b.red - a.red) * t).coerceIn(0f, 1f),
    green = (a.green + (b.green - a.green) * t).coerceIn(0f, 1f),
    blue = (a.blue + (b.blue - a.blue) * t).coerceIn(0f, 1f),
    alpha = 1f
)

/**
 * Pure OLED color architecture (zero grey washout):
 * - Primary theme ("Тёмная"): authentic Lane pitch-black obsidian canvas + crisp pure white ink & surfaces.
 * - Saturated OLED themes: deep pitch-black obsidian + vibrant accent chroma with zero muddy grey.
 */
@Immutable
data class KagamiColors(
    val background: Color,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val ok: Color = Color(0xFF30E58B),
    val danger: Color = Color(0xFFFF4B68),
    val vivid: Boolean = true,
    val monochrome: Boolean = false
) {
    val panel: Color
        get() = if (monochrome) {
            mixColor(background, ink, 0.06f)
        } else {
            mixColor(mixColor(background, ink, 0.055f), accent, 0.025f)
        }
    val panelRaised: Color
        get() = if (monochrome) {
            mixColor(background, ink, 0.11f)
        } else {
            mixColor(mixColor(background, ink, 0.10f), accent, 0.045f)
        }
    val line: Color
        get() = mixColor(background, ink, 0.19f)
    val faint: Color
        get() = mixColor(background, ink, 0.56f)
}

data class KagamiPaletteSpec(
    val id: String,
    val nameRu: String,
    val dark: KagamiColors,
    val grey: KagamiColors = dark,
    val vivid: Boolean = true
) {
    fun colors(@Suppress("UNUSED_PARAMETER") useGrey: Boolean = false): KagamiColors = dark
}

/**
 * 6 pure-OLED palettes (zero grey/muted themes).
 * Default ("lane" / "Тёмная") matches Lane's pitch-black & pure-white monochrome aesthetic.
 */
val KagamiPalettes: List<KagamiPaletteSpec> = listOf(
    KagamiPaletteSpec(
        id = "lane",
        nameRu = "Тёмная",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF050507),
            ink = Color(0xFFFFFFFF),
            muted = Color(0xFF8E909C),
            accent = Color(0xFFFFFFFF),
            ok = Color(0xFF30E58B),
            danger = Color(0xFFFF4B68),
            vivid = true,
            monochrome = true
        )
    ),
    KagamiPaletteSpec(
        id = "coral",
        nameRu = "Коралл",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF060407),
            ink = Color(0xFFFFFFFF),
            muted = Color(0xFF968E9B),
            accent = Color(0xFFFF5E7E),
            ok = Color(0xFF30E58B),
            danger = Color(0xFFFF4B68),
            vivid = true
        )
    ),
    KagamiPaletteSpec(
        id = "electric",
        nameRu = "Неон",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF04070D),
            ink = Color(0xFFF5FAFF),
            muted = Color(0xFF7E95B8),
            accent = Color(0xFF2ED0FF),
            ok = Color(0xFF2FE59B),
            danger = Color(0xFFFF5470),
            vivid = true
        )
    ),
    KagamiPaletteSpec(
        id = "emerald",
        nameRu = "Изумруд",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF040907),
            ink = Color(0xFFF3FFF8),
            muted = Color(0xFF78A690),
            accent = Color(0xFF22E584),
            ok = Color(0xFF22E584),
            danger = Color(0xFFFF576B),
            vivid = true
        )
    ),
    KagamiPaletteSpec(
        id = "plasma",
        nameRu = "Плазма",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF07050C),
            ink = Color(0xFFF9F5FF),
            muted = Color(0xFF9688B8),
            accent = Color(0xFFB46EFF),
            ok = Color(0xFF30E58B),
            danger = Color(0xFFFF4E78),
            vivid = true
        )
    ),
    KagamiPaletteSpec(
        id = "solar",
        nameRu = "Янтарь",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF090604),
            ink = Color(0xFFFFF9F2),
            muted = Color(0xFFAC927A),
            accent = Color(0xFFFF8A2B),
            ok = Color(0xFF30E58B),
            danger = Color(0xFFFF4E5B),
            vivid = true
        )
    )
)

fun kagamiPaletteSpec(id: String): KagamiPaletteSpec =
    KagamiPalettes.firstOrNull { it.id == id }
        ?: KagamiPalettes.first { it.id == DEFAULT_PALETTE_ID }

val DefaultKagamiColors: KagamiColors = kagamiPaletteSpec(DEFAULT_PALETTE_ID).dark

val LocalKagamiColors = staticCompositionLocalOf { DefaultKagamiColors }
val LocalKagamiRounded = staticCompositionLocalOf { true }

private val SquareShape = RoundedCornerShape(0.dp)
private val Rounded4 = RoundedCornerShape(4.dp)
private val Rounded6 = RoundedCornerShape(6.dp)
private val Rounded8 = RoundedCornerShape(8.dp)
private val Rounded12 = RoundedCornerShape(12.dp)

@Composable
fun kagamiCompactShape(): Shape = if (LocalKagamiRounded.current) Rounded6 else SquareShape

@Composable
fun kagamiControlShape(): Shape = if (LocalKagamiRounded.current) Rounded8 else SquareShape

@Composable
fun kagamiCardShape(): Shape = if (LocalKagamiRounded.current) Rounded12 else SquareShape

private val GeologicaFamily = FontFamily(
    Font(R.font.geologica_regular, FontWeight.Normal),
    Font(R.font.geologica_medium, FontWeight.Medium),
    Font(R.font.geologica_semibold, FontWeight.SemiBold)
)

val PlexMonoFamily = FontFamily(
    Font(R.font.ibm_plex_mono_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_mono_semibold, FontWeight.SemiBold)
)

private val KagamiTypography = Typography(
    displayMedium = TextStyle(
        fontFamily = PlexMonoFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 38.sp,
        lineHeight = 44.sp,
        letterSpacing = (-0.8).sp,
        fontFeatureSettings = "tnum"
    ),
    displaySmall = TextStyle(
        fontFamily = PlexMonoFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineMedium = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 19.sp,
        lineHeight = 25.sp
    ),
    titleLarge = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 17.sp,
        lineHeight = 23.sp
    ),
    titleMedium = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    titleSmall = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 19.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    ),
    labelMedium = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontFamily = GeologicaFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    )
)

@Composable
fun KagamiTheme(
    settings: KagamiSettings = KagamiSettings(),
    content: @Composable () -> Unit
) {
    val target = remember(settings.paletteId, settings.useGreyLighting) {
        kagamiPaletteSpec(settings.paletteId).colors(settings.useGreyLighting)
    }
    val animSpec = remember { tween<Color>(durationMillis = 160, easing = FastOutSlowInEasing) }
    val bg by animateColorAsState(target.background, animSpec, label = "kagami-bg")
    val ink by animateColorAsState(target.ink, animSpec, label = "kagami-ink")
    val muted by animateColorAsState(target.muted, animSpec, label = "kagami-muted")
    val accent by animateColorAsState(target.accent, animSpec, label = "kagami-accent")
    val ok by animateColorAsState(target.ok, animSpec, label = "kagami-ok")
    val danger by animateColorAsState(target.danger, animSpec, label = "kagami-danger")

    val palette = KagamiColors(
        background = bg,
        ink = ink,
        muted = muted,
        accent = accent,
        ok = ok,
        danger = danger,
        vivid = target.vivid,
        monochrome = target.monochrome
    )

    val scheme = remember(palette) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.background,
            secondary = palette.ok,
            onSecondary = palette.background,
            background = palette.background,
            onBackground = palette.ink,
            surface = palette.panel,
            onSurface = palette.ink,
            surfaceVariant = palette.panelRaised,
            onSurfaceVariant = palette.muted,
            outline = palette.line,
            outlineVariant = palette.line,
            error = palette.danger,
            onError = palette.background
        )
    }

    val shapes = remember(settings.roundedCorners) {
        if (settings.roundedCorners) {
            Shapes(
                extraSmall = Rounded4,
                small = Rounded6,
                medium = Rounded8,
                large = Rounded12,
                extraLarge = Rounded12
            )
        } else {
            Shapes(
                extraSmall = SquareShape,
                small = SquareShape,
                medium = SquareShape,
                large = SquareShape,
                extraLarge = SquareShape
            )
        }
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = KagamiTypography,
        shapes = shapes
    ) {
        CompositionLocalProvider(
            LocalContentColor provides palette.ink,
            LocalKagamiColors provides palette,
            LocalKagamiRounded provides settings.roundedCorners
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background)
            ) {
                content()
            }
        }
    }
}
