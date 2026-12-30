package com.trama.trama.ui.androidtv.epg.render

import android.content.res.Resources
import com.trama.trama.R
import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import java.util.concurrent.TimeUnit

/** Guía EPG canvas: única conversión de `epg_dimens.xml` (dp/sp) a la configuración en px. */
object EpgGuideConfigFactory {

    fun fromResources(resources: Resources): EpgGuideConfig = EpgGuideConfig(
        pixelsPerHour = resources.getDimensionPixelSize(R.dimen.epg_pixels_per_hour),
        rowHeightPx = resources.getDimensionPixelSize(R.dimen.epg_row_height),
        channelColumnWidthPx = resources.getDimensionPixelSize(R.dimen.epg_channel_column_width),
        // Referencia: etiqueta y marca en cada hora en punto.
        timelineLabelUnitMs = TimeUnit.HOURS.toMillis(1),
        timeBarHeightPx = resources.getDimensionPixelSize(R.dimen.epg_time_bar_height),
        programVerticalInsetPx = resources.getDimensionPixelSize(R.dimen.epg_program_vertical_inset),
        programHorizontalGapPx = resources.getDimensionPixelSize(R.dimen.epg_program_horizontal_gap),
        programTextPaddingPx = resources.getDimensionPixelSize(R.dimen.epg_program_text_padding),
        programCornerRadiusPx = resources.getDimension(R.dimen.epg_program_corner_radius),
        programTextSizePx = resources.getDimension(R.dimen.epg_program_text_size),
        timeTextSizePx = resources.getDimension(R.dimen.epg_time_text_size),
        channelTextSizePx = resources.getDimension(R.dimen.epg_channel_text_size),
        nowIndicatorWidthPx = resources.getDimensionPixelSize(R.dimen.epg_now_indicator_width).coerceAtLeast(1),
        selectionBorderWidthPx = resources.getDimension(R.dimen.epg_selection_border_width),
        channelCellSizePx = resources.getDimensionPixelSize(R.dimen.epg_channel_cell_size),
        channelLogoPaddingPx = resources.getDimensionPixelSize(R.dimen.epg_channel_logo_padding),
        timeLabelsLeftAligned = false,
        programTimeRangeTextSizePx = resources.getDimension(R.dimen.epg_program_time_text_size),
        programStrokeWidthPx = resources.getDimension(R.dimen.epg_program_stroke_width),
        timeTickHeightPx = resources.getDimensionPixelSize(R.dimen.epg_time_tick_height),
        timeTickWidthPx = resources.getDimensionPixelSize(R.dimen.epg_time_tick_width).coerceAtLeast(1),
        nowBadgeHeightPx = resources.getDimensionPixelSize(R.dimen.epg_now_badge_height),
        nowBadgeWidthPx = resources.getDimensionPixelSize(R.dimen.epg_now_badge_width),
        nowBadgeRadiusPx = resources.getDimension(R.dimen.epg_now_badge_radius),
        channelTileWidthPx = resources.getDimensionPixelSize(R.dimen.epg_channel_tile_width),
        channelTileHeightPx = resources.getDimensionPixelSize(R.dimen.epg_channel_tile_height),
        channelTileRadiusPx = resources.getDimension(R.dimen.epg_channel_tile_radius),
        channelTileMarginStartPx = resources.getDimensionPixelSize(R.dimen.epg_channel_tile_margin_start),
        catchupBadgeSizePx = resources.getDimensionPixelSize(R.dimen.epg_catchup_badge_size),
        // Fecha del borde izquierdo visible (p. ej. "mié. 10 sept."), en el hueco sobre los logos.
        drawWeekdayLabel = true
    )
}
