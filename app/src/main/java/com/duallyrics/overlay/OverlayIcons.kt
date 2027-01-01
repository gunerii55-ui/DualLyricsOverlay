package com.duallyrics.overlay

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

object OverlayIcons {

    fun padlockDrawable(
        density: Float,
        locked: Boolean,
        iconColor: Int = Color.WHITE
    ): Drawable = PadlockDrawable(density, locked, iconColor)

    fun dockChevronDrawable(
        density: Float,
        pointLeft: Boolean,
        color: Int = Color.WHITE
    ): Drawable = ChevronDrawable(density, pointLeft, color)

    fun playingDotDrawable(
        density: Float,
        color: Int = Color.parseColor("#FFE082")
    ): Drawable = DotDrawable(density, color)

    fun closeXDrawable(
        density: Float,
        color: Int = Color.WHITE
    ): Drawable = CloseXDrawable(density, color)

    private class PadlockDrawable(
        private val density: Float,
        private val locked: Boolean,
        iconColor: Int
    ) : Drawable() {

        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor
            style = if (locked) Paint.Style.FILL else Paint.Style.STROKE
            strokeWidth = 1.5f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val shacklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val keyholePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (locked) Color.parseColor("#14141F") else iconColor
            style = Paint.Style.FILL
        }
        private val bodyRect = RectF()
        private val shacklePath = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val cx = b.centerX().toFloat()
            val bodyW = w * 0.68f
            val bodyH = h * 0.46f
            val bodyTop = b.top + h * 0.44f
            bodyRect.set(cx - bodyW / 2f, bodyTop, cx + bodyW / 2f, bodyTop + bodyH)
            val corner = 2.0f * density

            // Minimalist rounded shackle
            val shackleR = bodyW * 0.30f
            val shackleLeft = cx - shackleR
            val shackleRight = cx + shackleR
            val shackleTop = b.top + h * 0.14f
            val shackleBottom = bodyTop + if (locked) 0.5f * density else 0f

            shacklePath.reset()
            if (locked) {
                shacklePath.moveTo(shackleLeft, shackleBottom)
                shacklePath.lineTo(shackleLeft, shackleTop + shackleR)
                shacklePath.cubicTo(
                    shackleLeft, shackleTop,
                    shackleRight, shackleTop,
                    shackleRight, shackleTop + shackleR
                )
                shacklePath.lineTo(shackleRight, shackleBottom)
            } else {
                // Slightly lifted open shackle
                val openTop = (shackleTop - h * 0.06f).coerceAtLeast(b.top + density * 0.5f)
                shacklePath.moveTo(shackleLeft, shackleBottom)
                shacklePath.lineTo(shackleLeft, openTop + shackleR)
                shacklePath.cubicTo(
                    shackleLeft, openTop,
                    shackleRight, openTop,
                    shackleRight, openTop + shackleR
                )
                shacklePath.lineTo(shackleRight, openTop + shackleR + h * 0.07f)
            }
            canvas.drawPath(shacklePath, shacklePaint)

            // Body
            canvas.drawRoundRect(bodyRect, corner, corner, bodyPaint)

            // Center keyhole dot
            canvas.drawCircle(cx, bodyRect.centerY(), bodyH * 0.16f, keyholePaint)
        }

        override fun setAlpha(alpha: Int) {
            bodyPaint.alpha = alpha
            shacklePaint.alpha = alpha
            keyholePaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            bodyPaint.colorFilter = colorFilter
            shacklePaint.colorFilter = colorFilter
            keyholePaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class ChevronDrawable(
        density: Float,
        private val pointLeft: Boolean,
        color: Int
    ) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.9f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val left = b.left + w * 0.28f
            val right = b.left + w * 0.72f
            val top = b.top + h * 0.18f
            val bottom = b.top + h * 0.82f
            val midY = b.centerY().toFloat()

            path.reset()
            if (pointLeft) {
                path.moveTo(right, top)
                path.lineTo(left, midY)
                path.lineTo(right, bottom)
            } else {
                path.moveTo(left, top)
                path.lineTo(right, midY)
                path.lineTo(left, bottom)
            }
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class DotDrawable(
        private val density: Float,
        color: Int
    ) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val radius = (minOf(b.width(), b.height()) / 2f).coerceAtLeast(density)
            canvas.drawCircle(b.centerX().toFloat(), b.centerY().toFloat(), radius, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class CloseXDrawable(
        density: Float,
        color: Int
    ) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val insetX = w * 0.22f
            val insetY = h * 0.22f
            val left = b.left + insetX
            val right = b.right - insetX
            val top = b.top + insetY
            val bottom = b.bottom - insetY

            canvas.drawLine(left, top, right, bottom, paint)
            canvas.drawLine(right, top, left, bottom, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
