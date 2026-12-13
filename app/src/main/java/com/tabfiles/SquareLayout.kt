package com.tabfiles

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/** FrameLayout yang tingginya selalu sama dengan lebarnya (kotak). */
class SquareLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }
}
