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
 * Four-colour theme architecture with two tonal modes:
 * - Vivid OLED palettes (inspired by Lane): pitch-black obsidian canvas, zero grey haze,
 *   razor-crisp white ink, and saturated luminous accents.
 * - Classic ikna palettes: calm editorial dark & grey surfaces.
 */
@Immutable
data class KagamiColors(
    val background: Color,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val ok: Color = Color(0xFF7CB88E),
    val danger: Color = Color(0xFFE17665),
    val vivid: Boolean = false
) {
    val panel: Color
        get() = if (vivid) {
            mixColor(mixColor(background, ink, 0.055f), accent, 0.025f)
        } else {
            mixColor(background, ink, 0.065f)
        }
    val panelRaised: Color
        get() = if (vivid) {
            mixColor(mixColor(background, ink, 0.10f), accent, 0.045f)
        } else {
            mixColor(background, ink, 0.11f)
        }
    val line: Color
        get() = if (vivid) {
            mixColor(background, ink, 0.20f)
        } else {
            mixColor(background, ink, 0.24f)
        }
    val faint: Color
        get() = if (vivid) {
            mixColor(background, ink, 0.34f)
        } else {
            mixColor(background, ink, 0.36f)
        }
}

data class KagamiPaletteSpec(
    val id: String,
    val nameRu: String,
    val dark: KagamiColors,
    val grey: KagamiColors,
    val vivid: Boolean = false
) {
    fun colors(useGrey: Boolean): KagamiColors = if (useGrey) grey else dark
}

/**
 * Curated palettes:
 * - First 6: juicy, zero-grey OLED palettes inspired by Lane's high-contrast pitch-black aesthetic.
 * - Next 12: classic calm editorial palettes ported from ikna.
 */
