package com.frequncer.app

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs

/**
 * The app's 20 colour schemes. Each has a dark and a light version, made from one hue for the
 * greys and one accent colour. The 6 drum colours (DrumType) stay the same in every scheme.
 */
data class Scheme(val name: String, val hue: Float, val sat: Float, val accent: Long)

val SCHEMES = listOf(
    Scheme("Amber night", 220f, .12f, 0xFFF0A13C), Scheme("Neon mint", 200f, .15f, 0xFF3EE6B0),
    Scheme("Synthwave", 270f, .25f, 0xFFFF4FD8), Scheme("Ocean", 210f, .30f, 0xFF3DA5FF),
    Scheme("Forest", 150f, .15f, 0xFF7BD88F), Scheme("Lava", 10f, .15f, 0xFFFF5A36),
    Scheme("Gold studio", 40f, .10f, 0xFFE8C547), Scheme("Ice", 195f, .20f, 0xFF7FE3FF),
    Scheme("Grape", 280f, .20f, 0xFFB48CFF), Scheme("Coral reef", 190f, .20f, 0xFFFF7A6B),
    Scheme("Matrix", 130f, .20f, 0xFF39FF6A), Scheme("Tape", 30f, .18f, 0xFFFF9F4A),
    Scheme("Cyber yellow", 60f, .08f, 0xFFF5E94B), Scheme("Rose", 340f, .15f, 0xFFFF6B9A),
    Scheme("Deep teal", 180f, .25f, 0xFF2EC4B6), Scheme("Monochrome", 0f, 0f, 0xFFE6E6E6),
    Scheme("Sunset", 20f, .20f, 0xFFFF8C42), Scheme("Arctic blue", 220f, .20f, 0xFF5B8CFF),
    Scheme("Lime lab", 90f, .10f, 0xFFB5F23D), Scheme("Red line", 0f, .06f, 0xFFFF3B3B),
)

/** Colours the Material scheme has no slot for. */
@Immutable
data class AppColors(
    val rail: Color,
    val railOn: Color,
    val surface2: Color,
    val muted: Color,
    val line: Color,
    val dark: Boolean,
)

val LocalAppColors = staticCompositionLocalOf {
    AppColors(Color(0xFF101216), Color(0xFF2A2416), Color(0xFF2A2F37), Color(0xFF9AA3AE), Color(0xFF262A31), true)
}

private fun hsl(h: Float, s: Float, l: Float): Color {
    val c = (1f - abs(2f * l - 1f)) * s
    val hp = ((h % 360f) + 360f) % 360f / 60f
    val x = c * (1f - abs(hp % 2f - 1f))
    val (r, g, b) = when {
        hp < 1f -> Triple(c, x, 0f)
        hp < 2f -> Triple(x, c, 0f)
        hp < 3f -> Triple(0f, c, x)
        hp < 4f -> Triple(0f, x, c)
        hp < 5f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val m = l - c / 2f
    return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f))
}

private fun hueOf(c: Color): Float {
    val max = maxOf(c.red, c.green, c.blue)
    val min = minOf(c.red, c.green, c.blue)
    val d = max - min
    if (d == 0f) return 0f
    val h = when (max) {
        c.red -> ((c.green - c.blue) / d) % 6f
        c.green -> (c.blue - c.red) / d + 2f
        else -> (c.red - c.green) / d + 4f
    }
    return (h * 60f + 360f) % 360f
}

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + .05f) / (minOf(la, lb) + .05f)
}

/** Darkens [c] until it can carry text in [bg]'s colour (4.5:1). */
private fun readableOn(c: Color, bg: Color): Color {
    var col = c
    var k = 1f
    while (contrast(col, bg) < 4.5f && k > .1f) {
        k -= .04f
        col = Color(c.red * k, c.green * k, c.blue * k)
    }
    return col
}

fun appColors(scheme: Scheme, dark: Boolean): Pair<ColorScheme, AppColors> {
    val h = scheme.hue
    val s = scheme.sat
    return if (dark) {
        val bg = hsl(h, s, .09f)
        val ac = Color(scheme.accent)
        val onAc = if (ac.luminance() > .3f) bg else Color.White
        darkColorScheme(
            primary = ac, onPrimary = onAc, secondary = ac, onSecondary = onAc,
            secondaryContainer = hsl(hueOf(ac), .35f, .20f), onSecondaryContainer = hsl(h, s * .4f, .94f),
            background = bg, onBackground = hsl(h, s * .4f, .94f),
            surface = bg, onSurface = hsl(h, s * .4f, .94f),
            surfaceVariant = hsl(h, s, .14f), onSurfaceVariant = hsl(h, s * .4f, .66f),
            surfaceContainer = hsl(h, s, .14f), surfaceContainerHigh = hsl(h, s, .19f),
            outline = hsl(h, s * .7f, .32f), outlineVariant = hsl(h, s, .16f),
        ) to AppColors(hsl(h, s, .06f), hsl(hueOf(ac), .35f, .14f), hsl(h, s, .19f), hsl(h, s * .4f, .66f), hsl(h, s, .16f), true)
    } else {
        val bg = hsl(h, s, .97f)
        val ac = readableOn(if (scheme.accent == 0xFFE6E6E6) Color(0xFF222222) else Color(scheme.accent), bg)
        lightColorScheme(
            primary = ac, onPrimary = bg, secondary = ac, onSecondary = bg,
            secondaryContainer = hsl(hueOf(ac), .5f, .90f), onSecondaryContainer = hsl(h, s * .5f, .10f),
            background = bg, onBackground = hsl(h, s * .5f, .10f),
            surface = bg, onSurface = hsl(h, s * .5f, .10f),
            surfaceVariant = hsl(h, s * .5f, .995f), onSurfaceVariant = hsl(h, s * .5f, .36f),
            surfaceContainer = hsl(h, s * .5f, .995f), surfaceContainerHigh = hsl(h, s, .91f),
            outline = hsl(h, s * .7f, .72f), outlineVariant = hsl(h, s, .86f),
        ) to AppColors(hsl(h, s, .93f), hsl(hueOf(ac), .5f, .90f), hsl(h, s, .91f), hsl(h, s * .5f, .36f), hsl(h, s, .86f), false)
    }
}

/** The chosen scheme and dark/light, kept between visits. */
class ThemePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("theme", Context.MODE_PRIVATE)
    var scheme: Int
        get() = prefs.getInt("scheme", 0).coerceIn(0, SCHEMES.size - 1)
        set(v) { prefs.edit().putInt("scheme", v).apply() }
    var dark: Boolean
        get() = prefs.getBoolean("dark", true)
        set(v) { prefs.edit().putBoolean("dark", v).apply() }
}
