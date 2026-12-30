package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kenjigames.ivids.home.HomeLayout

/** Palette and responsive spacing tokens derived from the active [HomeLayout] and accent color. */
internal data class SettingsPalette(
    val layout: HomeLayout,
    val accent: Color
) {
    val isPhone: Boolean get() = layout == HomeLayout.Phone
    val isTv: Boolean get() = layout == HomeLayout.Television
    val background: Color get() = if (isPhone) Color(0xff090909) else Color(0xff101010)
    val sectionSurface: Color get() = Color(0xff171717)
    val controlSurface: Color get() = Color(0xff222222)
    val dialogSurface: Color get() = if (isPhone) Color(0xff181818) else Color(0xff151515)
    val divider: Color get() = Color.White.copy(alpha = 0.09f)
    val mutedText: Color get() = Color(0xffa3a3a3)
    val warningBg: Color get() = Color(0x33ff6b35)
    val warningText: Color get() = Color(0xffffb08f)
    val dangerBg: Color get() = Color(0xffb92b23)
    val focusBorder: BorderStroke get() = BorderStroke(2.dp, Color.White)

    companion object {
        /** Parses a `#RRGGBB` hex string into a Compose [Color], defaulting to IVIDS green. */
        fun parseAccent(hex: String): Color =
            hex.trim().removePrefix("#").takeIf { it.length == 6 }
                ?.toIntOrNull(16)?.let { Color(it or 0xff000000.toInt()) } ?: Color(0xff46d369)
    }
}
