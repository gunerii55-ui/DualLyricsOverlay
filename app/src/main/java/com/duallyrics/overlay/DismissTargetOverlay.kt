package com.duallyrics.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Non-touchable bottom-center PiP dismiss target showing a soft dark scrim
 * and a floating 56dp glass X circle that magnetizes crimson when hovered.
 */
class DismissTargetOverlay(
    private val context: Context,
    private val windowManager: WindowManager
) {
    companion object {
        private const val TAG = "DismissTargetOverlay"
        private const val CONTAINER_HEIGHT_DP = 130f
        private const val CIRCLE_SIZE_DP = 56f
        private const val CIRCLE_BOTTOM_MARGIN_DP = 34f
        private const val X_ICON_SIZE_DP = 22f
    }

    private val density = context.resources.displayMetrics.density
    private val normalFillColor = Color.parseColor("#99181822")
    private val activeFillColor = Color.parseColor("#E53935")
    private val normalStrokeColor = Color.parseColor("#55FFFFFF")
    private val activeStrokeColor = Color.parseColor("#99FFFFFF")

    private var currentFillColor = normalFillColor
    private var colorAnimator: ValueAnimator? = null
    private var isAdded = false
    private var isShowing = false
    private var isMagnetActive = false

    private val circleBackground = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(normalFillColor)
        setStroke((1.2f * density).toInt().coerceAtLeast(1), normalStrokeColor)
    }

    private val scrimView = View(context).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(
                Color.parseColor("#B808080E"),
                Color.parseColor("#4408080E"),
                Color.TRANSPARENT
            )
        )
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    }

    private val circleView = FrameLayout(context).apply {
        background = circleBackground
        val sizePx = (CIRCLE_SIZE_DP * density).toInt()
        layoutParams = FrameLayout.LayoutParams(sizePx, sizePx).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = (CIRCLE_BOTTOM_MARGIN_DP * density).toInt()
        }
        val iconSizePx = (X_ICON_SIZE_DP * density).toInt()
        addView(
            ImageView(context).apply {
                setImageDrawable(OverlayIcons.closeXDrawable(density, Color.WHITE))
                layoutParams = FrameLayout.LayoutParams(iconSizePx, iconSizePx, Gravity.CENTER)
            }
        )
    }

    private val root = FrameLayout(context).apply {
        visibility = View.GONE
        alpha = 0f
        addView(scrimView)
        addView(circleView)
    }

    private val layoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        (CONTAINER_HEIGHT_DP * density).toInt(),
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
    }

    private fun ensureAdded() {
        if (isAdded) return
        try {
            windowManager.addView(root, layoutParams)
            isAdded = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to add dismiss target overlay", e)
        }
    }

    fun show() {
        ensureAdded()
        if (!isAdded || isShowing) return
        isShowing = true
        isMagnetActive = false

        colorAnimator?.cancel()
        currentFillColor = normalFillColor
        circleBackground.setColor(normalFillColor)
        circleBackground.setStroke((1.2f * density).toInt().coerceAtLeast(1), normalStrokeColor)

        root.animate().cancel()
        circleView.animate().cancel()

        root.visibility = View.VISIBLE
        root.alpha = 0f
        root.animate()
            .alpha(1f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        circleView.translationY = 48f * density
        circleView.scaleX = 0.72f
        circleView.scaleY = 0.72f
        circleView.animate()
            .translationY(0f)
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setDuration(240L)
            .setInterpolator(OvershootInterpolator(1.35f))
            .start()
    }

    fun setMagnetActive(active: Boolean) {
        if (isMagnetActive == active) return
        isMagnetActive = active

        val targetScale = if (active) 1.22f else 1.0f
        val targetFill = if (active) activeFillColor else normalFillColor
        val targetStroke = if (active) activeStrokeColor else normalStrokeColor

        circleView.animate().cancel()
        circleView.animate()
            .scaleX(targetScale)
            .scaleY(targetScale)
            .setDuration(150L)
            .setInterpolator(
                if (active) OvershootInterpolator(1.25f) else DecelerateInterpolator()
            )
            .start()

        colorAnimator?.cancel()
        val strokeWidthPx = (1.2f * density).toInt().coerceAtLeast(1)
        colorAnimator = ValueAnimator.ofArgb(currentFillColor, targetFill).apply {
            duration = 150L
            addUpdateListener { anim ->
                val color = anim.animatedValue as Int
                currentFillColor = color
                circleBackground.setColor(color)
                circleBackground.setStroke(strokeWidthPx, targetStroke)
            }
            start()
        }
    }

    fun getTargetCenterPx(): Pair<Float, Float> {
        if (isAdded && circleView.isAttachedToWindow && circleView.width > 0 && circleView.height > 0) {
            val loc = IntArray(2)
            circleView.getLocationOnScreen(loc)
            val centerX = loc[0] + circleView.width / 2f
            val centerY = loc[1] + circleView.height / 2f
            return centerX to centerY
        }
        val dm = context.resources.displayMetrics
        val fallbackX = dm.widthPixels / 2f
        val fallbackY = dm.heightPixels - (CIRCLE_BOTTOM_MARGIN_DP + CIRCLE_SIZE_DP / 2f) * density
        return fallbackX to fallbackY
    }

    fun hide() {
        if (!isShowing) return
        isShowing = false
        isMagnetActive = false

        colorAnimator?.cancel()
        root.animate().cancel()
        circleView.animate().cancel()

        circleView.animate()
            .translationY(40f * density)
            .scaleX(0.8f)
            .scaleY(0.8f)
            .setDuration(150L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        root.animate()
            .alpha(0f)
            .setDuration(160L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (!isShowing) {
                    root.visibility = View.GONE
                    currentFillColor = normalFillColor
                    circleBackground.setColor(normalFillColor)
                    circleBackground.setStroke(
                        (1.2f * density).toInt().coerceAtLeast(1),
                        normalStrokeColor
                    )
                }
            }
            .start()
    }

    fun destroy() {
        isShowing = false
        isMagnetActive = false
        colorAnimator?.cancel()
        colorAnimator = null
        root.animate().cancel()
        circleView.animate().cancel()
        if (isAdded) {
            try {
                if (root.isAttachedToWindow) {
                    windowManager.removeView(root)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed removing dismiss target overlay", e)
            } finally {
                isAdded = false
            }
        }
    }
}
