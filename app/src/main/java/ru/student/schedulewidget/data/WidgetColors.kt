package ru.student.schedulewidget.data

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import androidx.core.graphics.ColorUtils
import java.util.Locale

data class WidgetPalette(
    val accent: Int,
    val surface: Int,
    val pill: Int,
    val heading: Int,
    val surfaceText: Int,
    val pillText: Int,
    val pillSecondaryText: Int,
    val eventDateText: Int,
)

object WidgetColors {
    private val fallbackWallpaper = Color.parseColor(WidgetTheme.GREEN.colorHex)
    private val surfaceBase = Color.parseColor("#F4F7F1")
    private val pillBase = Color.WHITE
    private val darkText = Color.parseColor("#1B211A")

    fun resolve(context: Context, config: ScheduleConfig): WidgetPalette {
        val wallpaper = wallpaperColor(context)
        val automatic = config.theme == WidgetTheme.AUTO
        val accent = if (automatic) {
            ColorUtils.blendARGB(wallpaper, Color.BLACK, 0.25f)
        } else {
            Color.parseColor(config.theme.colorHex)
        }
        val themeSurface = if (automatic) autoSurface(wallpaper) else Color.parseColor(config.theme.surfaceHex!!)
        val themePill = if (automatic) autoPill(wallpaper) else Color.parseColor(config.theme.pillHex!!)
        val surface = parseHex(config.surfaceColorHex) ?: themeSurface
        val pill = parseHex(config.pillColorHex) ?: themePill
        val pillText = contrastingText(pill)
        val heading = ColorUtils.blendARGB(Color.WHITE, accent, 0.25f)
        val headingText = if (ColorUtils.calculateContrast(accent, heading) >= 4.5) {
            accent
        } else {
            contrastingText(heading)
        }
        val secondaryCandidate = ColorUtils.blendARGB(pillText, pill, 0.16f)
        val secondary = if (ColorUtils.calculateContrast(secondaryCandidate, pill) >= 3.0) {
            secondaryCandidate
        } else {
            pillText
        }
        return WidgetPalette(
            accent = accent,
            surface = surface,
            pill = pill,
            heading = heading,
            surfaceText = contrastingText(surface),
            pillText = pillText,
            pillSecondaryText = secondary,
            eventDateText = headingText,
        )
    }

    fun automaticSurfaceColor(context: Context): Int = autoSurface(wallpaperColor(context))

    fun defaultPillColor(): Int = Color.parseColor(WidgetTheme.GREEN.pillHex!!)

    fun parseHex(value: String?): Int? {
        if (value == null || !value.matches(Regex("#[0-9A-Fa-f]{6}"))) return null
        return runCatching { Color.parseColor(value) }.getOrNull()
    }

    fun toHex(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

    private fun autoSurface(wallpaper: Int): Int =
        ColorUtils.blendARGB(surfaceBase, wallpaper, 0.22f)

    private fun autoPill(wallpaper: Int): Int =
        ColorUtils.blendARGB(pillBase, wallpaper, 0.08f)

    private fun wallpaperColor(context: Context): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching {
                WallpaperManager.getInstance(context)
                    .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                    ?.primaryColor
                    ?.toArgb()
            }.getOrNull()?.let { return it }
        }
        return fallbackWallpaper
    }

    private fun contrastingText(background: Int): Int {
        val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, background)
        val darkContrast = ColorUtils.calculateContrast(darkText, background)
        return if (whiteContrast > darkContrast) Color.WHITE else darkText
    }
}