val KagamiPalettes: List<KagamiPaletteSpec> = listOf(
    // --- Vivid OLED palettes (zero greyness) ---
    KagamiPaletteSpec(
        id = "lane",
        nameRu = "Лейн",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF050507),
            ink = Color(0xFFFAFAFC),
            muted = Color(0xFF8F92A1),
            accent = Color(0xFFFF5E7E),
            ok = Color(0xFF30E58B),
            danger = Color(0xFFFF4B68),
            vivid = true
        ),
        grey = KagamiColors(
            background = Color(0xFF101015),
            ink = Color(0xFFFAFAFC),
            muted = Color(0xFF9A9DAE),
            accent = Color(0xFFFF6E8B),
            ok = Color(0xFF38EA93),
            danger = Color(0xFFFF5B76),
            vivid = true
        )
    ),
    KagamiPaletteSpec(
        id = "electric",
        nameRu = "Неон",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF04070D),
            ink = Color(0xFFF4F9FF),
            muted = Color(0xFF7E95B8),
            accent = Color(0xFF2ED0FF),
            ok = Color(0xFF2FE59B),
            danger = Color(0xFFFF5470),
            vivid = true
        ),
        grey = KagamiColors(
            background = Color(0xFF0E1420),
            ink = Color(0xFFF5FAFF),
            muted = Color(0xFF8FA6C7),
            accent = Color(0xFF4BD8FF),
            ok = Color(0xFF3BEA9F),
            danger = Color(0xFFFF647D),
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
        ),
        grey = KagamiColors(
            background = Color(0xFF0D1813),
            ink = Color(0xFFF4FFF9),
            muted = Color(0xFF89B5A0),
            accent = Color(0xFF3AEE93),
            ok = Color(0xFF3AEE93),
            danger = Color(0xFFFF6778),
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
        ),
        grey = KagamiColors(
            background = Color(0xFF130F1D),
            ink = Color(0xFFFAF6FF),
            muted = Color(0xFFA598C7),
            accent = Color(0xFFC285FF),
            ok = Color(0xFF38EA93),
            danger = Color(0xFFFF5F85),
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
        ),
        grey = KagamiColors(
            background = Color(0xFF17110C),
            ink = Color(0xFFFFFBF5),
            muted = Color(0xFFBA9F88),
            accent = Color(0xFFFF9A45),
            ok = Color(0xFF38EA93),
            danger = Color(0xFFFF5E6A),
            vivid = true
        )
    ),
    KagamiPaletteSpec(
        id = "crimson",
        nameRu = "Рубин",
        vivid = true,
        dark = KagamiColors(
            background = Color(0xFF0A0406),
            ink = Color(0xFFFFF5F7),
            muted = Color(0xFFAC828B),
            accent = Color(0xFFFF3B5C),
            ok = Color(0xFF30E58B),
            danger = Color(0xFFFF4D5A),
            vivid = true
        ),
        grey = KagamiColors(
            background = Color(0xFF190E11),
            ink = Color(0xFFFFF7F8),
            muted = Color(0xFFBA929B),
            accent = Color(0xFFFF526F),
            ok = Color(0xFF38EA93),
            danger = Color(0xFFFF5D69),
            vivid = true
        )
    ),

    // --- Classic calm palettes from ikna ---
    KagamiPaletteSpec(
        id = "neutral",
        nameRu = "Кофе",
        dark = KagamiColors(Color(0xFF1E1D1A), Color(0xFFE6E1D6), Color(0xFF9D968A), Color(0xFFD97757)),
        grey = KagamiColors(Color(0xFF2B2926), Color(0xFFEBE6DC), Color(0xFFABA498), Color(0xFFE28566))
    ),
    KagamiPaletteSpec(
        id = "ink",
        nameRu = "Чернила",
        dark = KagamiColors(Color(0xFF141926), Color(0xFFDDE3EE), Color(0xFF8895AC), Color(0xFFE38D76)),
        grey = KagamiColors(Color(0xFF272933), Color(0xFFDFE5F0), Color(0xFF9BA7BC), Color(0xFFEC9A84))
    ),
    KagamiPaletteSpec(
        id = "library",
        nameRu = "Библиотека",
        dark = KagamiColors(Color(0xFF141C17), Color(0xFFDFE6DC), Color(0xFF889B8E), Color(0xFFD7B26E)),
        grey = KagamiColors(Color(0xFF222C26), Color(0xFFE0E8E2), Color(0xFF98AB9E), Color(0xFFE2BE7A))
    ),
    KagamiPaletteSpec(
        id = "ember",
        nameRu = "Уголь",
        dark = KagamiColors(Color(0xFF1E1612), Color(0xFFE9DFD4), Color(0xFF9E8A7C), Color(0xFFDE7E57)),
        grey = KagamiColors(Color(0xFF2D2521), Color(0xFFEAE1D8), Color(0xFFAA998D), Color(0xFFE88E68))
    ),
    KagamiPaletteSpec(
        id = "plum",
        nameRu = "Слива",
        dark = KagamiColors(Color(0xFF1B1522), Color(0xFFE5DFEB), Color(0xFF94889F), Color(0xFF72C5A8)),
        grey = KagamiColors(Color(0xFF2B2531), Color(0xFFE7E0EE), Color(0xFFA396B0), Color(0xFF82D1B5))
    ),
    KagamiPaletteSpec(
        id = "rose",
        nameRu = "Роза",
        dark = KagamiColors(Color(0xFF1F151B), Color(0xFFECE0E6), Color(0xFFA48895), Color(0xFFDF8AB0)),
        grey = KagamiColors(Color(0xFF2F242A), Color(0xFFECE1E7), Color(0xFFB096A2), Color(0xFFEA98BC))
    ),
    KagamiPaletteSpec(
        id = "frost",
        nameRu = "Иней",
        dark = KagamiColors(Color(0xFF181F2D), Color(0xFFD5DFEE), Color(0xFF8E9EB8), Color(0xFF74B2B8)),
        grey = KagamiColors(Color(0xFF2A2C35), Color(0xFFDAE3F0), Color(0xFF9AA8BF), Color(0xFF84C2C8))
    ),
    KagamiPaletteSpec(
        id = "phosphor",
        nameRu = "Фосфор",
        dark = KagamiColors(Color(0xFF111A14), Color(0xFFCBE8D4), Color(0xFF7EA88C), Color(0xFF6EC98E)),
        grey = KagamiColors(Color(0xFF202A24), Color(0xFFD2ECDA), Color(0xFF8EB39A), Color(0xFF7ED49C))
    ),
    KagamiPaletteSpec(
        id = "zero",
        nameRu = "Ноль",
        dark = KagamiColors(Color(0xFF121212), Color(0xFFE2E2E2), Color(0xFF969696), Color(0xFFC8C8C8)),
        grey = KagamiColors(Color(0xFF262626), Color(0xFFE5E5E5), Color(0xFFA2A2A2), Color(0xFFD2D2D2))
    ),
    KagamiPaletteSpec(
        id = "ultraviolet",
        nameRu = "Ультрафиолет",
        dark = KagamiColors(Color(0xFF181426), Color(0xFFE6DFF2), Color(0xFF9A8DB5), Color(0xFFB494E8)),
        grey = KagamiColors(Color(0xFF282632), Color(0xFFE8E1F4), Color(0xFFA497BC), Color(0xFFC1A3F0))
    ),
    KagamiPaletteSpec(
        id = "lagoon",
        nameRu = "Лагуна",
        dark = KagamiColors(Color(0xFF111E1D), Color(0xFFD9ECE8), Color(0xFF85A39E), Color(0xFF75C8B5)),
        grey = KagamiColors(Color(0xFF212A2C), Color(0xFFDCEEEB), Color(0xFF92ABA7), Color(0xFF84D4C1))
    ),
    KagamiPaletteSpec(
        id = "cobalt",
        nameRu = "Мох",
        dark = KagamiColors(Color(0xFF161B15), Color(0xFFE1E8DC), Color(0xFF8F9D89), Color(0xFFA7C97E)),
        grey = KagamiColors(Color(0xFF222621), Color(0xFFE4EBDF), Color(0xFF9CA997), Color(0xFFB3D38A))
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
        fontFamily = PlexMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    ),
    labelMedium = TextStyle(
        fontFamily = PlexMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontFamily = PlexMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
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
        vivid = target.vivid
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
