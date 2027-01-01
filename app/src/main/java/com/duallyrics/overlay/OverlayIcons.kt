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

    fun pinCheckDrawable(
        density: Float,
        iconColor: Int = Color.WHITE
    ): Drawable = PinCheckDrawable(density, iconColor)

    fun cornerHandlesDrawable(
        density: Float,
        strokeColor: Int = Color.parseColor("#40FFFFFF"),
        activeHandle: ResizeHandle = ResizeHandle.NONE,
        accentColor: Int = Color.parseColor("#FFE082")
    ): Drawable = CornerHandlesDrawable(density, strokeColor, activeHandle, accentColor)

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

    private class PinCheckDrawable(
        density: Float,
        iconColor: Int
    ) : Drawable() {

        private val baseAlpha = Color.alpha(iconColor)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor
            style = Paint.Style.STROKE
            strokeWidth = 2.0f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            path.reset()
            path.moveTo(b.left + w * 0.18f, b.top + h * 0.54f)
            path.lineTo(b.left + w * 0.42f, b.top + h * 0.78f)
            path.lineTo(b.left + w * 0.84f, b.top + h * 0.24f)
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = (baseAlpha * alpha / 255).coerceIn(0, 255)
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * 100% transparent interior resize frame:
     * - hairline rounded outline (#40FFFFFF default)
     * - 4 sleek curved L-bracket corner arcs
     * - subtle mid-edge ticks (top edge splits around the top-center ✓ pill)
     * - highlights active edge/corner in accentColor (#FFE082) during drag
     */
    private class CornerHandlesDrawable(
        private val density: Float,
        strokeColor: Int,
        private val activeHandle: ResizeHandle,
        accentColor: Int
    ) : Drawable() {

        private val defaultCornerColor = Color.parseColor("#CCFFFFFF")
        private val defaultTickColor = Color.parseColor("#99FFFFFF")

        private val baseOutlineAlpha = Color.alpha(strokeColor)
        private val baseCornerAlpha = Color.alpha(defaultCornerColor)
        private val baseTickAlpha = Color.alpha(defaultTickColor)
        private val baseAccentAlpha = Color.alpha(accentColor)

        private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = (1.0f * density).coerceAtLeast(1f)
        }
        private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = defaultCornerColor
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = defaultTickColor
            style = Paint.Style.STROKE
            strokeWidth = 2.1f * density
            strokeCap = Paint.Cap.ROUND
        }
        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.STROKE
            strokeWidth = 3.2f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        private val outlineRect = RectF()
        private val arcRect = RectF()
        private val cornerPath = Path()
        private var currentAlpha = 255

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            // Keep interior 100% transparent — outline & handles only
            val inset = 1.8f * density
            val left = b.left + inset
            val top = b.top + inset
            val right = b.right - inset
            val bottom = b.bottom - inset
            val innerW = right - left
            val innerH = bottom - top
            if (innerW <= 4f || innerH <= 4f) return

            val radius = (16f * density).coerceAtMost(minOf(innerW, innerH) * 0.42f)
            val arm = (13f * density).coerceAtMost(minOf(innerW, innerH) * 0.26f)

            outlineRect.set(left, top, right, bottom)
            canvas.drawRoundRect(outlineRect, radius, radius, outlinePaint)

            // Active straight edge highlight along the hairline
            when (activeHandle) {
                ResizeHandle.TOP -> {
                    canvas.drawLine(left + radius, top, right - radius, top, activePaint)
                }
                ResizeHandle.BOTTOM -> {
                    canvas.drawLine(left + radius, bottom, right - radius, bottom, activePaint)
                }
                ResizeHandle.LEFT -> {
                    canvas.drawLine(left, top + radius, left, bottom - radius, activePaint)
                }
                ResizeHandle.RIGHT -> {
                    canvas.drawLine(right, top + radius, right, bottom - radius, activePaint)
                }
                else -> Unit
            }

            // TOP_LEFT corner bracket
            cornerPath.reset()
            cornerPath.moveTo(left, top + radius + arm)
            cornerPath.lineTo(left, top + radius)
            arcRect.set(left, top, left + 2f * radius, top + 2f * radius)
            cornerPath.arcTo(arcRect, 180f, 90f, false)
            cornerPath.lineTo(left + radius + arm, top)
            canvas.drawPath(
                cornerPath,
                if (activeHandle == ResizeHandle.TOP_LEFT) activePaint else cornerPaint
            )

            // TOP_RIGHT corner bracket
            cornerPath.reset()
            cornerPath.moveTo(right - radius - arm, top)
            cornerPath.lineTo(right - radius, top)
            arcRect.set(right - 2f * radius, top, right, top + 2f * radius)
            cornerPath.arcTo(arcRect, 270f, 90f, false)
            cornerPath.lineTo(right, top + radius + arm)
            canvas.drawPath(
                cornerPath,
                if (activeHandle == ResizeHandle.TOP_RIGHT) activePaint else cornerPaint
            )

            // BOTTOM_RIGHT corner bracket
            cornerPath.reset()
            cornerPath.moveTo(right, bottom - radius - arm)
            cornerPath.lineTo(right, bottom - radius)
            arcRect.set(right - 2f * radius, bottom - 2f * radius, right, bottom)
            cornerPath.arcTo(arcRect, 0f, 90f, false)
            cornerPath.lineTo(right - radius - arm, bottom)
            canvas.drawPath(
                cornerPath,
                if (activeHandle == ResizeHandle.BOTTOM_RIGHT) activePaint else cornerPaint
            )

            // BOTTOM_LEFT corner bracket
            cornerPath.reset()
            cornerPath.moveTo(left + radius + arm, bottom)
            cornerPath.lineTo(left + radius, bottom)
            arcRect.set(left, bottom - 2f * radius, left + 2f * radius, bottom)
            cornerPath.arcTo(arcRect, 90f, 90f, false)
            cornerPath.lineTo(left, bottom - radius - arm)
            canvas.drawPath(
                cornerPath,
                if (activeHandle == ResizeHandle.BOTTOM_LEFT) activePaint else cornerPaint
            )

            // Subtle mid-edge ticks
            val midX = (left + right) * 0.5f
            val midY = (top + bottom) * 0.5f
            val availH = innerH - 2f * (radius + arm)
            val availW = innerW - 2f * (radius + arm)

            if (availH > 8f * density) {
                val halfV = (10f * density).coerceAtMost(availH * 0.35f)
                canvas.drawLine(
                    left, midY - halfV, left, midY + halfV,
                    if (activeHandle == ResizeHandle.LEFT) activePaint else tickPaint
                )
                canvas.drawLine(
                    right, midY - halfV, right, midY + halfV,
                    if (activeHandle == ResizeHandle.RIGHT) activePaint else tickPaint
                )
            }

            if (availW > 8f * density) {
                val halfH = (12f * density).coerceAtMost(availW * 0.35f)
                canvas.drawLine(
                    midX - halfH, bottom, midX + halfH, bottom,
                    if (activeHandle == ResizeHandle.BOTTOM) activePaint else tickPaint
                )

                // Top flanking ticks symmetrically frame the 24dp top-center ✓ pill
                val centerGap = 18f * density
                val dashLen = 10f * density
                val topLeftMax = midX - centerGap
                val topLeftMin = (left + radius + arm + 3f * density)
                if (topLeftMax - topLeftMin > 4f * density) {
                    val startL = (topLeftMax - dashLen).coerceAtLeast(topLeftMin)
                    val p = if (activeHandle == ResizeHandle.TOP) activePaint else tickPaint
                    canvas.drawLine(startL, top, topLeftMax, top, p)
                    val topRightMin = midX + centerGap
                    val endR = (topRightMin + dashLen).coerceAtMost(right - radius - arm - 3f * density)
                    if (endR > topRightMin) {
                        canvas.drawLine(topRightMin, top, endR, top, p)
                    }
                }
            }
        }

        override fun getAlpha(): Int = currentAlpha

        override fun setAlpha(alpha: Int) {
            currentAlpha = alpha.coerceIn(0, 255)
            outlinePaint.alpha = (baseOutlineAlpha * currentAlpha / 255).coerceIn(0, 255)
            cornerPaint.alpha = (baseCornerAlpha * currentAlpha / 255).coerceIn(0, 255)
            tickPaint.alpha = (baseTickAlpha * currentAlpha / 255).coerceIn(0, 255)
            activePaint.alpha = (baseAccentAlpha * currentAlpha / 255).coerceIn(0, 255)
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            outlinePaint.colorFilter = colorFilter
            cornerPaint.colorFilter = colorFilter
            tickPaint.colorFilter = colorFilter
            activePaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
