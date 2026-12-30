package com.trama.trama.ui.common

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BulletSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.text.style.StyleSpan
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.text.HtmlCompat
import com.trama.trama.R

object TermsContentFormatter {

    fun format(context: Context, html: String): SpannableStringBuilder {
        val text = SpannableStringBuilder(
            HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY)
        )
        styleHeadings(context, text)
        styleBulletLists(context, text)
        return text
    }

    private fun styleHeadings(context: Context, text: SpannableStringBuilder) {
        val titleColor = ContextCompat.getColor(context, R.color.text_light)
        val sectionColor = ContextCompat.getColor(context, R.color.text_light)
        val semibold = ResourcesCompat.getFont(context, R.font.fira_sans_semibold)

        val headers = text.getSpans(0, text.length, Any::class.java)
            .filter { it.javaClass.simpleName == "Header" }
            .sortedByDescending { text.getSpanStart(it) }

        for (header in headers) {
            val start = text.getSpanStart(header)
            val end = text.getSpanEnd(header)
            if (start !in 0..<end) continue

            val level = headerLevel(header)
            text.removeSpan(header)

            val topSpacing = if (level in 0..1) dp(context, 0) else dp(context, 20)
            val textSizeSp = if (level in 0..1) 17 else 15
            val color = if (level in 0..1) titleColor else sectionColor

            applyHeaderStyle(text, start, end, topSpacing, textSizeSp, color, semibold)
        }
    }

    private fun headerLevel(header: Any): Int = runCatching {
        header.javaClass.getDeclaredField("mLevel").apply { isAccessible = true }.getInt(header)
    }.getOrDefault(2)

    private fun applyHeaderStyle(
        text: SpannableStringBuilder,
        start: Int,
        end: Int,
        topSpacingPx: Int,
        textSizeSp: Int,
        color: Int,
        semibold: Typeface?
    ) {
        if (topSpacingPx > 0) {
            text.setSpan(
                TopSpacingSpan(topSpacingPx),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        text.setSpan(
            AbsoluteSizeSpan(textSizeSp, true),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        text.setSpan(
            StyleSpan(Typeface.BOLD),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        text.setSpan(
            ForegroundColorSpan(color),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        semibold?.let { typeface ->
            text.setSpan(
                CustomTypefaceSpan(typeface),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun styleBulletLists(context: Context, text: SpannableStringBuilder) {
        val bullets = text.getSpans(0, text.length, BulletSpan::class.java)
        val bulletColor = ContextCompat.getColor(context, R.color.text_light)
        val gap = dp(context, 8)
        val margin = dp(context, 22)

        for (bullet in bullets) {
            val start = text.getSpanStart(bullet)
            val end = text.getSpanEnd(bullet)
            text.removeSpan(bullet)
            text.setSpan(
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    BulletSpan(gap, bulletColor)
                } else {
                    @Suppress("DEPRECATION")
                    BulletSpan(gap)
                },
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            text.setSpan(
                LeadingMarginSpan.Standard(margin, margin / 2),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private class TopSpacingSpan(
        private val spacingPx: Int
    ) : LineHeightSpan {

        override fun chooseHeight(
            text: CharSequence,
            start: Int,
            end: Int,
            spanstartv: Int,
            lineHeight: Int,
            fm: android.graphics.Paint.FontMetricsInt
        ) {
            if (spacingPx <= 0 || text !is Spanned) return
            val spanStart = text.getSpanStart(this)
            if (spanStart <= 0 || start != spanStart) return
            fm.ascent -= spacingPx
            fm.top -= spacingPx
        }
    }

    private class CustomTypefaceSpan(
        private val typeface: Typeface
    ) : android.text.style.MetricAffectingSpan() {

        override fun updateDrawState(textPaint: android.text.TextPaint) {
            textPaint.typeface = typeface
        }

        override fun updateMeasureState(textPaint: android.text.TextPaint) {
            textPaint.typeface = typeface
        }
    }
}
