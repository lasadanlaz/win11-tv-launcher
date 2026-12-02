package com.win11tv.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View

/**
 * Vertical Windows 11 style volume slider.
 * Touch/drag to set the level, DPAD up/down on a remote, center to mute.
 */
class VerticalVolumeBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var fraction: Float = 0.5f
        set(value) {
            val v = value.coerceIn(0f, 1f)
            if (v != field) {
                field = v
                invalidate()
            }
        }

    var onFractionChanged: ((Float) -> Unit)? = null
    var onMuteToggle: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackWidth = 10f * density
    private val thumbRadius = 12f * density
    private val padV = thumbRadius + 6f * density
    private val rect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF60CDFF.toInt() }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = 0xFF60CDFF.toInt()
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        contentDescription = "Volume"
    }

    private fun trackTop() = padV
    private fun trackBottom() = height - padV

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val top = trackTop()
        val bottom = trackBottom()
        if (bottom <= top) return
        val r = trackWidth / 2f

        rect.set(cx - r, top, cx + r, bottom)
        canvas.drawRoundRect(rect, r, r, trackPaint)

        val fy = bottom - (bottom - top) * fraction
        rect.set(cx - r, fy, cx + r, bottom)
        canvas.drawRoundRect(rect, r, r, fillPaint)

        canvas.drawCircle(cx, fy, thumbRadius, thumbPaint)

        if (isFocused) {
            val pad = 4f * density
            rect.set(cx - r - pad, top - pad, cx + r + pad, bottom + pad)
            canvas.drawRoundRect(rect, r + pad, r + pad, focusPaint)
        }
    }

    private fun setFromY(y: Float) {
        val top = trackTop()
        val bottom = trackBottom()
        if (bottom <= top) return
        val f = ((bottom - y) / (bottom - top)).coerceIn(0f, 1f)
        if (f != fraction) {
            fraction = f
            onFractionChanged?.invoke(f)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestFocus()
                parent?.requestDisallowInterceptTouchEvent(true)
                setFromY(event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                setFromY(event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                setFromY(event.y)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_VOLUME_UP -> {
                fraction = fraction + 1f / 15f
                onFractionChanged?.invoke(fraction)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                fraction = fraction - 1f / 15f
                onFractionChanged?.invoke(fraction)
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                onMuteToggle?.invoke()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
            else -> super.onKeyDown(keyCode, event)
        }
    }
}
