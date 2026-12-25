package pk.savte.field.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import pk.savte.field.R
import pk.savte.field.domain.model.SightingStatus

/**
 * The palette comes from a road at night: asphalt surfaces, sodium-lamp amber, road-paint white.
 * Amber means exactly one thing, "time is running", so it is never used as decoration.
 */
@Immutable
data class FieldColors(
    val dark: Boolean,
    val road: Color,
    val surface: Color,
    val raised: Color,
    val line: Color,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val time: Color,
    val timeSoft: Color,
    val onTime: Color,
    val confirm: Color,
    val reject: Color,
    val flag: Color,
    val onVerdict: Color,
    val mapLand: Color,
    val mapRoad: Color,
    val mapMinor: Color,
    val mapWater: Color,
    val mapPark: Color,
) {
    fun of(status: SightingStatus) = when (status) {
        SightingStatus.PENDING -> accent
        SightingStatus.CONFIRMED -> confirm
        SightingStatus.REJECTED -> reject
        SightingStatus.FLAGGED -> flag
    }
}

private val Night = FieldColors(
    dark = true,
    road = Color(0xFF0D1A20), surface = Color(0xFF14252D), raised = Color(0xFF1C323C), line = Color(0xFF29434F),
    ink = Color(0xFFEAF1F0), muted = Color(0xFF93AAB1), accent = Color(0xFF7CD0E0), onAccent = Color(0xFF06252D),
    time = Color(0xFFFFB238), timeSoft = Color(0x33FFB238), onTime = Color(0xFF2E1C00),
    confirm = Color(0xFF55CFA0), reject = Color(0xFFFF7A68), flag = Color(0xFFBFA7F5), onVerdict = Color(0xFF07171C),
    mapLand = Color(0xFF0F1E25), mapRoad = Color(0xFF34505D), mapMinor = Color(0xFF1D333D), mapWater = Color(0xFF123846), mapPark = Color(0xFF15302B),
)

private val Day = FieldColors(
    dark = false,
    road = Color(0xFFE9EEEE), surface = Color(0xFFFBFCFC), raised = Color(0xFFFFFFFF), line = Color(0xFFCBD7D9),
    ink = Color(0xFF10262E), muted = Color(0xFF50676F), accent = Color(0xFF0E6478), onAccent = Color(0xFFFFFFFF),
    time = Color(0xFFB36A00), timeSoft = Color(0x26D98A0B), onTime = Color(0xFFFFFFFF),
    confirm = Color(0xFF12734F), reject = Color(0xFFB8392A), flag = Color(0xFF6744B5), onVerdict = Color(0xFFFFFFFF),
    mapLand = Color(0xFFE4EAE9), mapRoad = Color(0xFFFFFFFF), mapMinor = Color(0xFFF3F6F6), mapWater = Color(0xFFBBD9E2), mapPark = Color(0xFFCFE2D0),
)

/** Barlow was drawn after highway signs and number plates, which is what this app is about. */
val Barlow = FontFamily(
    Font(R.font.barlow_400, FontWeight.Normal), Font(R.font.barlow_500, FontWeight.Medium),
    Font(R.font.barlow_600, FontWeight.SemiBold), Font(R.font.barlow_700, FontWeight.Bold),
)
val BarlowCondensed = FontFamily(
    Font(R.font.barlow_condensed_500, FontWeight.Medium), Font(R.font.barlow_condensed_600, FontWeight.SemiBold), Font(R.font.barlow_condensed_700, FontWeight.Bold),
)

private const val TABULAR = "tnum"
private fun body(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Barlow, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)
private fun sign(size: Int, line: Int, weight: FontWeight = FontWeight.SemiBold) =
    TextStyle(fontFamily = BarlowCondensed, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, fontFeatureSettings = TABULAR)

private val FieldType = Typography(
    displayLarge = sign(56, 58), displayMedium = sign(44, 46), displaySmall = sign(36, 40),
    headlineLarge = sign(32, 36), headlineMedium = sign(28, 32), headlineSmall = sign(24, 28),
    titleLarge = body(20, 26, FontWeight.SemiBold), titleMedium = body(17, 23, FontWeight.SemiBold), titleSmall = body(15, 20, FontWeight.SemiBold),
    bodyLarge = body(17, 25), bodyMedium = body(15, 21), bodySmall = body(13, 18),
    labelLarge = body(16, 20, FontWeight.SemiBold), labelMedium = body(14, 18, FontWeight.Medium), labelSmall = body(12, 16, FontWeight.Medium),
)

/** For countdowns, distances and times: digits keep one width, so nothing jitters while counting. */
fun TextStyle.steady() = copy(fontFeatureSettings = TABULAR)

val PlateStyle = TextStyle(fontFamily = BarlowCondensed, fontWeight = FontWeight.Bold, letterSpacing = 0.04.em, fontFeatureSettings = TABULAR)

private val FieldShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(24.dp),
)

private val LocalFieldColors = staticCompositionLocalOf { Night }

object Field {
    val colors: FieldColors @Composable get() = LocalFieldColors.current
    val type: Typography @Composable get() = MaterialTheme.typography
}

enum class ThemeChoice(val label: String) { SYSTEM("Match phone"), LIGHT("Day"), DARK("Night") }

@Composable
fun FieldTheme(choice: ThemeChoice = ThemeChoice.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (choice) {
        ThemeChoice.SYSTEM -> isSystemInDarkTheme()
        ThemeChoice.LIGHT -> false
        ThemeChoice.DARK -> true
    }
    val c = if (dark) Night else Day
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.raised, onPrimaryContainer = c.ink,
        secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.accent.copy(alpha = 0.16f), onSecondaryContainer = c.ink,
        tertiary = c.time, onTertiary = c.onTime, background = c.road, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.raised, onSurfaceVariant = c.muted, surfaceTint = c.surface, outline = c.line, outlineVariant = c.line,
        error = c.reject, onError = c.onVerdict, inverseSurface = c.ink, inverseOnSurface = c.road, inversePrimary = if (dark) Day.accent else Night.accent,
        surfaceContainerLowest = c.road, surfaceContainerLow = c.surface, surfaceContainer = c.surface, surfaceContainerHigh = c.raised, surfaceContainerHighest = c.raised,
    )
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            (view.context as? Activity)?.window?.let {
                WindowCompat.getInsetsController(it, view).run {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }
    CompositionLocalProvider(LocalFieldColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = FieldType, shapes = FieldShapes, content = content)
    }
}
