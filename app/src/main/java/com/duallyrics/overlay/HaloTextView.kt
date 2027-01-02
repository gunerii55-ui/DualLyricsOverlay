package com.duallyrics.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.Gravity
import androidx.appcompat.widget.AppCompatTextView

/**
 * Pure transparent-background TextView that renders a crisp soft dark halo stroke
 * and subtle drop shadow behind the glyphs so subtitles remain legible over both
 * bright white and pitch-black apps without any background card.
 */
class HaloTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private val density = context.resources.displayMetrics.density
    private var currentStrength: HaloStrength = HaloStrength.BALANCED
    private var haloStrokeWidthPx = 4.5f * density
    private var shadowRadiusPx = 6f * density
    private var shadowDyPx = 1.5f * density
    private var haloColor = 0xC8000000.toInt()
    private var shadowColor = 0xCC000000.toInt()

    init {
        val padH = (8f * density).toInt()
        val padV = (4f * density).toInt()
        setPadding(padH, padV, padH, padV)
        includeFontPadding = false
    }

    fun applyHaloStrength(strength: HaloStrength) {
        if (currentStrength == strength) return
        currentStrength = strength
        when (strength) {
            HaloStrength.LIGHT -> {
                haloStrokeWidthPx = 2.6f * density
                shadowRadiusPx = 3.5f * density
                shadowDyPx = 1.0f * density
                haloColor = 0x8A000000.toInt()
                shadowColor = 0x80000000.toInt()
            }
            HaloStrength.BALANCED -> {
                haloStrokeWidthPx = 4.5f * density
                shadowRadiusPx = 6.0f * density
                shadowDyPx = 1.5f * density
                haloColor = 0xC8000000.toInt()
                shadowColor = 0xCC000000.toInt()
            }
            HaloStrength.STRONG -> {
                haloStrokeWidthPx = 6.5f * density
                shadowRadiusPx = 9.0f * density
                shadowDyPx = 2.0f * density
                haloColor = 0xF0000000.toInt()
                shadowColor = 0xEB000000.toInt()
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val textLayout = layout
        if (textLayout == null) {
            super.onDraw(canvas)
            return
        }

        val textPaint = paint
        val savedStyle = textPaint.style
        val savedStrokeWidth = textPaint.strokeWidth
        val savedStrokeJoin = textPaint.strokeJoin
        val savedStrokeMiter = textPaint.strokeMiter
        val savedColor = textPaint.color

        val verticalGravity = gravity and Gravity.VERTICAL_GRAVITY_MASK
        val availableHeight = height - totalPaddingTop - totalPaddingBottom
        val vOffset = when (verticalGravity) {
            Gravity.CENTER_VERTICAL -> ((availableHeight - textLayout.height) / 2f).coerceAtLeast(0f)
            Gravity.BOTTOM -> (availableHeight - textLayout.height).toFloat().coerceAtLeast(0f)
            else -> 0f
        }

        canvas.save()
        canvas.translate(totalPaddingLeft.toFloat(), totalPaddingTop + vOffset)

        // Pass 1: dark rounded halo outline + soft shadow
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeJoin = Paint.Join.ROUND
        textPaint.strokeMiter = 4f
        textPaint.strokeWidth = haloStrokeWidthPx
        textPaint.color = haloColor
        textPaint.setShadowLayer(shadowRadiusPx, 0f, shadowDyPx, shadowColor)
        textLayout.draw(canvas)

        // Pass 2: sharp unblurred text fill on top
        textPaint.clearShadowLayer()
        textPaint.style = Paint.Style.FILL
        textPaint.color = currentTextColor
        textLayout.draw(canvas)

        canvas.restore()

        // Restore paint state
        textPaint.clearShadowLayer()
        textPaint.style = savedStyle
        textPaint.strokeWidth = savedStrokeWidth
        textPaint.strokeJoin = savedStrokeJoin
        textPaint.strokeMiter = savedStrokeMiter
        textPaint.color = savedColor
    }
}
