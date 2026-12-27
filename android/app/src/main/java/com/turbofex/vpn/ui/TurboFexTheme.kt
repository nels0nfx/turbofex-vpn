package com.turbofex.vpn.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

val TurboNavy = Color(0xFF04101F)
val TurboNavyMid = Color(0xFF0A2038)
val TurboNavyLow = Color(0xFF071627)
val TurboCyan = Color(0xFF22D3EE)
val TurboGreen = Color(0xFF34D399)
val TurboAmber = Color(0xFFFBBF24)
val TurboRed = Color(0xFFF87171)
val TextMain = Color(0xFFE6F1FF)
val TextMuted = Color(0xFF8AA4C1)
val CardBg = Color(0xFF12263F)
val NavBg = Color(0xFF0A1B30)

val TurboBackgroundBrush: Brush = Brush.verticalGradient(listOf(TurboNavy, TurboNavyMid, TurboNavyLow))

private val TurboColorScheme = darkColorScheme(
    primary = TurboCyan,
    onPrimary = Color(0xFF04202B),
    secondary = TurboGreen,
    background = TurboNavy,
    surface = CardBg,
    onSurface = TextMain,
    onBackground = TextMain,
    error = TurboRed
)

@Composable
fun TurboFexTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TurboColorScheme, content = content)
}
