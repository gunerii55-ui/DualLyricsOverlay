package com.duallyrics.overlay

import kotlin.math.abs
import kotlin.math.roundToInt

data class EdgeResizeResult(
    val widthPx: Int,
    val offsetXPx: Int,
    val scaleFactor: Float
)

enum class ResizeHandle {
    NONE,
    LEFT,
    RIGHT,
    TOP,
    BOTTOM,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT
}

data class FreeResizeResult(
    val widthPx: Int,
    val heightPx: Int,
    val offsetXPx: Int,
    val offsetYPx: Int,
    val scaleFactor: Float
)

enum class DockSide { NONE, LEFT, RIGHT }

object OverlayGeometry {
    const val MIN_WIDTH_FRACTION = 0.36f
    const val MAX_WIDTH_FRACTION = 0.94f
    const val MIN_SCALE_FACTOR = 0.60f
    const val MAX_SCALE_FACTOR = 1.85f
    const val COMPACT_SCALE_THRESHOLD = 0.85f
    const val MIN_HEIGHT_DP = 56f
    const val MAX_HEIGHT_DP = 240f

    private const val HORIZONTAL_MIN_SCALE = 0.65f
    private const val HORIZONTAL_MAX_SCALE = 1.35f

    const val DOCK_EDGE_FRACTION_RIGHT = 0.82f
    const val DOCK_EDGE_FRACTION_LEFT = 0.18f
    const val DOCK_FLING_VELOCITY_PX_PER_SEC = 1200f

    fun hitTestResizeHandle(
        localX: Float,
        localY: Float,
        viewWidth: Int,
        viewHeight: Int,
        cornerZonePx: Int,
        edgeZonePx: Int
    ): ResizeHandle {
        if (viewWidth <= 0 || viewHeight <= 0 || !localX.isFinite() || !localY.isFinite()) {
            return ResizeHandle.NONE
        }

        val safeCorner = cornerZonePx.coerceAtLeast(0)
            .coerceAtMost(minOf(viewWidth, viewHeight) / 2)
            .toFloat()

        val nearLeftCorner = localX <= safeCorner
        val nearRightCorner = localX >= viewWidth - safeCorner
        val nearTopCorner = localY <= safeCorner
        val nearBottomCorner = localY >= viewHeight - safeCorner

        // Corners always take priority over straight edges
        when {
            nearTopCorner && nearLeftCorner -> return ResizeHandle.TOP_LEFT
            nearTopCorner && nearRightCorner -> return ResizeHandle.TOP_RIGHT
            nearBottomCorner && nearLeftCorner -> return ResizeHandle.BOTTOM_LEFT
            nearBottomCorner && nearRightCorner -> return ResizeHandle.BOTTOM_RIGHT
        }

        val safeEdgeX = edgeZonePx.coerceAtLeast(0).toFloat().coerceAtMost(viewWidth / 2f)
        val safeEdgeY = edgeZonePx.coerceAtLeast(0).toFloat().coerceAtMost(viewHeight / 2f)

        val nearLeftEdge = localX <= safeEdgeX
        val nearRightEdge = localX >= viewWidth - safeEdgeX
        val nearTopEdge = localY <= safeEdgeY
        val nearBottomEdge = localY >= viewHeight - safeEdgeY

        return when {
            nearLeftEdge -> ResizeHandle.LEFT
            nearRightEdge -> ResizeHandle.RIGHT
            nearTopEdge -> ResizeHandle.TOP
            nearBottomEdge -> ResizeHandle.BOTTOM
            else -> ResizeHandle.NONE
        }
    }

    fun computeFreeResize(
        handle: ResizeHandle,
        startWidthPx: Int,
        startHeightPx: Int,
        startOffsetXPx: Int,
        startOffsetYPx: Int,
        startScale: Float,
        deltaX: Float,
        deltaY: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float
    ): FreeResizeResult {
        val safeStartW = startWidthPx.coerceAtLeast(1)
        val safeStartH = startHeightPx.coerceAtLeast(1)
        val safeStartScale = if (startScale.isFinite()) {
            startScale.coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)
        } else {
            1.0f
        }
        if (screenWidthPx <= 0 || screenHeightPx <= 0 || handle == ResizeHandle.NONE) {
            return FreeResizeResult(
                widthPx = safeStartW,
                heightPx = safeStartH,
                offsetXPx = startOffsetXPx,
                offsetYPx = startOffsetYPx,
                scaleFactor = safeStartScale
            )
        }

        val safeDensity = if (density.isFinite() && density > 0f) density else 1f
        val safeDeltaX = if (deltaX.isFinite()) deltaX else 0f
        val safeDeltaY = if (deltaY.isFinite()) deltaY else 0f

        val adjustsLeft = handle == ResizeHandle.LEFT ||
            handle == ResizeHandle.TOP_LEFT ||
            handle == ResizeHandle.BOTTOM_LEFT
        val adjustsRight = handle == ResizeHandle.RIGHT ||
            handle == ResizeHandle.TOP_RIGHT ||
            handle == ResizeHandle.BOTTOM_RIGHT
        val adjustsTop = handle == ResizeHandle.TOP ||
            handle == ResizeHandle.TOP_LEFT ||
            handle == ResizeHandle.TOP_RIGHT
        val adjustsBottom = handle == ResizeHandle.BOTTOM ||
            handle == ResizeHandle.BOTTOM_LEFT ||
            handle == ResizeHandle.BOTTOM_RIGHT

