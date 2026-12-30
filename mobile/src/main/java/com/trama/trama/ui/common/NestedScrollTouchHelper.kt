package com.trama.trama.ui.common

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewParent
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

object NestedScrollTouchHelper {

    const val DEFAULT_HORIZONTAL_BIAS = 0.55f
    const val PAGER_HORIZONTAL_BIAS = 0.38f

    fun disambiguateHorizontalScroll(
        view: View,
        horizontalBias: Float = DEFAULT_HORIZONTAL_BIAS
    ) {
        var startX = 0f
        var startY = 0f
        var directionLocked = false
        val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    directionLocked = false
                    v.disallowAncestorsIntercept(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!directionLocked) {
                        val dx = abs(event.x - startX)
                        val dy = abs(event.y - startY)
                        if (dx > touchSlop || dy > touchSlop) {
                            directionLocked = true
                            v.disallowAncestorsIntercept(dx >= dy * horizontalBias)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.disallowAncestorsIntercept(false)
                    if (event.actionMasked == MotionEvent.ACTION_UP && !directionLocked && v.isClickable) {
                        v.performClick()
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    @Suppress("AssignedValueIsNeverRead")
    fun disambiguateHorizontalScroll(
        recyclerView: RecyclerView,
        horizontalBias: Float = DEFAULT_HORIZONTAL_BIAS
    ) {
        var startX = 0f
        var startY = 0f
        var directionLocked = false
        val touchSlop = ViewConfiguration.get(recyclerView.context).scaledTouchSlop

        recyclerView.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.x
                        startY = event.y
                        directionLocked = false
                        rv.disallowAncestorsIntercept(true)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!directionLocked) {
                            val dx = abs(event.x - startX)
                            val dy = abs(event.y - startY)
                            if (dx > touchSlop || dy > touchSlop) {
                                directionLocked = true
                                rv.disallowAncestorsIntercept(dx >= dy * horizontalBias)
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        rv.disallowAncestorsIntercept(false)
                    }
                }
                return false
            }
        })
    }

    private fun View.disallowAncestorsIntercept(disallow: Boolean) {
        var parent: ViewParent? = parent
        while (parent != null) {
            parent.requestDisallowInterceptTouchEvent(disallow)
            parent = parent.parent
        }
    }

}
