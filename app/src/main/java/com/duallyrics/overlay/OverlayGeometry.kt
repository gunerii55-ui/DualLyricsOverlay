package com.duallyrics.overlay

import kotlin.math.abs
import kotlin.math.roundToInt

data class EdgeResizeResult(
    val widthPx: Int,
    val offsetXPx: Int,
    val scaleFactor: Float
)

enum class DockSide { NONE, LEFT, RIGHT }

object OverlayGeometry {
    const val MIN_WIDTH_FRACTION = 0.42f
    const val MAX_WIDTH_FRACTION = 0.88f
    const val MIN_SCALE_FACTOR = 0.68f
    const val MAX_SCALE_FACTOR = 1.30f
    const val COMPACT_SCALE_THRESHOLD = 0.85f

    const val DOCK_EDGE_FRACTION_RIGHT = 0.82f
    const val DOCK_EDGE_FRACTION_LEFT = 0.18f
    const val DOCK_FLING_VELOCITY_PX_PER_SEC = 1200f

    fun computeEdgeResize(
        isLeftEdge: Boolean,
        startWidthPx: Int,
        startOffsetXPx: Int,
        deltaX: Float,
        screenWidthPx: Int
    ): EdgeResizeResult {
        if (screenWidthPx <= 0) {
            return EdgeResizeResult(
                widthPx = startWidthPx.coerceAtLeast(1),
                offsetXPx = startOffsetXPx,
                scaleFactor = 1.0f
            )
        }

        val minWidth = (screenWidthPx * MIN_WIDTH_FRACTION).roundToInt().coerceAtLeast(1)
        val maxWidth = (screenWidthPx * MAX_WIDTH_FRACTION).roundToInt().coerceAtLeast(minWidth)
        val safeDeltaX = if (deltaX.isFinite()) deltaX else 0f

        val rawDesiredWidth = if (isLeftEdge) {
            startWidthPx - safeDeltaX
        } else {
            startWidthPx + safeDeltaX
        }

        val clampedWidth = rawDesiredWidth.roundToInt().coerceIn(minWidth, maxWidth)
        val appliedDeltaW = clampedWidth - startWidthPx

        val newOffsetX = if (isLeftEdge) {
            startOffsetXPx - appliedDeltaW / 2
        } else {
            startOffsetXPx + appliedDeltaW / 2
        }

        val widthFraction = (clampedWidth.toFloat() / screenWidthPx.toFloat())
            .coerceIn(MIN_WIDTH_FRACTION, MAX_WIDTH_FRACTION)
        val fractionT = (widthFraction - MIN_WIDTH_FRACTION) / (MAX_WIDTH_FRACTION - MIN_WIDTH_FRACTION)
        val scale = (MIN_SCALE_FACTOR + fractionT * (MAX_SCALE_FACTOR - MIN_SCALE_FACTOR))
            .coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)

        return EdgeResizeResult(
            widthPx = clampedWidth,
            offsetXPx = newOffsetX,
            scaleFactor = scale
        )
    }

    fun widthPxForScale(scaleFactor: Float, screenWidthPx: Int): Int {
        if (screenWidthPx <= 0) return 1
        val clampedScale = if (scaleFactor.isFinite()) {
            scaleFactor.coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)
        } else {
            1.0f
        }
        val t = (clampedScale - MIN_SCALE_FACTOR) / (MAX_SCALE_FACTOR - MIN_SCALE_FACTOR)
        val fraction = MIN_WIDTH_FRACTION + t * (MAX_WIDTH_FRACTION - MIN_WIDTH_FRACTION)
        return (screenWidthPx * fraction).roundToInt().coerceAtLeast(1)
    }

    fun applyCenterSnap(offsetXPx: Int, snapThresholdPx: Int): Pair<Int, Boolean> {
        return if (snapThresholdPx >= 0 && abs(offsetXPx) <= snapThresholdPx) {
            0 to true
        } else {
            offsetXPx to false
        }
    }

    fun detectEdgeDock(rawX: Float, velocityXPxPerSec: Float, screenWidthPx: Int): DockSide {
        if (screenWidthPx <= 0) return DockSide.NONE
        return when {
            rawX >= screenWidthPx * DOCK_EDGE_FRACTION_RIGHT ||
                velocityXPxPerSec >= DOCK_FLING_VELOCITY_PX_PER_SEC -> DockSide.RIGHT
            rawX <= screenWidthPx * DOCK_EDGE_FRACTION_LEFT ||
                velocityXPxPerSec <= -DOCK_FLING_VELOCITY_PX_PER_SEC -> DockSide.LEFT
            else -> DockSide.NONE
        }
    }

    fun isInsideDismissZone(
        fingerX: Float,
        fingerY: Float,
        targetCenterX: Float,
        targetCenterY: Float,
        magnetRadiusPx: Int
    ): Boolean {
        if (magnetRadiusPx <= 0) return false
        val dx = fingerX - targetCenterX
        val dy = fingerY - targetCenterY
        val radius = magnetRadiusPx.toFloat()
        return dx * dx + dy * dy <= radius * radius
    }
}
