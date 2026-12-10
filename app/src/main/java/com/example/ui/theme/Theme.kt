package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = PortalPrimaryDark,
    onPrimary = Color.White,
    primaryContainer = PortalPrimaryContainerDark,
    onPrimaryContainer = PortalOnPrimaryContainerDark,
    secondary = PortalPrimary,
    onSecondary = Color.White,
    background = PortalDark,
    onBackground = PortalTextDark,
    surface = PortalDarkElevated,
    onSurface = PortalTextDark,
    surfaceVariant = PortalDarkSurfaceVariant,
    onSurfaceVariant = PortalMutedDark,
    outline = PortalOutlineDark,
    error = PortalErrorDark,
    onError = PortalDark
)

private val LightColorScheme = lightColorScheme(
    primary = PortalPrimary,
    onPrimary = Color.White,
    primaryContainer = PortalPrimaryContainerLight,
    onPrimaryContainer = PortalOnPrimaryContainerLight,
    secondary = PortalDark,
    onSecondary = Color.White,
    background = PortalBackgroundLight,
    onBackground = PortalTextLight,
    surface = PortalCardLight,
    onSurface = PortalTextLight,
    surfaceVariant = Color(0xFFE7EDF3),
    onSurfaceVariant = PortalMutedLight,
    outline = PortalOutlineLight,
    error = PortalErrorLight,
    onError = Color.White
)

@Composable
fun DocumentPortalTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        content = content
    )
}
