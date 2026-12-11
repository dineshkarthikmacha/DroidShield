package com.droidshield.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SocBackground = Color(0xFF090D16)
val SocSurface = Color(0xFF111827)
val SocSurfaceVariant = Color(0xFF1A2333)
val SocCyan = Color(0xFF22D3EE)
val SocEmerald = Color(0xFF10B981)
val SocAmber = Color(0xFFF59E0B)
val SocCrimson = Color(0xFFEF4444)
val SocTextPrimary = Color(0xFFF3F4F6)
val SocTextMuted = Color(0xFF9CA3AF)

private val DroidShieldColorScheme = darkColorScheme(
    primary = SocCyan,
    onPrimary = Color(0xFF042F2E),
    secondary = SocEmerald,
    onSecondary = Color(0xFF022C22),
    tertiary = SocAmber,
    error = SocCrimson,
    background = SocBackground,
    onBackground = SocTextPrimary,
    surface = SocSurface,
    onSurface = SocTextPrimary,
    surfaceVariant = SocSurfaceVariant,
    onSurfaceVariant = SocTextMuted,
)

@Composable
fun DroidShieldTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DroidShieldColorScheme,
        content = content,
    )
}
