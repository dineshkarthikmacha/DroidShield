package com.droidshield.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class SocSpacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val cardRadius: Dp = 14.dp,
    val pillRadius: Dp = 999.dp,
)

val LocalSocSpacing = staticCompositionLocalOf { SocSpacing() }
