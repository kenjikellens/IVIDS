package com.kenjigames.ivids.livetv

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kenjigames.ivids.home.HomeLayout

data class GuideViewport(val width: Dp, val height: Dp, val platform: HomeLayout)
enum class GuideLayoutMode { CompactPortrait, CompactLandscape, WideDesktop, WideTV }

data class GuideLayoutMetrics(
    val mode: GuideLayoutMode, val padding: Dp, val gap: Dp, val topPadding: Dp,
    val rowHeight: Dp, val actionSize: Dp, val logoSize: Dp, val searchHeight: Dp,
    val railWidth: Dp, val channelWidth: Dp, val previewMaxHeight: Dp,
    val rowLabel: TextUnit, val countLabel: TextUnit, val title: TextUnit,
    val detailTitle: TextUnit, val epgRows: Int
) {
    val wide: Boolean get() = mode == GuideLayoutMode.WideDesktop || mode == GuideLayoutMode.WideTV
    val portrait: Boolean get() = mode == GuideLayoutMode.CompactPortrait
}

/** Resolves only viewport geometry and readable sizes, independent of sources and navigation. */
class LiveGuideLayoutPolicy {
    /** Chooses a rail only when all three minimum columns fit; every mode keeps preview accessible. */
    fun resolve(viewport: GuideViewport): GuideLayoutMetrics {
        val tv = viewport.platform == HomeLayout.Television
        val phone = viewport.platform == HomeLayout.Phone
        val portraitPhone = phone && viewport.height > viewport.width
        val padding = if (tv) 40.dp else if (viewport.width >= 1000.dp) 28.dp else 12.dp
        val wideGap = if (tv) 24.dp else 18.dp
        val compactGap = if (tv) 16.dp else 10.dp
        val railMin = if (tv) 210.dp else 170.dp
        val listMin = if (tv) 340.dp else 280.dp
        val detailMin = if (tv) 360.dp else 320.dp
        val available = (viewport.width - padding * 2).coerceAtLeast(1.dp)
        val wideFits = available >= railMin + listMin + detailMin + wideGap * 2 &&
            (!phone || viewport.height >= 540.dp) && !portraitPhone
        val compactListMin = if (tv) 240.dp else 208.dp
        val compactDetailMin = if (tv) 260.dp else 216.dp
        val splitFits = !portraitPhone && available >= compactListMin + compactDetailMin + compactGap
        val mode = when {
            wideFits && tv -> GuideLayoutMode.WideTV
            wideFits -> GuideLayoutMode.WideDesktop
            splitFits -> GuideLayoutMode.CompactLandscape
            else -> GuideLayoutMode.CompactPortrait
        }
        val wide = mode == GuideLayoutMode.WideDesktop || mode == GuideLayoutMode.WideTV
        val portrait = mode == GuideLayoutMode.CompactPortrait
        val gap = if (wide) wideGap else compactGap
        val railWidth = if (wide) {
            (available * .20f).coerceIn(railMin,
                minOf(if (tv) 360.dp else 300.dp, available - listMin - detailMin - gap * 2))
        } else 0.dp
        val content = (available - railWidth - gap * (if (wide) 2 else 1)).coerceAtLeast(1.dp)
        val channelWidth = when {
            portrait -> available
            wide -> (content * .44f).coerceIn(listMin, content - detailMin)
            else -> (content * .52f).coerceIn(compactListMin, content - compactDetailMin)
        }
        val preview = when {
            portrait && viewport.height < 360.dp -> viewport.height * .18f
            portrait && viewport.height < 500.dp -> viewport.height * .25f
            portrait -> viewport.height * .26f
            wide -> viewport.height * .56f
            else -> viewport.height * .42f
        }.coerceAtLeast(48.dp)
        return GuideLayoutMetrics(
            mode, padding, gap, if (wide) gap else 4.dp,
            if (tv) 64.dp else if (phone || !wide) 48.dp else 46.dp,
            if (tv) 56.dp else 48.dp,
            if (tv) 48.dp else 32.dp, if (tv) 64.dp else 48.dp,
            railWidth, channelWidth, preview,
            if (tv) 21.sp else 16.sp, if (tv) 18.sp else 14.sp,
            if (tv) 34.sp else 23.sp, if (tv) 32.sp else if (portrait) 20.sp else 26.sp,
            when {
                portrait && viewport.height < 500.dp -> 0
                portrait -> 1
                viewport.height < 500.dp -> 2
                else -> 6
            }
        )
    }
}