        val minWidthPx = (screenWidthPx * MIN_WIDTH_FRACTION).roundToInt().coerceAtLeast(1)
        val maxWidthPx = (screenWidthPx * MAX_WIDTH_FRACTION).roundToInt().coerceAtLeast(minWidthPx)
        val minHeightPx = (MIN_HEIGHT_DP * safeDensity).roundToInt().coerceAtLeast(1)
        val maxHeightPx = (MAX_HEIGHT_DP * safeDensity).roundToInt().coerceAtLeast(minHeightPx)

        var newWidth = safeStartW
        var newOffsetX = startOffsetXPx
        if (adjustsLeft || adjustsRight) {
            val rawW = if (adjustsLeft) safeStartW - safeDeltaX else safeStartW + safeDeltaX
            newWidth = rawW.roundToInt().coerceIn(minWidthPx, maxWidthPx)
            val appliedDeltaW = newWidth - safeStartW
            val candidateOffsetX = if (adjustsLeft) {
                startOffsetXPx - appliedDeltaW / 2
            } else {
                startOffsetXPx + appliedDeltaW / 2
            }
            val maxOffsetX = ((screenWidthPx - newWidth) / 2).coerceAtLeast(0)
            newOffsetX = candidateOffsetX.coerceIn(-maxOffsetX, maxOffsetX)
        }

        var newHeight = safeStartH
        var newOffsetY = startOffsetYPx
        val minOffsetY = (8f * safeDensity).roundToInt()
        val maxScreenOffsetY = (screenHeightPx * 0.85f).roundToInt().coerceAtLeast(minOffsetY)
        if (adjustsTop || adjustsBottom) {
            val rawH = if (adjustsTop) safeStartH - safeDeltaY else safeStartH + safeDeltaY
            newHeight = rawH.roundToInt().coerceIn(minHeightPx, maxHeightPx)
            val appliedDeltaH = newHeight - safeStartH
            if (adjustsBottom) {
                // Gravity.BOTTOM: offsetY grows upward; moving bottom edge down lowers offsetY
                // while keeping top edge (startOffsetYPx + safeStartH) anchored.
                val candidateOffsetY = startOffsetYPx - appliedDeltaH
                if (candidateOffsetY < minOffsetY) {
                    val maxAllowedDeltaH = (startOffsetYPx - minOffsetY).coerceAtLeast(0)
                    newHeight = (safeStartH + maxAllowedDeltaH).coerceIn(minHeightPx, maxHeightPx)
                    newOffsetY = (startOffsetYPx - (newHeight - safeStartH)).coerceIn(minOffsetY, maxScreenOffsetY)
                } else {
                    newOffsetY = candidateOffsetY.coerceIn(minOffsetY, maxScreenOffsetY)
                }
            } else {
                // Top handle: bottom edge stays anchored (offsetY unchanged)
                val maxAllowedHForScreen = (screenHeightPx - startOffsetYPx - minOffsetY).coerceAtLeast(minHeightPx)
                if (newHeight > maxAllowedHForScreen) {
                    newHeight = maxAllowedHForScreen.coerceIn(minHeightPx, maxHeightPx)
                }
                newOffsetY = startOffsetYPx.coerceIn(minOffsetY, maxScreenOffsetY)
            }
        }

        val widthFraction = (newWidth.toFloat() / screenWidthPx.toFloat())
            .coerceIn(MIN_WIDTH_FRACTION, MAX_WIDTH_FRACTION)
        val widthT = (widthFraction - MIN_WIDTH_FRACTION) / (MAX_WIDTH_FRACTION - MIN_WIDTH_FRACTION)
        val widthScale = HORIZONTAL_MIN_SCALE + widthT * (HORIZONTAL_MAX_SCALE - HORIZONTAL_MIN_SCALE)

        val heightDp = (newHeight.toFloat() / safeDensity).coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
        val heightT = (heightDp - MIN_HEIGHT_DP) / (MAX_HEIGHT_DP - MIN_HEIGHT_DP)
        val heightScale = MIN_SCALE_FACTOR + heightT * (MAX_SCALE_FACTOR - MIN_SCALE_FACTOR)

        val newScale = when {
            (adjustsLeft || adjustsRight) && (adjustsTop || adjustsBottom) ->
                ((widthScale + heightScale) * 0.5f).coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)
            adjustsLeft || adjustsRight ->
                widthScale.coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)
            adjustsTop || adjustsBottom ->
                heightScale.coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)
            else -> safeStartScale
        }

        return FreeResizeResult(
            widthPx = newWidth,
            heightPx = newHeight,
            offsetXPx = newOffsetX,
            offsetYPx = newOffsetY,
            scaleFactor = newScale
        )
    }

    fun computeEdgeResize(
        isLeftEdge: Boolean,
        startWidthPx: Int,
        startOffsetXPx: Int,
        deltaX: Float,
        screenWidthPx: Int
    ): EdgeResizeResult {
        val res = computeFreeResize(
            handle = if (isLeftEdge) ResizeHandle.LEFT else ResizeHandle.RIGHT,
            startWidthPx = startWidthPx,
            startHeightPx = 100,
            startOffsetXPx = startOffsetXPx,
            startOffsetYPx = 140,
            startScale = 1.0f,
            deltaX = deltaX,
            deltaY = 0f,
            screenWidthPx = screenWidthPx,
            screenHeightPx = 2400,
            density = 1f
        )
        return EdgeResizeResult(
            widthPx = res.widthPx,
            offsetXPx = res.offsetXPx,
            scaleFactor = res.scaleFactor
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
