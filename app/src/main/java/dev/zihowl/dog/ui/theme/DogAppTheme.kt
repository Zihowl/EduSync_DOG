package dev.zihowl.dog.ui.theme

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import dev.zihowl.dog.R

/**
 * Tema Compose unificado para la app DOG.
 *
 * Construye el [androidx.compose.material3.ColorScheme] a partir de los colores
 * declarados en `res/values/colors.xml` y `res/values-night/colors.xml`. Esto
 * mantiene la paleta consistente con el resto de la app (XML/Material Views)
 * y resuelve los problemas de contraste que ocurrían al usar `darkColorScheme()`
 * por defecto.
 */
@Composable
fun DogAppTheme(content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val isDark = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

    // colorResource resuelve automáticamente el qualifier -night, así que basta
    // con leer los recursos en orden y construir el scheme correspondiente.
    val primary = colorResource(R.color.primary)
    val onPrimary = colorResource(R.color.on_primary)
    val primaryContainer = colorResource(R.color.primary_container)
    val onPrimaryContainer = colorResource(R.color.on_primary_container)
    val secondary = colorResource(R.color.secondary)
    val onSecondary = colorResource(R.color.on_secondary)
    val secondaryContainer = colorResource(R.color.secondary_container)
    val onSecondaryContainer = colorResource(R.color.on_secondary_container)
    val tertiary = colorResource(R.color.tertiary)
    val onTertiary = colorResource(R.color.on_tertiary)
    val tertiaryContainer = colorResource(R.color.tertiary_container)
    val onTertiaryContainer = colorResource(R.color.on_tertiary_container)
    val background = colorResource(R.color.background)
    val onBackground = colorResource(R.color.on_background)
    val surface = colorResource(R.color.surface)
    val onSurface = colorResource(R.color.on_surface)
    val surfaceVariant = colorResource(R.color.surface_variant)
    val onSurfaceVariant = colorResource(R.color.on_surface_variant)
    val outline = colorResource(R.color.outline)
    val outlineVariant = colorResource(R.color.outline_variant)
    val error = colorResource(R.color.error)
    val onError = colorResource(R.color.on_error)
    val errorContainer = colorResource(R.color.error_container)
    val onErrorContainer = colorResource(R.color.on_error_container)

    val base = if (isDark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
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
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        outline = outline,
        outlineVariant = outlineVariant,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        surfaceContainerLowest = colorResource(R.color.surface_container_lowest),
        surfaceContainerLow = colorResource(R.color.surface_container_low),
        surfaceContainer = colorResource(R.color.surface_container),
        surfaceContainerHigh = colorResource(R.color.surface_container_high),
        surfaceContainerHighest = colorResource(R.color.surface_container_highest)
    )

    MaterialTheme(colorScheme = scheme, content = content)
}

/** Color utilitario para el estado "ahora" en líneas de tiempo. */
val ScheduleNowLineColor: Color = Color(0xFFEF4444)
