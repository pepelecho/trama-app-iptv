package com.trama.trama.ui.components

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView
import com.trama.trama.R

class NoticeBannerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val messageView: TextView

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_notice_banner, this, true)
        messageView = findViewById(R.id.noticeMessage)
    }

    fun setMessage(text: CharSequence) {
        messageView.text = text
    }
}
