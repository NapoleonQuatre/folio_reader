package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val FolioDarkColorScheme = darkColorScheme(
    primary = TerracottaPrimaryDark,
    onPrimary = TerracottaOnPrimaryDark,
    primaryContainer = TerracottaContainerDark,
    onPrimaryContainer = TerracottaOnContainerDark,
    secondary = OliveSecondaryDark,
    onSecondary = OliveOnSecondaryDark,
    secondaryContainer = OliveContainerDark,
    onSecondaryContainer = OliveOnContainerDark,
    tertiary = SageTertiaryDark,
    onTertiary = SageOnTertiaryDark,
    tertiaryContainer = SageContainerDark,
    onTertiaryContainer = SageOnContainerDark,
    background = EspressoBg,
    onBackground = EspressoOnBg,
    surface = EspressoBg,
    onSurface = EspressoOnBg,
    surfaceContainerLowest = EspressoSurfaceContainerLowest,
    surfaceContainerLow = EspressoSurfaceContainerLow,
    surfaceContainer = EspressoSurfaceContainer,
    surfaceContainerHigh = EspressoSurfaceContainerHigh,
    surfaceContainerHighest = EspressoSurfaceContainerHighest,
    outline = EspressoOutline,
    outlineVariant = EspressoOutlineVariant,
)

private val FolioLightColorScheme = lightColorScheme(
    primary = TerracottaPrimary,
    onPrimary = TerracottaOnPrimary,
    primaryContainer = TerracottaContainer,
    onPrimaryContainer = TerracottaOnContainer,
    secondary = OliveSecondary,
    onSecondary = OliveOnSecondary,
    secondaryContainer = OliveContainer,
    onSecondaryContainer = OliveOnContainer,
    tertiary = SageTertiary,
    onTertiary = SageOnTertiary,
    tertiaryContainer = SageContainer,
    onTertiaryContainer = SageOnContainer,
    background = ParchmentBg,
    onBackground = ParchmentOnBg,
    surface = ParchmentSurface,
    onSurface = ParchmentOnBg,
    surfaceContainerLowest = ParchmentSurfaceContainerLowest,
    surfaceContainerLow = ParchmentSurfaceContainerLow,
    surfaceContainer = ParchmentSurfaceContainer,
    surfaceContainerHigh = ParchmentSurfaceContainerHigh,
    surfaceContainerHighest = ParchmentSurfaceContainerHighest,
    outline = ParchmentOutline,
    outlineVariant = ParchmentOutlineVariant,
)

@Composable
fun FolioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> FolioDarkColorScheme
        else -> FolioLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = FolioTypography,
        shapes = FolioShapes,
        content = content,
    )
}
