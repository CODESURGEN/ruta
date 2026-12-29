package dev.codesurgen.ruta

import android.content.Context
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes as M3Shapes
import androidx.compose.material3.Typography as M3Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class ThemeMode(val id: String, val label: String) {
    DARK("dark", "Dark"),
    LIGHT("light", "Light"),
    SYSTEM("system", "System");

    companion object {
        fun of(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: DARK
    }
}

object ThemePrefs {
    private const val PREFS = "companion"
    private const val KEY = "ui_theme_mode"

    fun get(context: Context): ThemeMode =
        runCatching {
            ThemeMode.of(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
        }.getOrDefault(ThemeMode.DARK)

    fun set(context: Context, mode: ThemeMode) {
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, mode.id).apply()
        }
    }
}

object RutaThemeState {
    var connected by androidx.compose.runtime.mutableStateOf(false)
    var brand by androidx.compose.runtime.mutableStateOf<Brand?>(null)
    var mode by androidx.compose.runtime.mutableStateOf(ThemeMode.DARK)
}

object RutaSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val screenMargin = 16.dp
    val cardPadding = 20.dp
    val cardGap = 12.dp
    val sectionGap = 28.dp
    val tileGap = 12.dp
    val minRowHeight = 56.dp
    val minTouchTarget = 48.dp
}

object RutaRadius {
    val hero = 24.dp
    val card = 20.dp
    val tile = 16.dp
    val chip = 10.dp
    val sheet = 24.dp
    val navBar = 20.dp
    val thumbnail = 14.dp
    val listOuter = 18.dp
    val listInner = 4.dp
}

val RutaM3Shapes = M3Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(RutaRadius.chip),
    medium = RoundedCornerShape(RutaRadius.thumbnail),
    large = RoundedCornerShape(RutaRadius.card),
    extraLarge = RoundedCornerShape(RutaRadius.hero)
)

val RutaM3Typography = M3Typography(
    displayLarge = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 56.sp,
        lineHeight = 56.sp,
        letterSpacing = (-0.02 * 56f).sp,
        fontFeatureSettings = "tnum"
    ),
    displayMedium = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 44.sp,
        lineHeight = 48.sp,
        letterSpacing = (-0.01 * 44f).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineMedium = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 32.sp,
        fontFeatureSettings = "tnum"
    ),
    titleLarge = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    titleSmall = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    ),
    labelMedium = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = ComposeTextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    )
)

@Immutable
data class RutaColors(
    val isDark: Boolean,
    val brandId: String,
    val background: Color,
    val surface: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    val inversePrimary: Color
) {
    val charging: Color get() = tertiary
    val chartGrid: Color get() = if (isDark) Color.White.copy(alpha = 0.12f) else outlineVariant

    fun batteryColor(percent: Double?): Color = when {
        percent == null -> outline
        percent < 25.0 -> error
        percent < 60.0 -> tertiary
        else -> primary
    }

    fun toM3Scheme(): ColorScheme = if (isDark) {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = background,
            onBackground = onSurface,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceContainerHigh,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = surfaceContainerLowest,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            outline = outline,
            outlineVariant = outlineVariant,
            error = error,
            onError = onError,
            errorContainer = errorContainer,
            onErrorContainer = onErrorContainer,
            inverseSurface = inverseSurface,
            inverseOnSurface = inverseOnSurface,
            inversePrimary = inversePrimary
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = background,
            onBackground = onSurface,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceContainerHigh,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = surfaceContainerLowest,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            outline = outline,
            outlineVariant = outlineVariant,
            error = error,
            onError = onError,
            errorContainer = errorContainer,
            onErrorContainer = onErrorContainer,
            inverseSurface = inverseSurface,
            inverseOnSurface = inverseOnSurface,
            inversePrimary = inversePrimary
        )
    }
}

val LocalRutaColors = staticCompositionLocalOf {
    paletteToColors(BrandThemeRegistry.RUTA_DEFAULT.id, BrandThemeRegistry.RUTA_DARK)
}

