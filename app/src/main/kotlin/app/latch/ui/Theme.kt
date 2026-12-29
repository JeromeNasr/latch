package app.latch.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.latch.engine.Risk

/** Front-door colours: petrol paint, brass hardware, a stop-sign red kept for spam only. */
private val Light = lightColorScheme(
    primary = Color(0xFF0F4C5C), onPrimary = Color.White, primaryContainer = Color(0xFFCFE3E8), onPrimaryContainer = Color(0xFF08303B),
    secondary = Color(0xFF7A5A12), onSecondary = Color.White, secondaryContainer = Color(0xFFCFE3E8), onSecondaryContainer = Color(0xFF08303B),
    tertiary = Color(0xFF7A4A00), background = Color(0xFFEDF1F2), onBackground = Color(0xFF13242A), surface = Color(0xFFEDF1F2), onSurface = Color(0xFF13242A),
    surfaceVariant = Color(0xFFDCE4E6), onSurfaceVariant = Color(0xFF4A5C62), outline = Color(0xFF7A8B91), outlineVariant = Color(0xFFCBD5D8),
    error = Color(0xFFA3221B), onError = Color.White, errorContainer = Color(0xFFF7DAD6), onErrorContainer = Color(0xFF6E130E),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F9FA), surfaceContainer = Color(0xFFE3EAEC), surfaceContainerHigh = Color(0xFFF7F9FA), surfaceContainerHighest = Color(0xFFDCE4E6),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8CCBD9), onPrimary = Color(0xFF06323D), primaryContainer = Color(0xFF17495A), onPrimaryContainer = Color(0xFFD3EDF3),
    secondary = Color(0xFFE2B75C), onSecondary = Color(0xFF3A2900), secondaryContainer = Color(0xFF17495A), onSecondaryContainer = Color(0xFFD3EDF3),
    tertiary = Color(0xFFF0BA6A), background = Color(0xFF0F191D), onBackground = Color(0xFFE2EAEC), surface = Color(0xFF0F191D), onSurface = Color(0xFFE2EAEC),
    surfaceVariant = Color(0xFF24343A), onSurfaceVariant = Color(0xFFA9BBC1), outline = Color(0xFF7D9097), outlineVariant = Color(0xFF2C3E45),
    error = Color(0xFFFF9C90), onError = Color(0xFF5C0A05), errorContainer = Color(0xFF6B1A14), onErrorContainer = Color(0xFFFFDAD5),
    surfaceContainerLowest = Color(0xFF0A1215), surfaceContainerLow = Color(0xFF162227), surfaceContainer = Color(0xFF18262B), surfaceContainerHigh = Color(0xFF1E2D33), surfaceContainerHighest = Color(0xFF24343A),
)

private val Type = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(letterSpacing = 0.sp), bodyMedium = bodyMedium.copy(letterSpacing = 0.sp),
    )
}
/** Digits of equal width, so times and numbers line up down a list. */
val TextStyle.digits get() = copy(fontFeatureSettings = "tnum")

@Composable
fun LatchTheme(mode: Int = 0, content: @Composable () -> Unit) {
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(if (dark) Dark else Light, typography = Type) {
        Surface(color = MaterialTheme.colorScheme.background, content = content)
    }
}

private val Octagon = GenericShape { s, _ ->
    val c = s.width * 0.29f
    moveTo(c, 0f); lineTo(s.width - c, 0f); lineTo(s.width, c); lineTo(s.width, s.height - c)
    lineTo(s.width - c, s.height); lineTo(c, s.height); lineTo(0f, s.height - c); lineTo(0f, c); close()
}

/** Shape carries the meaning as well as colour: round for people you know, square for strangers, stop sign for spam. */
val Risk.shape: Shape get() = when (this) {
    Risk.TRUSTED, Risk.KNOWN -> CircleShape
    Risk.UNKNOWN, Risk.SUSPICIOUS -> RoundedCornerShape(12.dp)
    Risk.SPAM -> Octagon
}
val Risk.fill: Color @Composable get() = when (this) {
    Risk.SPAM -> MaterialTheme.colorScheme.error
    Risk.SUSPICIOUS -> MaterialTheme.colorScheme.tertiary
    Risk.UNKNOWN -> MaterialTheme.colorScheme.surfaceContainerHighest
    else -> MaterialTheme.colorScheme.primaryContainer
}
val Risk.ink: Color @Composable get() = when (this) {
    Risk.SPAM -> MaterialTheme.colorScheme.onError
    Risk.SUSPICIOUS -> MaterialTheme.colorScheme.background
    Risk.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.onPrimaryContainer
}
