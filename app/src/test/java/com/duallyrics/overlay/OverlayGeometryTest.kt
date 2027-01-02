package com.duallyrics.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayGeometryTest {

    private val screenW = 1000
    private val screenH = 2400
    private val density = 1f

    @Test
    fun `hitTestResizeHandle prioritizes all 4 corners over edges`() {
        val w = 600
        val h = 200
        val corner = 34
        val edge = 26

        assertEquals(ResizeHandle.TOP_LEFT, OverlayGeometry.hitTestResizeHandle(10f, 10f, w, h, corner, edge))
        assertEquals(ResizeHandle.TOP_LEFT, OverlayGeometry.hitTestResizeHandle(34f, 34f, w, h, corner, edge))
        assertEquals(ResizeHandle.TOP_RIGHT, OverlayGeometry.hitTestResizeHandle(590f, 10f, w, h, corner, edge))
        assertEquals(ResizeHandle.TOP_RIGHT, OverlayGeometry.hitTestResizeHandle(566f, 34f, w, h, corner, edge))
        assertEquals(ResizeHandle.BOTTOM_LEFT, OverlayGeometry.hitTestResizeHandle(10f, 190f, w, h, corner, edge))
        assertEquals(ResizeHandle.BOTTOM_LEFT, OverlayGeometry.hitTestResizeHandle(34f, 166f, w, h, corner, edge))
        assertEquals(ResizeHandle.BOTTOM_RIGHT, OverlayGeometry.hitTestResizeHandle(590f, 190f, w, h, corner, edge))
        assertEquals(ResizeHandle.BOTTOM_RIGHT, OverlayGeometry.hitTestResizeHandle(566f, 166f, w, h, corner, edge))
    }

    @Test
    fun `hitTestResizeHandle detects all 4 edges and center drag zone`() {
        val w = 600
        val h = 200
        val corner = 34
        val edge = 26

        assertEquals(ResizeHandle.LEFT, OverlayGeometry.hitTestResizeHandle(12f, 100f, w, h, corner, edge))
        assertEquals(ResizeHandle.RIGHT, OverlayGeometry.hitTestResizeHandle(588f, 100f, w, h, corner, edge))
        assertEquals(ResizeHandle.TOP, OverlayGeometry.hitTestResizeHandle(300f, 12f, w, h, corner, edge))
        assertEquals(ResizeHandle.BOTTOM, OverlayGeometry.hitTestResizeHandle(300f, 188f, w, h, corner, edge))
        assertEquals(ResizeHandle.NONE, OverlayGeometry.hitTestResizeHandle(300f, 100f, w, h, corner, edge))
        assertEquals(ResizeHandle.NONE, OverlayGeometry.hitTestResizeHandle(10f, 10f, 0, h, corner, edge))
        assertEquals(ResizeHandle.NONE, OverlayGeometry.hitTestResizeHandle(Float.NaN, 10f, w, h, corner, edge))
    }

    @Test
    fun `computeFreeResize LEFT and RIGHT anchor opposite horizontal edges`() {
        val rightRes = OverlayGeometry.computeFreeResize(
            handle = ResizeHandle.RIGHT,
            startWidthPx = 600,
            startHeightPx = 120,
            startOffsetXPx = 0,
            startOffsetYPx = 140,
            startScale = 1.0f,
            deltaX = 120f,
            deltaY = 40f,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            density = density
        )
        assertEquals(720, rightRes.widthPx)
        assertEquals(120, rightRes.heightPx)
        assertEquals(60, rightRes.offsetXPx)
        assertEquals(140, rightRes.offsetYPx)
        // Left edge invariant: 0 - 300 == 60 - 360
        assertEquals(-300, rightRes.offsetXPx - rightRes.widthPx / 2)

        val leftRes = OverlayGeometry.computeFreeResize(
            handle = ResizeHandle.LEFT,
            startWidthPx = 600,
            startHeightPx = 120,
            startOffsetXPx = 40,
            startOffsetYPx = 140,
            startScale = 1.0f,
            deltaX = -100f,
            deltaY = -30f,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            density = density
        )
        assertEquals(700, leftRes.widthPx)
        assertEquals(120, leftRes.heightPx)
        assertEquals(-10, leftRes.offsetXPx)
        assertEquals(140, leftRes.offsetYPx)
        // Right edge invariant: 40 + 300 == -10 + 350
        assertEquals(340, leftRes.offsetXPx + leftRes.widthPx / 2)
    }

    @Test
    fun `computeFreeResize TOP and BOTTOM respect Gravity BOTTOM anchoring`() {
        // TOP dragged UP (deltaY < 0) grows height, bottom edge (offsetY) stays fixed
        val topGrow = OverlayGeometry.computeFreeResize(
            handle = ResizeHandle.TOP,
            startWidthPx = 600,
            startHeightPx = 100,
            startOffsetXPx = 0,
            startOffsetYPx = 140,
            startScale = 1.0f,
            deltaX = 50f,
            deltaY = -60f,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            density = density
        )
        assertEquals(600, topGrow.widthPx)
        assertEquals(160, topGrow.heightPx)
        assertEquals(140, topGrow.offsetYPx)
        assertTrue(topGrow.scaleFactor > 1.2f)

        // BOTTOM dragged DOWN (deltaY > 0) grows height and lowers offsetY so top edge stays fixed
        val bottomGrow = OverlayGeometry.computeFreeResize(
            handle = ResizeHandle.BOTTOM,
            startWidthPx = 600,
            startHeightPx = 100,
            startOffsetXPx = 0,
            startOffsetYPx = 200,
            startScale = 1.0f,
            deltaX = -50f,
            deltaY = 50f,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            density = density
        )
        assertEquals(600, bottomGrow.widthPx)
        assertEquals(150, bottomGrow.heightPx)
        assertEquals(150, bottomGrow.offsetYPx)
        // Top edge invariant: 200 + 100 == 150 + 150
        assertEquals(300, bottomGrow.offsetYPx + bottomGrow.heightPx)
    }

    @Test
    fun `computeFreeResize all 4 diagonal corners anchor opposite corner and blend scale`() {
        val startW = 600
        val startH = 120
        val startX = 0
        val startY = 200

        // TOP_LEFT dragged up-left -> grows both; bottom-right corner stays anchored
        val tl = OverlayGeometry.computeFreeResize(
            ResizeHandle.TOP_LEFT, startW, startH, startX, startY, 1.0f,
            deltaX = -80f, deltaY = -40f, screenW, screenH, density
        )
        assertEquals(680, tl.widthPx)
        assertEquals(160, tl.heightPx)
        assertEquals(startX + startW / 2, tl.offsetXPx + tl.widthPx / 2)
        assertEquals(startY, tl.offsetYPx)

        // TOP_RIGHT dragged up-right -> grows both; bottom-left corner stays anchored
        val tr = OverlayGeometry.computeFreeResize(
            ResizeHandle.TOP_RIGHT, startW, startH, startX, startY, 1.0f,
            deltaX = 80f, deltaY = -40f, screenW, screenH, density
        )
        assertEquals(680, tr.widthPx)
        assertEquals(160, tr.heightPx)
        assertEquals(startX - startW / 2, tr.offsetXPx - tr.widthPx / 2)
        assertEquals(startY, tr.offsetYPx)

        // BOTTOM_LEFT dragged down-left -> grows both; top-right corner stays anchored
        val bl = OverlayGeometry.computeFreeResize(
            ResizeHandle.BOTTOM_LEFT, startW, startH, startX, startY, 1.0f,
            deltaX = -80f, deltaY = 40f, screenW, screenH, density
        )
        assertEquals(680, bl.widthPx)
        assertEquals(160, bl.heightPx)
        assertEquals(startX + startW / 2, bl.offsetXPx + bl.widthPx / 2)
        assertEquals(startY + startH, bl.offsetYPx + bl.heightPx)

        // BOTTOM_RIGHT dragged down-right -> grows both; top-left corner stays anchored
        val br = OverlayGeometry.computeFreeResize(
            ResizeHandle.BOTTOM_RIGHT, startW, startH, startX, startY, 1.0f,
            deltaX = 80f, deltaY = 40f, screenW, screenH, density
        )
        assertEquals(680, br.widthPx)
        assertEquals(160, br.heightPx)
        assertEquals(startX - startW / 2, br.offsetXPx - br.widthPx / 2)
        assertEquals(startY + startH, br.offsetYPx + br.heightPx)

        // Diagonal shrink crosses compact threshold < 0.85f
        val shrink = OverlayGeometry.computeFreeResize(
            ResizeHandle.BOTTOM_RIGHT, 600, 120, 0, 200, 1.0f,
            deltaX = -220f, deltaY = -60f, screenW, screenH, density
        )
        assertTrue(
            "Expected diagonal shrink scale < 0.85f, got ${shrink.scaleFactor}",
            shrink.scaleFactor < OverlayGeometry.COMPACT_SCALE_THRESHOLD
        )
    }

    @Test
    fun `computeFreeResize clamps width height offset and scale bounds cleanly`() {
        val minCorner = OverlayGeometry.computeFreeResize(
            ResizeHandle.TOP_LEFT, 600, 120, 0, 140, 1.0f,
            deltaX = 900f, deltaY = 900f, screenW, screenH, density = 2f
        )
        assertEquals(360, minCorner.widthPx)
        assertEquals(112, minCorner.heightPx) // 56dp * 2
        assertEquals(0.625f, minCorner.scaleFactor, 0.002f)

        val maxTop = OverlayGeometry.computeFreeResize(
            ResizeHandle.TOP, 600, 120, 0, 140, 1.0f,
            deltaX = 0f, deltaY = -2000f, screenW, screenH, density = 2f
        )
        assertEquals(480, maxTop.heightPx) // 240dp * 2
        assertEquals(1.85f, maxTop.scaleFactor, 0.001f)

        // Bottom edge drag clamped on-screen while preserving top edge anchor
        val bottomClamp = OverlayGeometry.computeFreeResize(
            ResizeHandle.BOTTOM, 600, 100, 0, 30, 1.0f,
            deltaX = 0f, deltaY = 100f, screenW, screenH, density = 1f
        )
        assertEquals(8, bottomClamp.offsetYPx)
        assertEquals(122, bottomClamp.heightPx)
        assertEquals(130, bottomClamp.offsetYPx + bottomClamp.heightPx)

        // Pure horizontal min/max scales
        val hMin = OverlayGeometry.computeFreeResize(
            ResizeHandle.RIGHT, 600, 120, 0, 140, 1.0f,
            deltaX = -900f, deltaY = 0f, screenW, screenH, density = 1f
        )
        assertEquals(360, hMin.widthPx)
        assertEquals(0.65f, hMin.scaleFactor, 0.001f)

        val hMax = OverlayGeometry.computeFreeResize(
            ResizeHandle.RIGHT, 600, 120, 0, 140, 1.0f,
            deltaX = 900f, deltaY = 0f, screenW, screenH, density = 1f
        )
        assertEquals(940, hMax.widthPx)
        assertEquals(1.35f, hMax.scaleFactor, 0.001f)
        assertTrue(hMax.offsetXPx in -30..30)
    }

    @Test
    fun `computeFreeResize handles NONE invalid screen and NaN safely`() {
        val noneRes = OverlayGeometry.computeFreeResize(
            ResizeHandle.NONE, 500, 100, 12, 140, 1.0f,
            deltaX = 50f, deltaY = 50f, screenW, screenH, density
        )
        assertEquals(500, noneRes.widthPx)
        assertEquals(100, noneRes.heightPx)
        assertEquals(12, noneRes.offsetXPx)
        assertEquals(140, noneRes.offsetYPx)

        val nanRes = OverlayGeometry.computeFreeResize(
            ResizeHandle.BOTTOM_RIGHT, 500, 100, 12, 140, 1.0f,
            deltaX = Float.NaN, deltaY = Float.POSITIVE_INFINITY, screenW, screenH, density
        )
        assertEquals(500, nanRes.widthPx)
        assertEquals(100, nanRes.heightPx)
    }

    @Test
    fun `computeEdgeResize backward wrapper shrinks below compact threshold and clamps`() {
        val res = OverlayGeometry.computeEdgeResize(
            isLeftEdge = false,
            startWidthPx = 700,
            startOffsetXPx = 20,
            deltaX = -220f,
            screenWidthPx = screenW
        )
        assertEquals(480, res.widthPx)
        assertEquals(-90, res.offsetXPx)
        assertEquals(20 - 350, res.offsetXPx - res.widthPx / 2)
        assertTrue(
            "Expected scaleFactor < 0.85 for 48% width, got ${res.scaleFactor}",
            res.scaleFactor < OverlayGeometry.COMPACT_SCALE_THRESHOLD
        )

        val invalid = OverlayGeometry.computeEdgeResize(
            isLeftEdge = false,
            startWidthPx = 500,
            startOffsetXPx = 12,
            deltaX = 50f,
            screenWidthPx = 0
        )
        assertEquals(500, invalid.widthPx)
        assertEquals(12, invalid.offsetXPx)
        assertEquals(1.0f, invalid.scaleFactor, 0.001f)
    }

    @Test
    fun `widthPxForScale stays consistent with linear scale mapping`() {
        assertEquals(360, OverlayGeometry.widthPxForScale(0.60f, screenW))
        assertEquals(940, OverlayGeometry.widthPxForScale(1.85f, screenW))
        val midW = OverlayGeometry.widthPxForScale(1.225f, screenW)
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

    @Test
    fun `OverlayConfig defaults have both original and translation enabled`() {
        val cfg = OverlayConfig()
        assertTrue(cfg.showOriginalLyrics)
        assertTrue(cfg.showTranslatedLyrics)
    }

    @Test
    fun `withOriginalToggle supports all valid modes and flips translation on when needed`() {
        val dual = OverlayConfig(showOriginalLyrics = true, showTranslatedLyrics = true)
        val trOnly = dual.withOriginalToggle(false)
        assertFalse(trOnly.showOriginalLyrics)
        assertTrue(trOnly.showTranslatedLyrics)

        val backToDual = trOnly.withOriginalToggle(true)
        assertTrue(backToDual.showOriginalLyrics)
        assertTrue(backToDual.showTranslatedLyrics)

        val origOnly = OverlayConfig(showOriginalLyrics = true, showTranslatedLyrics = false)
        val oneTapToTr = origOnly.withOriginalToggle(false)
        assertFalse(oneTapToTr.showOriginalLyrics)
        assertTrue(oneTapToTr.showTranslatedLyrics)

        val invalidBothOff = OverlayConfig(showOriginalLyrics = false, showTranslatedLyrics = false)
        val guardedOff = invalidBothOff.withOriginalToggle(false)
        assertFalse(guardedOff.showOriginalLyrics)
        assertTrue(guardedOff.showTranslatedLyrics)

        val guardedOn = invalidBothOff.withOriginalToggle(true)
        assertTrue(guardedOn.showOriginalLyrics)
        assertFalse(guardedOn.showTranslatedLyrics)
    }

    @Test
    fun `withTranslatedToggle supports all valid modes and flips original on when needed`() {
        val dual = OverlayConfig(showOriginalLyrics = true, showTranslatedLyrics = true)
        val origOnly = dual.withTranslatedToggle(false)
        assertTrue(origOnly.showOriginalLyrics)
        assertFalse(origOnly.showTranslatedLyrics)

        val backToDual = origOnly.withTranslatedToggle(true)
        assertTrue(backToDual.showOriginalLyrics)
        assertTrue(backToDual.showTranslatedLyrics)

        val trOnly = OverlayConfig(showOriginalLyrics = false, showTranslatedLyrics = true)
        val oneTapToOrig = trOnly.withTranslatedToggle(false)
        assertTrue(oneTapToOrig.showOriginalLyrics)
        assertFalse(oneTapToOrig.showTranslatedLyrics)

        val invalidBothOff = OverlayConfig(showOriginalLyrics = false, showTranslatedLyrics = false)
        val guardedOff = invalidBothOff.withTranslatedToggle(false)
        assertTrue(guardedOff.showOriginalLyrics)
        assertFalse(guardedOff.showTranslatedLyrics)

        val guardedOn = invalidBothOff.withTranslatedToggle(true)
        assertFalse(guardedOn.showOriginalLyrics)
        assertTrue(guardedOn.showTranslatedLyrics)
    }

    @Test
    fun `OverlaySettingsStore sanitize never leaves both switches off`() {
        val forcedDual = OverlaySettingsStore.sanitize(
            OverlayConfig(showOriginalLyrics = false, showTranslatedLyrics = false)
        )
        assertTrue(forcedDual.showOriginalLyrics)
        assertTrue(forcedDual.showTranslatedLyrics)

        val origOnly = OverlaySettingsStore.sanitize(
            OverlayConfig(showOriginalLyrics = true, showTranslatedLyrics = false)
        )
        assertTrue(origOnly.showOriginalLyrics)
        assertFalse(origOnly.showTranslatedLyrics)

        val trOnly = OverlaySettingsStore.sanitize(
            OverlayConfig(showOriginalLyrics = false, showTranslatedLyrics = true)
        )
        assertFalse(trOnly.showOriginalLyrics)
        assertTrue(trOnly.showTranslatedLyrics)
    }

    @Test
    fun `toggle sequence never produces both switches disabled`() {
        var cfg = OverlayConfig()
        val ops: List<(OverlayConfig) -> OverlayConfig> = listOf(
            { it.withOriginalToggle(false) },
            { it.withTranslatedToggle(false) },
            { it.withOriginalToggle(false) },
            { it.withTranslatedToggle(true) },
            { it.withOriginalToggle(true) },
            { it.withTranslatedToggle(false) },
            { it.withOriginalToggle(false) },
            { it.withTranslatedToggle(false) }
        )
        for (op in ops) {
            cfg = op(cfg)
            assertTrue(
                "At least one subtitle switch must remain ON, got orig=${cfg.showOriginalLyrics}, tr=${cfg.showTranslatedLyrics}",
                cfg.showOriginalLyrics || cfg.showTranslatedLyrics
            )
        }
    }
}
