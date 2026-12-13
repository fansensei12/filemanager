package com.tabfiles

import android.content.Context
import android.graphics.Matrix
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

/** ImageView dengan cubit-zoom, geser, dan ketuk dua kali. */
class ZoomImageView(context: Context, attrs: AttributeSet? = null) : ImageView(context, attrs) {
    var onSingleTap: (() -> Unit)? = null
    private val m = Matrix()
    private val vals = FloatArray(9)
    private var baseScale = 1f

    init { scaleType = ScaleType.MATRIX }

    private fun scale(): Float { m.getValues(vals); return vals[Matrix.MSCALE_X] }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val cur = scale()
            val target = (cur * d.scaleFactor).coerceIn(baseScale, baseScale * 6f)
            val f = target / cur
            m.postScale(f, f, d.focusX, d.focusY)
            fixTranslation(); imageMatrix = m
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onSingleTap?.invoke(); return true }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (scale() > baseScale * 1.05f) fit()
            else {
                val f = baseScale * 2.5f / scale()
                m.postScale(f, f, e.x, e.y)
                fixTranslation(); imageMatrix = m
            }
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaleDetector.isInProgress) return false
            if (scale() <= baseScale * 1.01f) return false
            val d = drawable ?: return false
            m.getValues(vals)
            val sw = d.intrinsicWidth * vals[Matrix.MSCALE_X]
            val tx = vals[Matrix.MTRANS_X]
            val atLeft = tx >= -1f
            val atRight = tx + sw <= width + 1f
            // Di tepi gambar: serahkan geseran ke pager (foto berikutnya/sebelumnya)
            if ((dx < 0 && atLeft) || (dx > 0 && atRight)) {
                parent?.requestDisallowInterceptTouchEvent(false)
                return false
            }
            m.postTranslate(-dx, -dy)
            fixTranslation(); imageMatrix = m
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                parent?.requestDisallowInterceptTouchEvent(scale() > baseScale * 1.01f || event.pointerCount > 1)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        scaleDetector.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    private fun fit() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (dw <= 0f || dh <= 0f || width == 0 || height == 0) return
        val s = minOf(width / dw, height / dh)
        baseScale = s
        m.reset()
        m.postScale(s, s)
        m.postTranslate((width - dw * s) / 2f, (height - dh * s) / 2f)
        imageMatrix = m
    }

    private fun fixTranslation() {
        val d = drawable ?: return
        m.getValues(vals)
        val s = vals[Matrix.MSCALE_X]
        val sw = d.intrinsicWidth * s
        val sh = d.intrinsicHeight * s
        val tx = vals[Matrix.MTRANS_X]
        val ty = vals[Matrix.MTRANS_Y]
        val nx = if (sw <= width) (width - sw) / 2f else tx.coerceIn(width - sw, 0f)
        val ny = if (sh <= height) (height - sh) / 2f else ty.coerceIn(height - sh, 0f)
        m.postTranslate(nx - tx, ny - ty)
    }
}
