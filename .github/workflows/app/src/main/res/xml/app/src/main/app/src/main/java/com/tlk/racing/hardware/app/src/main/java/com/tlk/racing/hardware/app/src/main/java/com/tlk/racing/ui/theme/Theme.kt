package com.tlk.racing.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val TlkVoidBlack = Color(0xFF05080F)
val TlkDeepNavy = Color(0xFF0B1221)
val TlkSlateCard = Color(0xFF111B2E)
val TlkSteelBorder = Color(0xFF1E2D47)
val TlkMetallicGrey = Color(0xFF64748B)
val TlkBluePrimary = Color(0xFF1D4ED8)
val TlkBlueElectric = Color(0xFF2563EB)
val TlkCyanGlow = Color(0xFF38BDF8)
val TlkTextLight = Color(0xFFF1F5F9)
val TlkTextMuted = Color(0xFF94A3B8)
val TlkSuccess = Color(0xFF10B981)
val TlkWarning = Color(0xFFF59E0B)
val TlkDanger = Color(0xFFEF4444)

private val DarkScheme = darkColorScheme(
    primary = TlkBlueElectric,
    secondary = TlkCyanGlow,
    background = TlkVoidBlack,
    surface = TlkDeepNavy,
    onPrimary = Color.White,
    onBackground = TlkTextLight,
    onSurface = TlkTextLight
)

@Composable
fun TlkRacingTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}

@Composable
fun PremiumGlowCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    glowActive: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val borderBrush = if (glowActive) {
        Brush.linearGradient(listOf(TlkCyanGlow, TlkBlueElectric, TlkSteelBorder))
    } else {
        Brush.linearGradient(listOf(TlkBlueElectric.copy(alpha = 0.35f), TlkSteelBorder, TlkMetallicGrey.copy(alpha = 0.25f)))
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = if (glowActive) 12.dp else 6.dp,
                shape = shape,
                ambientColor = TlkCyanGlow.copy(alpha = 0.35f),
                spotColor = TlkBlueElectric.copy(alpha = 0.45f)
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(TlkSlateCard, TlkDeepNavy)
                )
            )
            .border(1.dp, borderBrush, shape),
        content = content
    )
}
