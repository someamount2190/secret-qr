package com.secretqr.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

/** Terminal-style dark palette (self-contained; no external font assets). */
object Clr {
    val Bg0     = Color(0xFF0B0F0C)
    val Bg1     = Color(0xFF121814)
    val Bg2     = Color(0xFF1A221C)
    val Bg4     = Color(0xFF26302A)
    val Border  = Color(0xFF2C3A30)
    val Green    = Color(0xFF19E68C)
    val Amber    = Color(0xFFE0A33A)
    val Red      = Color(0xFFE6534B)
    val RedMute  = Color(0xFF2A1715)
    val SelfBg   = Color(0xFF13261C)
    val SelfBord = Color(0xFF1E4030)
    val TextPri  = Color(0xFFE7EFE9)
    val TextSec  = Color(0xFFAFC2B6)
    val TextMute = Color(0xFF6F8377)
}

/** Monospace family — uses the platform monospace so no font files are bundled. */
val MonoFamily: FontFamily = FontFamily.Monospace

@Composable
fun SecretQRTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary    = Clr.Green,
            background  = Clr.Bg0,
            surface     = Clr.Bg1,
            onPrimary   = Clr.Bg0,
            onBackground = Clr.TextPri,
            onSurface   = Clr.TextPri,
        ),
        content = content,
    )
}
