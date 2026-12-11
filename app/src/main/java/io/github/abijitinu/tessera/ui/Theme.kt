// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Night = Color(0xFF14121F)
val Panel = Color(0xFF262238)
val Cream = Color(0xFFF4EBD0)
val Muted = Color(0xFFA79FBD)
val Coral = Color(0xFFFF6B5E)

private val mono = TextStyle(fontFamily = FontFamily.Monospace, color = Cream)

@Composable
fun TesseraTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Coral, onPrimary = Night,
        background = Night, onBackground = Cream,
        surface = Night, onSurface = Cream,
        inverseSurface = Cream, inverseOnSurface = Night,
    ),
    typography = Typography(
        headlineSmall = mono.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
        bodyLarge = mono.copy(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = mono.copy(fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = mono.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
        labelMedium = mono.copy(fontSize = 13.sp),
    ),
    content = content,
)
