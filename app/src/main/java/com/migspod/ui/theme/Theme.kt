package com.migspod.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF90CAF9),
    onPrimary = Color(0xFF003258),
    primaryContainer = Color(0xFF00497D),
    onPrimaryContainer = Color(0xFFD1E4FF),
    secondary = Color(0xFFBBC7DB),
    onSecondary = Color(0xFF253140),
    secondaryContainer = Color(0xFF3B4858),
    onSecondaryContainer = Color(0xFFD7E3F7),
    tertiary = Color(0xFFD6BEE4),
    onTertiary = Color(0xFF3B2948),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF43474E),
    onSurfaceVariant = Color(0xFFC3C6CF),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE2E2E9),
    error = Color(0xFFFFB4AB),
    outline = Color(0xFF8D9199),
)

// Every text takes its direction from its own first letter, not from the interface
// language: an English episode title inside an Arabic interface, or an Arabic title
// inside an English one, keeps its numbers and punctuation in the right place. The
// text still lines up on the side where the interface language starts.
private fun typography(align: TextAlign): Typography {
    fun TextStyle.placed() = copy(textDirection = TextDirection.Content, textAlign = align)
    return Typography().run {
        copy(
            displayLarge = displayLarge.placed(),
            displayMedium = displayMedium.placed(),
            displaySmall = displaySmall.placed(),
            headlineLarge = headlineLarge.placed(),
            headlineMedium = headlineMedium.placed(),
            headlineSmall = headlineSmall.placed(),
            titleLarge = titleLarge.placed(),
            titleMedium = titleMedium.placed(),
            titleSmall = titleSmall.placed(),
            bodyLarge = bodyLarge.placed(),
            bodyMedium = bodyMedium.placed(),
            bodySmall = bodySmall.placed(),
            labelLarge = labelLarge.placed(),
            labelMedium = labelMedium.placed(),
            labelSmall = labelSmall.placed(),
        )
    }
}

private val LeftToRightTypography = typography(TextAlign.Left)
private val RightToLeftTypography = typography(TextAlign.Right)

@Composable
fun BunnypodTheme(content: @Composable () -> Unit) {
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = if (rightToLeft) RightToLeftTypography else LeftToRightTypography,
        content = content
    )
}
