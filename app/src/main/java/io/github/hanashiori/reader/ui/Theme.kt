package io.github.hanashiori.reader.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val Cream = Color(0xFFFFFBF2)
val CreamDeep = Color(0xFFFFF5E6)
val Lavender = Color(0xFFE9E2F6)
val LavenderDeep = Color(0xFF6F5C9E)
val LavenderInk = Color(0xFF2D2A36)
val Peach = Color(0xFFFFE8DA)
val PeachDeep = Color(0xFFC77A57)
val Mint = Color(0xFFDEF4EA)
val MintDeep = Color(0xFF3F7D63)
val Ink = Color(0xFF2D2A36)
val InkMuted = Color(0xFF57505F)
val OutlineSoft = Color(0xFFD8D1E2)
val Danger = Color(0xFFA33A3A)

private val HanaColors = lightColorScheme(
    primary = LavenderDeep,
    onPrimary = Color.White,
    primaryContainer = Lavender,
    onPrimaryContainer = Ink,
    secondary = PeachDeep,
    onSecondary = Color.White,
    secondaryContainer = Peach,
    onSecondaryContainer = Ink,
    tertiary = MintDeep,
    onTertiary = Color.White,
    tertiaryContainer = Mint,
    onTertiaryContainer = Ink,
    background = Cream,
    onBackground = Ink,
    surface = Cream,
    onSurface = Ink,
    surfaceVariant = CreamDeep,
    onSurfaceVariant = InkMuted,
    outline = OutlineSoft,
    error = Danger,
    onError = Color.White,
)

private val HanaType = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 34.sp,
        lineHeight = 42.sp,
        letterSpacing = 0.5.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 25.sp,
        lineHeight = 33.sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 23.sp,
    ),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp),
)

private val HanaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(34.dp),
)

@Composable
fun HanaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HanaColors,
        typography = HanaType,
        shapes = HanaShapes,
        content = content,
    )
}
