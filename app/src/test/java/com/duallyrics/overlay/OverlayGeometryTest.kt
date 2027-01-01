package com.duallyrics.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayGeometryTest {

    private val screenW = 1000

    @Test
    fun `right edge drag right widens and anchors left edge`() {
        val startW = 600
        val startOffset = 0
        val res = OverlayGeometry.computeEdgeResize(
            isLeftEdge = false,
            startWidthPx = startW,
            startOffsetXPx = startOffset,
            deltaX = 100f,
            screenWidthPx = screenW
        )
        assertEquals(700, res.widthPx)
        assertEquals(50, res.offsetXPx)
        // Left edge stayed anchored: 0 - 600/2 = -300 vs 50 - 700/2 = -300
        assertEquals(startOffset - startW / 2, res.offsetXPx - res.widthPx / 2)
        assertTrue(res.scaleFactor > 0.90f)
    }

    @Test
    fun `right edge drag left shrinks below compact threshold`() {
        val res = OverlayGeometry.computeEdgeResize(
            isLeftEdge = false,
            startWidthPx = 700,
            startOffsetXPx = 20,
            deltaX = -200f,
            screenWidthPx = screenW
        )
        assertEquals(500, res.widthPx)
        assertEquals(-80, res.offsetXPx)
        assertEquals(20 - 700 / 2, res.offsetXPx - res.widthPx / 2)
        assertTrue(
            "Expected scaleFactor < 0.85 for 50% width, got ${res.scaleFactor}",
            res.scaleFactor < OverlayGeometry.COMPACT_SCALE_THRESHOLD
        )
    }

    @Test
    fun `left edge drag left widens and anchors right edge`() {
        val startW = 600
        val startOffset = 40
        val res = OverlayGeometry.computeEdgeResize(
            isLeftEdge = true,
            startWidthPx = startW,
            startOffsetXPx = startOffset,
            deltaX = -120f,
            screenWidthPx = screenW
        )
        assertEquals(720, res.widthPx)
        assertEquals(-20, res.offsetXPx)
        // Right edge stayed anchored: 40 + 600/2 = 340 vs -20 + 720/2 = 340
        assertEquals(startOffset + startW / 2, res.offsetXPx + res.widthPx / 2)
    }

    @Test
    fun `left edge drag right shrinks and anchors right edge`() {
        val startW = 700
        val startOffset = -10
        val res = OverlayGeometry.computeEdgeResize(
            isLeftEdge = true,
            startWidthPx = startW,
            startOffsetXPx = startOffset,
            deltaX = 160f,
            screenWidthPx = screenW
        )
        assertEquals(540, res.widthPx)
        assertEquals(70, res.offsetXPx)
        assertEquals(startOffset + startW / 2, res.offsetXPx + res.widthPx / 2)
    }

    @Test
    fun `edge resize clamps to min and max fractions and exact scale bounds`() {
        val minRes = OverlayGeometry.computeEdgeResize(
            isLeftEdge = false,
            startWidthPx = 600,
            startOffsetXPx = 0,
            deltaX = -900f,
            screenWidthPx = screenW
        )
        assertEquals(420, minRes.widthPx)
        assertEquals(-90, minRes.offsetXPx)
        assertEquals(0.68f, minRes.scaleFactor, 0.001f)

        val maxRes = OverlayGeometry.computeEdgeResize(
            isLeftEdge = true,
            startWidthPx = 600,
            startOffsetXPx = 0,
            deltaX = -900f,
            screenWidthPx = screenW
        )
        assertEquals(880, maxRes.widthPx)
        assertEquals(-140, maxRes.offsetXPx)
        assertEquals(1.30f, maxRes.scaleFactor, 0.001f)
    }

    @Test
    fun `edge resize handles invalid screen width safely`() {
        val res = OverlayGeometry.computeEdgeResize(
            isLeftEdge = false,
            startWidthPx = 500,
            startOffsetXPx = 12,
            deltaX = 50f,
            screenWidthPx = 0
        )
        assertEquals(500, res.widthPx)
        assertEquals(12, res.offsetXPx)
        assertEquals(1.0f, res.scaleFactor, 0.001f)
    }

    @Test
    fun `widthPxForScale stays consistent with linear scale mapping`() {
        assertEquals(420, OverlayGeometry.widthPxForScale(0.68f, screenW))
        assertEquals(880, OverlayGeometry.widthPxForScale(1.30f, screenW))
        val midW = OverlayGeometry.widthPxForScale(0.99f, screenW)
        assertEquals(650, midW)
    }

    @Test
    fun `center snap triggers inside and on threshold boundary`() {
        assertEquals(0 to true, OverlayGeometry.applyCenterSnap(0, 14))
        assertEquals(0 to true, OverlayGeometry.applyCenterSnap(14, 14))
        assertEquals(0 to true, OverlayGeometry.applyCenterSnap(-14, 14))
        assertEquals(15 to false, OverlayGeometry.applyCenterSnap(15, 14))
        assertEquals(-22 to false, OverlayGeometry.applyCenterSnap(-22, 14))
    }

    @Test
    fun `detectEdgeDock handles right and left positions and flings`() {
        assertEquals(DockSide.RIGHT, OverlayGeometry.detectEdgeDock(820f, 0f, screenW))
        assertEquals(DockSide.RIGHT, OverlayGeometry.detectEdgeDock(950f, -100f, screenW))
        assertEquals(DockSide.RIGHT, OverlayGeometry.detectEdgeDock(500f, 1200f, screenW))

        assertEquals(DockSide.LEFT, OverlayGeometry.detectEdgeDock(180f, 0f, screenW))
        assertEquals(DockSide.LEFT, OverlayGeometry.detectEdgeDock(50f, 100f, screenW))
        assertEquals(DockSide.LEFT, OverlayGeometry.detectEdgeDock(500f, -1200f, screenW))

        assertEquals(DockSide.NONE, OverlayGeometry.detectEdgeDock(500f, 300f, screenW))
        assertEquals(DockSide.NONE, OverlayGeometry.detectEdgeDock(819f, 1199f, screenW))
        assertEquals(DockSide.NONE, OverlayGeometry.detectEdgeDock(181f, -1199f, screenW))
        assertEquals(DockSide.NONE, OverlayGeometry.detectEdgeDock(950f, 2000f, 0))
    }

    @Test
    fun `isInsideDismissZone evaluates circular distance accurately`() {
        assertTrue(OverlayGeometry.isInsideDismissZone(500f, 1800f, 500f, 1800f, 76))
        assertTrue(OverlayGeometry.isInsideDismissZone(576f, 1800f, 500f, 1800f, 76))
        assertTrue(OverlayGeometry.isInsideDismissZone(550f, 1850f, 500f, 1800f, 76))
        assertFalse(OverlayGeometry.isInsideDismissZone(577f, 1800f, 500f, 1800f, 76))
        assertFalse(OverlayGeometry.isInsideDismissZone(555f, 1855f, 500f, 1800f, 76))
        assertFalse(OverlayGeometry.isInsideDismissZone(500f, 1800f, 500f, 1800f, 0))
    }
}
