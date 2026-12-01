package com.pockettv.launcher.remote

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs
import kotlin.math.hypot

class RemoteAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: RemoteAccessibilityService? = null
            private set

        val isEnabled: Boolean
            get() = instance != null
    }

    private enum class OverlayMode { NONE, FOCUS_BOX, CURSOR }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var overlayView: TvOverlayView? = null

    private var currentMode: OverlayMode = OverlayMode.NONE
    private var currentFocusRect: Rect? = null
    private var cursorX: Float = -1f
    private var cursorY: Float = -1f

    private val autoHideRunnable = Runnable {
        currentMode = OverlayMode.NONE
        overlayView?.clearOverlay()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        mainHandler.post { attachOverlay() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (currentMode == OverlayMode.FOCUS_BOX) {
                currentFocusRect = null
                overlayView?.clearOverlay()
            }
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onUnbind(intent: Intent?): Boolean {
        detachOverlay()
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        detachOverlay()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun goHome(): Boolean {
        mainHandler.post { hideOverlayNow() }
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }

    fun goBack(): Boolean {
        mainHandler.post {
            currentFocusRect = null
            if (currentMode == OverlayMode.FOCUS_BOX) {
                overlayView?.clearOverlay()
            }
        }
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun openRecents(): Boolean {
        mainHandler.post { hideOverlayNow() }
        return performGlobalAction(GLOBAL_ACTION_RECENTS)
    }

    fun launchIntent(intent: Intent): Boolean {
        return runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Moves a visible Roku-style highlight box between real buttons/cards inside
     * any app (Netflix, Disney+, YouTube, etc.), or auto-scrolls when reaching the edge.
     */
    fun navigateButton(direction: String): Boolean {
        mainHandler.post {
            ensureOverlayAttached()
            val dm = resources.displayMetrics
            val screenW = dm.widthPixels
            val screenH = dm.heightPixels

            val nodes = collectInteractiveRects(screenW, screenH)
            if (nodes.isEmpty()) {
                performSwipe(direction)
                return@post
            }

            val anchor = currentFocusRect
            if (anchor == null) {
                // Pick a sensible initial button near upper-left/center
                val initial = nodes.minByOrNull { r ->
                    hypot((r.centerX() - screenW * 0.35f).toDouble(), (r.centerY() - screenH * 0.35f).toDouble())
                } ?: nodes.first()
                selectFocusRect(initial)
                return@post
            }

            val next = findNextRectInDirection(anchor, nodes, direction)
            if (next != null) {
                selectFocusRect(next)
            } else {
                // Reached edge of visible buttons: scroll in that direction to reveal more content
                performSwipe(direction)
                currentFocusRect = null
                overlayView?.clearOverlay()
            }
        }
        return true
    }

    /**
     * Clicks either the active virtual pointer position or the highlighted button.
     */
    fun clickCurrentTarget(): Boolean {
        mainHandler.post {
            ensureOverlayAttached()
            val dm = resources.displayMetrics
            val tapX: Float
            val tapY: Float

            if (currentMode == OverlayMode.CURSOR && cursorX >= 0f && cursorY >= 0f) {
                tapX = cursorX
                tapY = cursorY
                overlayView?.flashClick(tapX, tapY)
            } else if (currentFocusRect != null) {
                val rect = currentFocusRect!!
                tapX = rect.centerX().toFloat()
                tapY = rect.centerY().toFloat()
                overlayView?.flashClick(tapX, tapY)
            } else {
                tapX = dm.widthPixels * 0.5f
                tapY = dm.heightPixels * 0.5f
            }

            scheduleAutoHide()
            dispatchTap(tapX, tapY)
        }
        return true
    }

    /**
     * Moves the on-screen virtual mouse pointer (used by the Touchpad in the Wi-Fi Remote).
     */
    fun moveCursor(dx: Float, dy: Float): Boolean {
        mainHandler.post {
            ensureOverlayAttached()
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat()
            val h = dm.heightPixels.toFloat()

            if (cursorX < 0f || cursorY < 0f) {
                cursorX = w * 0.5f
                cursorY = h * 0.5f
            }

            cursorX = (cursorX + dx).coerceIn(8f, (w - 8f).coerceAtLeast(8f))
            cursorY = (cursorY + dy).coerceIn(8f, (h - 8f).coerceAtLeast(8f))
            currentMode = OverlayMode.CURSOR
            currentFocusRect = null
            overlayView?.showCursor(cursorX, cursorY)
            scheduleAutoHide()
        }
        return true
    }

    fun clickAtCursor(): Boolean {
        mainHandler.post {
            ensureOverlayAttached()
            val dm = resources.displayMetrics
            if (cursorX < 0f || cursorY < 0f) {
                cursorX = dm.widthPixels * 0.5f
                cursorY = dm.heightPixels * 0.5f
            }
            currentMode = OverlayMode.CURSOR
            overlayView?.showCursor(cursorX, cursorY)
            overlayView?.flashClick(cursorX, cursorY)
            scheduleAutoHide()
            dispatchTap(cursorX, cursorY)
        }
        return true
    }

    fun performSwipe(direction: String): Boolean {
        val dm: DisplayMetrics = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f

        val path = Path()
        when (direction) {
            // Pressing "down" scrolls content downward (finger drags upward)
            "down", "scroll_down" -> {
                path.moveTo(cx, h * 0.72f)
                path.lineTo(cx, h * 0.28f)
            }
            "up", "scroll_up" -> {
                path.moveTo(cx, h * 0.28f)
                path.lineTo(cx, h * 0.72f)
            }
            "right", "scroll_right" -> {
                path.moveTo(w * 0.75f, cy)
                path.lineTo(w * 0.25f, cy)
            }
            "left", "scroll_left" -> {
                path.moveTo(w * 0.25f, cy)
                path.lineTo(w * 0.75f, cy)
            }
            else -> return false
        }

        val stroke = GestureDescription.StrokeDescription(path, 0L, 240L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun dispatchTap(x: Float, y: Float) {
        val safeX = x.coerceAtLeast(1f)
        val safeY = y.coerceAtLeast(1f)
        val path = Path().apply {
            moveTo(safeX, safeY)
            lineTo(safeX + 1f, safeY + 1f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    private fun selectFocusRect(rect: Rect) {
        currentFocusRect = rect
        currentMode = OverlayMode.FOCUS_BOX
        overlayView?.showFocusRect(rect)
        scheduleAutoHide()
    }

    private fun collectInteractiveRects(screenW: Int, screenH: Int): List<Rect> {
        val root = rootInActiveWindow ?: return emptyList()
        val collected = mutableListOf<Rect>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        var visited = 0
        val maxNodes = 450

        while (queue.isNotEmpty() && visited < maxNodes) {
            val node = queue.removeFirst()
            visited++

            val isVisible = node.isVisibleToUser
            if (isVisible) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val validSize = rect.width() >= 24 && rect.height() >= 24
                val onScreen = rect.right > 0 && rect.bottom > 0 && rect.left < screenW && rect.top < screenH
                val notFullScreenContainer = rect.width() < screenW * 0.94 || rect.height() < screenH * 0.90

                val isInteractive = node.isClickable ||
                    node.isFocusable ||
                    node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }

                if (isInteractive && validSize && onScreen && notFullScreenContainer) {
                    val clipped = Rect(
                        rect.left.coerceIn(0, screenW),
                        rect.top.coerceIn(0, screenH),
                        rect.right.coerceIn(0, screenW),
                        rect.bottom.coerceIn(0, screenH)
                    )
                    val duplicate = collected.any { existing ->
                        abs(existing.centerX() - clipped.centerX()) < 16 &&
                            abs(existing.centerY() - clipped.centerY()) < 16 &&
                            abs(existing.width() - clipped.width()) < 36
                    }
                    if (!duplicate) {
                        collected.add(clipped)
                    }
                }

                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i)
                    if (child != null) {
                        queue.add(child)
                    }
                }
            }
        }

        return collected
    }

    private fun findNextRectInDirection(anchor: Rect, candidates: List<Rect>, direction: String): Rect? {
        val ax = anchor.centerX().toFloat()
        val ay = anchor.centerY().toFloat()

        var best: Rect? = null
        var bestScore = Double.MAX_VALUE

        for (c in candidates) {
            if (abs(c.centerX() - anchor.centerX()) < 8 && abs(c.centerY() - anchor.centerY()) < 8) {
                continue
            }
            val cx = c.centerX().toFloat()
            val cy = c.centerY().toFloat()
            val dx = cx - ax
            val dy = cy - ay

            val matchesDirection = when (direction) {
                "right" -> dx > 12f
                "left" -> dx < -12f
                "down" -> dy > 12f
                "up" -> dy < -12f
                else -> false
            }
            if (!matchesDirection) continue

            val primary = when (direction) {
                "right", "left" -> abs(dx)
                else -> abs(dy)
            }
            val secondary = when (direction) {
                "right", "left" -> abs(dy)
                else -> abs(dx)
            }

            // Strongly prefer buttons aligned in the same row/column
            val score = primary.toDouble() + (secondary.toDouble() * 2.6)
            if (score < bestScore) {
                bestScore = score
                best = c
            }
        }

        return best
    }

    private fun ensureOverlayAttached() {
        if (overlayView == null) {
            attachOverlay()
        }
    }

    private fun attachOverlay() {
        if (overlayView != null) return
        runCatching {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = TvOverlayView(this)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            wm.addView(view, params)
            windowManager = wm
            overlayView = view
        }
    }

    private fun detachOverlay() {
        mainHandler.removeCallbacks(autoHideRunnable)
        val view = overlayView
        val wm = windowManager
        overlayView = null
        windowManager = null
        if (view != null && wm != null) {
            runCatching { wm.removeView(view) }
        }
    }

    private fun hideOverlayNow() {
        mainHandler.removeCallbacks(autoHideRunnable)
        currentMode = OverlayMode.NONE
        currentFocusRect = null
        overlayView?.clearOverlay()
    }

    private fun scheduleAutoHide() {
        mainHandler.removeCallbacks(autoHideRunnable)
        mainHandler.postDelayed(autoHideRunnable, 9000L)
    }

    private class TvOverlayView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density

        private var focusRect: RectF? = null
        private var pointerX: Float = -1f
        private var pointerY: Float = -1f
        private var rippleX: Float = -1f
        private var rippleY: Float = -1f
        private var showRipple: Boolean = false

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#CC8B5CF6")
            strokeWidth = 7f * density
        }

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = 3f * density
        }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#248B5CF6")
        }

        private val cursorShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#88000000")
        }

        private val cursorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }

        private val cursorRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#8B5CF6")
            strokeWidth = 3.5f * density
        }

        private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#E0A78BFA")
            strokeWidth = 4f * density
        }

        fun showFocusRect(rect: Rect) {
            focusRect = RectF(rect)
            pointerX = -1f
            pointerY = -1f
            invalidate()
        }

        fun showCursor(x: Float, y: Float) {
            focusRect = null
            pointerX = x
            pointerY = y
            invalidate()
        }

        fun flashClick(x: Float, y: Float) {
            rippleX = x
            rippleY = y
            showRipple = true
            invalidate()
            postDelayed({
                showRipple = false
                invalidate()
            }, 200L)
        }

        fun clearOverlay() {
            focusRect = null
            pointerX = -1f
            pointerY = -1f
            showRipple = false
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)

            focusRect?.let { rect ->
                val radius = 12f * density
                canvas.drawRoundRect(rect, radius, radius, fillPaint)
                canvas.drawRoundRect(rect, radius, radius, glowPaint)
                canvas.drawRoundRect(rect, radius, radius, strokePaint)
            }

            if (pointerX >= 0f && pointerY >= 0f) {
                val r = 11f * density
                canvas.drawCircle(pointerX, pointerY, r + 3f * density, cursorShadowPaint)
                canvas.drawCircle(pointerX, pointerY, r, cursorFillPaint)
                canvas.drawCircle(pointerX, pointerY, r, cursorRingPaint)
            }

            if (showRipple && rippleX >= 0f && rippleY >= 0f) {
                canvas.drawCircle(rippleX, rippleY, 22f * density, ripplePaint)
            }
        }
    }
}
