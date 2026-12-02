package cn.campus.library.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val light = lightColorScheme(
    primary = Color(0xFF306049),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7EAD8),
    onPrimaryContainer = Color(0xFF123826),
    secondary = Color(0xFF516354),
    secondaryContainer = Color(0xFFE4EDDE),
    onSecondaryContainer = Color(0xFF233729),
    tertiary = Color(0xFF725725),
    tertiaryContainer = Color(0xFFF4E8CF),
    onTertiaryContainer = Color(0xFF52370F),
    background = Color(0xFFF8F9F3),
    surface = Color(0xFFF8F9F3),
    surfaceContainer = Color(0xFFEFF2EA),
    surfaceContainerHigh = Color(0xFFE7ECE1),
    surfaceContainerLowest = Color.White,
    onSurface = Color(0xFF17231B),
    onBackground = Color(0xFF17231B),
    onSurfaceVariant = Color(0xFF526055),
    outline = Color(0xFF778577),
    outlineVariant = Color(0xFFD5DED1),
)

private val dark = darkColorScheme(
    primary = Color(0xFFA7D4B4),
    onPrimary = Color(0xFF133825),
    primaryContainer = Color(0xFF244D38),
    onPrimaryContainer = Color(0xFFD1EDD6),
    secondary = Color(0xFFB3C8B3),
    secondaryContainer = Color(0xFF384B3B),
    onSecondaryContainer = Color(0xFFD9EAD7),
    tertiary = Color(0xFFDEC28B),
    tertiaryContainer = Color(0xFF4E3D21),
    onTertiaryContainer = Color(0xFFFFE6B5),
    background = Color(0xFF141B16),
    surface = Color(0xFF141B16),
    surfaceContainer = Color(0xFF1D2820),
    surfaceContainerHigh = Color(0xFF27342A),
    surfaceContainerLowest = Color(0xFF101612),
    onSurface = Color(0xFFE4EDE3),
    onBackground = Color(0xFFE4EDE3),
    onSurfaceVariant = Color(0xFFC0CEC0),
    outline = Color(0xFF88968A),
    outlineVariant = Color(0xFF415147),
)

@Composable
fun LibraryTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)
}
