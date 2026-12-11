package com.droidshield.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

private val DarkSocColorScheme = darkColorScheme(
    primary = SocCyan,
    onPrimary = SocNavyDeep,
    secondary = SocEmerald,
    onSecondary = SocNavyDeep,
    tertiary = SocAmber,
    error = SocCrimson,
    background = SocNavyDeep,
    onBackground = SocTextPrimary,
    surface = SocGraphite,
    onSurface = SocTextPrimary,
    surfaceVariant = SocSurfaceElevated,
    onSurfaceVariant = SocTextSecondary,
    outline = SocBorderSubtle,
)

private val LightSocColorScheme = lightColorScheme(
    primary = SocCyanMuted,
    onPrimary = SocLightSurface,
    secondary = SocEmerald,
    onSecondary = SocLightSurface,
    tertiary = SocAmber,
    error = SocCrimson,
    background = SocLightBg,
    onBackground = SocLightText,
    surface = SocLightSurface,
    onSurface = SocLightText,
    surfaceVariant = SocLightSurfaceVariant,
    onSurfaceVariant = SocLightTextMuted,
    outline = SocLightBorder,
)

@Composable
fun DroidShieldTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalSocSpacing provides SocSpacing()) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkSocColorScheme else LightSocColorScheme,
            typography = SocTypography,
            content = content,
        )
    }
}