private fun paletteToColors(brandId: String, p: RutaPalette) = RutaColors(
    isDark = p.isDark,
    brandId = brandId,
    background = Color(p.background),
    surface = Color(p.surface),
    surfaceContainerLowest = Color(p.surfaceContainerLowest),
    surfaceContainerLow = Color(p.surfaceContainerLow),
    surfaceContainer = Color(p.surfaceContainer),
    surfaceContainerHigh = Color(p.surfaceContainerHigh),
    surfaceContainerHighest = Color(p.surfaceContainerHighest),
    onSurface = Color(p.onSurface),
    onSurfaceVariant = Color(p.onSurfaceVariant),
    outline = Color(p.outline),
    outlineVariant = Color(p.outlineVariant),
    primary = Color(p.primary),
    onPrimary = Color(p.onPrimary),
    primaryContainer = Color(p.primaryContainer),
    onPrimaryContainer = Color(p.onPrimaryContainer),
    secondary = Color(p.secondary),
    onSecondary = Color(p.onSecondary),
    secondaryContainer = Color(p.secondaryContainer),
    onSecondaryContainer = Color(p.onSecondaryContainer),
    tertiary = Color(p.tertiary),
    onTertiary = Color(p.onTertiary),
    tertiaryContainer = Color(p.tertiaryContainer),
    onTertiaryContainer = Color(p.onTertiaryContainer),
    warning = Color(p.warning),
    onWarning = Color(p.onWarning),
    warningContainer = Color(p.warningContainer),
    onWarningContainer = Color(p.onWarningContainer),
    error = Color(p.error),
    onError = Color(p.onError),
    errorContainer = Color(p.errorContainer),
    onErrorContainer = Color(p.onErrorContainer),
    inverseSurface = Color(p.inverseSurface),
    inverseOnSurface = Color(p.inverseOnSurface),
    inversePrimary = Color(p.inversePrimary)
)

/**
 * Returns the coherent cockpit palette for the active brand (or the graphite/ice-blue Ruta default
 * when disconnected) so neutral surfaces stay calm and consistent across devices and Android versions.
 */
fun resolvePaletteForContext(context: Context, spec: BrandThemeSpec, isDark: Boolean): RutaPalette {
    @Suppress("UNUSED_PARAMETER")
    val unused = context
    return if (isDark) spec.dark else spec.light
}

@Composable
fun RutaTheme(
    connected: Boolean,
    brand: Brand?,
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }
    val spec = remember(connected, brand) { BrandThemeRegistry.resolve(connected, brand) }
    val targetPalette = remember(spec.id, isDark) { resolvePaletteForContext(context, spec, isDark) }

    SideEffect {
        Theme.applyPalette(targetPalette, dynamic = false)
    }

    val target = remember(spec.id, targetPalette) { paletteToColors(spec.id, targetPalette) }
    val animEnabled = Motion.enabled()

    @Composable
    fun anim(c: Color): Color {
        val state by animateColorAsState(
            targetValue = c,
            animationSpec = if (animEnabled) tween(220, easing = FastOutSlowInEasing) else snap(),
            label = "rutaThemeColor"
        )
        return state
    }

    val animated = RutaColors(
        isDark = target.isDark,
        brandId = target.brandId,
        background = anim(target.background),
        surface = anim(target.surface),
        surfaceContainerLowest = anim(target.surfaceContainerLowest),
        surfaceContainerLow = anim(target.surfaceContainerLow),
        surfaceContainer = anim(target.surfaceContainer),
        surfaceContainerHigh = anim(target.surfaceContainerHigh),
        surfaceContainerHighest = anim(target.surfaceContainerHighest),
        onSurface = anim(target.onSurface),
        onSurfaceVariant = anim(target.onSurfaceVariant),
        outline = anim(target.outline),
        outlineVariant = anim(target.outlineVariant),
        primary = anim(target.primary),
        onPrimary = anim(target.onPrimary),
        primaryContainer = anim(target.primaryContainer),
        onPrimaryContainer = anim(target.onPrimaryContainer),
        secondary = anim(target.secondary),
        onSecondary = anim(target.onSecondary),
        secondaryContainer = anim(target.secondaryContainer),
        onSecondaryContainer = anim(target.onSecondaryContainer),
        tertiary = anim(target.tertiary),
        onTertiary = anim(target.onTertiary),
        tertiaryContainer = anim(target.tertiaryContainer),
        onTertiaryContainer = anim(target.onTertiaryContainer),
        warning = anim(target.warning),
        onWarning = anim(target.onWarning),
        warningContainer = anim(target.warningContainer),
        onWarningContainer = anim(target.onWarningContainer),
        error = anim(target.error),
        onError = anim(target.onError),
        errorContainer = anim(target.errorContainer),
        onErrorContainer = anim(target.onErrorContainer),
        inverseSurface = anim(target.inverseSurface),
        inverseOnSurface = anim(target.inverseOnSurface),
        inversePrimary = anim(target.inversePrimary)
    )

    CompositionLocalProvider(LocalRutaColors provides animated) {
        MaterialTheme(
            colorScheme = animated.toM3Scheme(),
            shapes = RutaM3Shapes,
            typography = RutaM3Typography,
            content = content
        )
    }
}
