package com.phoneai.convo.assist

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.phoneai.convo.MainActivity
import com.phoneai.convo.R
import com.phoneai.convo.llm.AppSettings
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Small, low-distraction overlay trigger. The assistant panel itself remains a
 * VoiceInteractionSession; this service only owns the always-on-top trigger.
 */
class FloatingBallService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var settings: AppSettings
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var ballContainer: FrameLayout? = null
    private var ballView: FloatingBallView? = null
    private var positionAnimator: ValueAnimator? = null
    private var screenWidthPx = 0
    private var screenHeightPx = 0
    private var ballSizePx = 0
    private var peekVisiblePx = 0
    private var touchSlopPx = 0
    private var downRawX = 0f
    private var downRawY = 0f
    private var initialX = 0
    private var initialY = 0
    private var dragging = false
    private var longPressTriggered = false
    private var menuView: LinearLayout? = null
    private var menuLayoutParams: WindowManager.LayoutParams? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable {
        if (!dragging && ballView != null) {
            longPressTriggered = true
            ballView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            FloatingBallTrace.info("long press detected x=${layoutParams.x} y=${layoutParams.y}")
            showLongPressMenu()
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        settings = AppSettings(this)
        windowManager = getSystemService(WindowManager::class.java)
        touchSlopPx = ViewConfiguration.get(this).scaledTouchSlop
        updateDisplayMetrics()
        FloatingBallTrace.info(
            "service created enabled=${settings.floatingBallEnabled} peeked=${settings.floatingBallPeeked} " +
                "screen=${screenWidthPx}x$screenHeightPx",
        )
        createNotificationChannel()
        startForegroundCompat()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        FloatingBallTrace.info("service command action=${intent?.action ?: "<null>"} flags=$flags startId=$startId")
        when (intent?.action) {
            FloatingBallController.ACTION_START -> {
                if (settings.floatingBallEnabled && FloatingBallController.canDrawOverlays(this)) {
                    FloatingBallTrace.info("start accepted peeked=${settings.floatingBallPeeked}")
                    showBall()
                } else {
                    FloatingBallTrace.info("start ignored enabled=${settings.floatingBallEnabled} overlay=${FloatingBallController.canDrawOverlays(this)}")
                    removeBall()
                    stopSelf()
                }
            }
            FloatingBallController.ACTION_STOP -> {
                FloatingBallTrace.info("stop command: removing ball and foreground notification")
                removeBall()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            FloatingBallController.ACTION_SHOW -> {
                if (settings.floatingBallEnabled && FloatingBallController.canDrawOverlays(this)) {
                    FloatingBallTrace.info("show command peeked=${settings.floatingBallPeeked}")
                    showBall()
                }
            }
            FloatingBallController.ACTION_HIDE -> {
                FloatingBallTrace.info("hide command: removing ball for session")
                removeBall()
            }
            FloatingBallController.ACTION_REFRESH -> {
                if (settings.floatingBallEnabled && FloatingBallController.canDrawOverlays(this)) {
                    FloatingBallTrace.info("refresh command peeked=${settings.floatingBallPeeked} autoHide=${settings.floatingBallAutoHideAtEdge}")
                    refreshBallSettings()
                    showBall()
                } else {
                    FloatingBallTrace.info("refresh ignored enabled=${settings.floatingBallEnabled}")
                    removeBall()
                }
            }
            null -> {
                if (settings.floatingBallEnabled && FloatingBallController.canDrawOverlays(this)) {
                    FloatingBallTrace.info("system restart restore peeked=${settings.floatingBallPeeked}")
                    showBall()
                } else {
                    FloatingBallTrace.info("system restart ignored enabled=${settings.floatingBallEnabled}")
                    removeBall()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        FloatingBallTrace.info("service destroyed")
        positionAnimator?.cancel()
        dismissFloatingMenu()
        removeBall()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun showBall() {
        if (ballView != null) {
            syncBallPeekState()
            FloatingBallTrace.info("showBall skipped: view already attached")
            return
        }
        if (!FloatingBallController.canDrawOverlays(this)) {
            FloatingBallTrace.warn("showBall blocked: overlay permission is missing")
            return
        }
        updateDisplayMetrics()
        layoutParams = WindowManager.LayoutParams(
            ballSizePx,
            ballSizePx,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val savedX = settings.floatingBallX
            val savedY = settings.floatingBallY
            x = if (savedX == Int.MIN_VALUE) {
                screenWidthPx - ballSizePx - dp(12f)
            } else {
                savedX
            }.let { storedX ->
                if (settings.floatingBallPeeked && storedX < 0) 0 else storedX
            }.coerceIn(0, (screenWidthPx - ballSizePx).coerceAtLeast(0))
            y = if (savedY == Int.MIN_VALUE) {
                (screenHeightPx - ballSizePx) / 2
            } else {
                savedY
            }.coerceIn(0, (screenHeightPx - ballSizePx).coerceAtLeast(0))
        }
        val edge = if (layoutParams.x + ballSizePx / 2 < screenWidthPx / 2) Edge.LEFT else Edge.RIGHT
        val view = FloatingBallView(this)
        view.contentDescription = "打开 PhoneAI 悬浮窗"
        view.setOnTouchListener { _, event -> handleTouch(event) }
        val container = FrameLayout(this).apply {
            clipChildren = true
            clipToPadding = true
            setWillNotDraw(true)
        }
        container.addView(view, FrameLayout.LayoutParams(ballSizePx, ballSizePx))
        ballContainer = container
        ballView = view
        syncBallPeekState()
        try {
            windowManager.addView(container, layoutParams)
            FloatingBallTrace.info(
                "ball attached windowX=${layoutParams.x} y=${layoutParams.y} peeked=${settings.floatingBallPeeked} edge=$edge",
            )
        } catch (e: SecurityException) {
            ballContainer = null
            ballView = null
            settings.floatingBallEnabled = false
            FloatingBallTrace.warn("overlay permission was revoked", e)
        } catch (e: RuntimeException) {
            ballContainer = null
            ballView = null
            FloatingBallTrace.warn("add floating ball failed", e)
        }
    }

    private fun removeBall() {
        mainHandler.removeCallbacks(longPressRunnable)
        ballContainer?.let { container ->
            runCatching { windowManager.removeView(container) }
            FloatingBallTrace.info("ball detached")
        }
        ballContainer = null
        ballView = null
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                positionAnimator?.cancel()
                downRawX = event.rawX
                downRawY = event.rawY
                initialX = layoutParams.x
                initialY = layoutParams.y
                dragging = false
                longPressTriggered = false
                FloatingBallTrace.info("touch down raw=${event.rawX},${event.rawY} peeked=${settings.floatingBallPeeked}")
                mainHandler.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (longPressTriggered) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlopPx) {
                    mainHandler.removeCallbacks(longPressRunnable)
                    dragging = true
                    settings.floatingBallPeeked = false
                    setBallPeekTranslation(null)
                    FloatingBallTrace.info("drag started distance=${hypot(dx.toDouble(), dy.toDouble()).roundToInt()} touchSlop=$touchSlopPx")
                }
                if (dragging) {
                    layoutParams.x = (initialX + dx.roundToInt())
                        .coerceIn(-(ballSizePx - peekVisiblePx), screenWidthPx - peekVisiblePx)
                    layoutParams.y = (initialY + dy.roundToInt())
                        .coerceIn(0, (screenHeightPx - ballSizePx).coerceAtLeast(0))
                    updateBallLayout()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressRunnable)
                val wasLongPress = longPressTriggered
                longPressTriggered = false
                if (dragging && event.actionMasked == MotionEvent.ACTION_UP) {
                    settleAfterDrag(event.rawX)
                } else if (!dragging && !wasLongPress && event.actionMasked == MotionEvent.ACTION_UP) {
                    handleTap()
                } else if (wasLongPress) {
                    FloatingBallTrace.info("long press released without tap")
                }
                return true
            }
        }
        return false
    }

    private fun handleTap() {
        if (settings.floatingBallPeeked) {
            FloatingBallTrace.info("tap expands peeked ball")
            settings.floatingBallPeeked = false
            val edge = if (layoutParams.x + ballSizePx / 2 < screenWidthPx / 2) Edge.LEFT else Edge.RIGHT
            settleTo(fullX(edge), layoutParams.y, peeked = false)
            return
        }
        removeBall()
        val accepted = PhoneAiVoiceInteractionService.showFloatingSession(
            source = "floating_ball",
            delayMillis = 0L,
        )
        FloatingBallTrace.info("tap requested floating session accepted=$accepted")
        if (!accepted) FloatingBallController.show(this)
    }

    private fun showLongPressMenu() {
        if (menuView != null) return
        FloatingBallTrace.info("showing floating action menu")
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            background = GradientDrawable().apply {
                setColor(Color.argb(245, 32, 32, 40))
                cornerRadius = dp(14f).toFloat()
                setStroke(dp(1f), Color.argb(80, 255, 255, 255))
            }
            elevation = dp(8f).toFloat()
            contentDescription = "悬浮球操作菜单"
        }
        menu.addView(menuItem("隐藏悬浮球") {
            dismissFloatingMenu()
            hideBallAtNearestEdge()
        })
        menu.addView(menuItem("关闭悬浮球") {
            closeFloatingBall()
        })
        menu.addView(menuItem("取消") {
            dismissFloatingMenu()
        })

        val width = dp(184f)
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        try {
            windowManager.addView(menu, params)
            menuView = menu
            menuLayoutParams = params
            menu.post { positionFloatingMenu(menu) }
        } catch (e: RuntimeException) {
            FloatingBallTrace.warn("add floating menu failed", e)
        }
    }

    private fun menuItem(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48f)
            setPadding(dp(12f), 0, dp(12f), 0)
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    GradientDrawable().apply {
                        setColor(Color.argb(65, 255, 255, 255))
                        cornerRadius = dp(10f).toFloat()
                    },
                )
                addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
            }
            setOnClickListener { onClick() }
        }

    private fun positionFloatingMenu(menu: LinearLayout) {
        val params = menuLayoutParams ?: return
        val gap = dp(8f)
        val edge = if (layoutParams.x + ballSizePx / 2 < screenWidthPx / 2) Edge.LEFT else Edge.RIGHT
        val maxX = (screenWidthPx - params.width - gap).coerceAtLeast(gap)
        params.x = (if (edge == Edge.LEFT) {
            layoutParams.x + ballSizePx + gap
        } else {
            layoutParams.x - params.width - gap
        }).coerceIn(gap, maxX)
        val maxY = (screenHeightPx - menu.height - gap).coerceAtLeast(gap)
        params.y = (layoutParams.y + ballSizePx / 2 - menu.height / 2).coerceIn(gap, maxY)
        runCatching { windowManager.updateViewLayout(menu, params) }
    }

    private fun dismissFloatingMenu() {
        menuView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        menuView = null
        menuLayoutParams = null
    }

    private fun hideBallAtNearestEdge() {
        dismissFloatingMenu()
        val edge = if (layoutParams.x + ballSizePx / 2 < screenWidthPx / 2) Edge.LEFT else Edge.RIGHT
        FloatingBallTrace.info("manual peek requested edge=$edge")
        settleTo(fullX(edge), layoutParams.y, peeked = true)
    }

    private fun closeFloatingBall() {
        dismissFloatingMenu()
        FloatingBallTrace.info("manual close requested")
        settings.floatingBallEnabled = false
        settings.floatingBallPeeked = false
        positionAnimator?.cancel()
        removeBall()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun settleAfterDrag(rawFinalX: Float) {
        val rawDeltaX = rawFinalX - downRawX
        val edge = when {
            rawFinalX < 0f || layoutParams.x <= edgeThresholdPx() -> Edge.LEFT
            rawFinalX > screenWidthPx || layoutParams.x >= screenWidthPx - ballSizePx - edgeThresholdPx() -> Edge.RIGHT
            else -> null
        }
        val startedAtLeftEdge = initialX <= edgeThresholdPx()
        val startedAtRightEdge = initialX >= screenWidthPx - ballSizePx - edgeThresholdPx()
        val outwardSwipe = when {
            edge == Edge.LEFT -> rawDeltaX < -ballSizePx * 0.35f && (startedAtLeftEdge || rawFinalX < 0f)
            edge == Edge.RIGHT -> rawDeltaX > ballSizePx * 0.35f && (startedAtRightEdge || rawFinalX > screenWidthPx)
            else -> false
        }
        val shouldPeek = edge != null && (settings.floatingBallAutoHideAtEdge || outwardSwipe)
        FloatingBallTrace.info(
            "drag ended rawX=$rawFinalX edge=$edge outwardSwipe=$outwardSwipe autoHide=${settings.floatingBallAutoHideAtEdge} peek=$shouldPeek",
        )
        if (edge != null) {
            settleTo(
                fullX(edge),
                layoutParams.y,
                peeked = shouldPeek,
            )
        } else {
            settings.floatingBallPeeked = false
            persistPosition(peeked = false)
        }
    }

    private fun settleTo(targetX: Int, targetY: Int, peeked: Boolean? = null) {
        val startX = layoutParams.x
        val startY = layoutParams.y
        val targetEdge = if (targetX + ballSizePx / 2 < screenWidthPx / 2) Edge.LEFT else Edge.RIGHT
        val startTranslationX = ballView?.translationX ?: 0f
        val targetTranslationX = if (peeked == true) peekTranslationX(targetEdge) else 0f
        positionAnimator?.cancel()
        positionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180L
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                layoutParams.x = (startX + (targetX - startX) * fraction).roundToInt()
                layoutParams.y = (startY + (targetY - startY) * fraction).roundToInt()
                ballView?.translationX = startTranslationX + (targetTranslationX - startTranslationX) * fraction
                updateBallLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    layoutParams.x = targetX
                    layoutParams.y = targetY
                    ballView?.translationX = targetTranslationX
                    updateBallLayout()
                    if (peeked != null) {
                        persistPosition(peeked)
                        FloatingBallTrace.info("ball settled x=$targetX y=$targetY peeked=$peeked")
                    }
                }
            })
            start()
        }
    }

    private fun syncBallPeekState() {
        val edge = if (layoutParams.x + ballSizePx / 2 < screenWidthPx / 2) Edge.LEFT else Edge.RIGHT
        setBallPeekTranslation(if (settings.floatingBallPeeked) edge else null)
    }

    private fun setBallPeekTranslation(edge: Edge?) {
        ballView?.translationX = edge?.let(::peekTranslationX) ?: 0f
    }

    private fun peekTranslationX(edge: Edge): Float = when (edge) {
        Edge.LEFT -> -(ballSizePx - peekVisiblePx).toFloat()
        Edge.RIGHT -> (ballSizePx - peekVisiblePx).toFloat()
    }

    private fun updateBallLayout() {
        ballContainer?.let { container ->
            runCatching { windowManager.updateViewLayout(container, layoutParams) }
        }
    }

    private fun refreshBallSettings() {
        if (ballView == null || !settings.floatingBallPeeked) return
        val edge = if (layoutParams.x + ballSizePx / 2 < screenWidthPx / 2) Edge.LEFT else Edge.RIGHT
        settleTo(fullX(edge), layoutParams.y, peeked = true)
    }

    private fun persistPosition(peeked: Boolean) {
        settings.floatingBallX = layoutParams.x
        settings.floatingBallY = layoutParams.y
        settings.floatingBallPeeked = peeked
    }

    private fun updateDisplayMetrics() {
        val metrics = resources.displayMetrics
        screenWidthPx = metrics.widthPixels
        screenHeightPx = metrics.heightPixels
        ballSizePx = dp(48f)
        peekVisiblePx = dp(12f)
    }

    private fun fullX(edge: Edge): Int = when (edge) {
        Edge.LEFT -> 0
        Edge.RIGHT -> (screenWidthPx - ballSizePx).coerceAtLeast(0)
    }

    private fun edgeThresholdPx(): Int = dp(24f)

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).roundToInt()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "悬浮球",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Epi AI 悬浮球运行状态"
                setShowBadge(false)
            },
        )
    }

    private fun startForegroundCompat() {
        val launchIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shortcut_floating)
            .setContentTitle("Epi AI 悬浮球已启用")
            .setContentText("点击屏幕边缘的 Epi AI 悬浮球打开助手")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private enum class Edge { LEFT, RIGHT }

    private class FloatingBallView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(224, 92, 68, 178) }
        private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(105, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * resources.displayMetrics.density
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(207, 237, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
        }
        private val bubblePath = Path()

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            elevation = 5f * resources.displayMetrics.density
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val centerX = width / 2f
            val centerY = height / 2f
            val radius = width * 0.36f
            fillPaint.setShadowLayer(5f * resources.displayMetrics.density, 0f, 2f * resources.displayMetrics.density, Color.argb(100, 0, 0, 0))
            canvas.drawCircle(centerX, centerY, radius, fillPaint)
            fillPaint.clearShadowLayer()
            canvas.drawCircle(centerX, centerY, radius, outlinePaint)

            val bubbleLeft = centerX - radius * 0.54f
            val bubbleTop = centerY - radius * 0.36f
            val bubbleRight = centerX + radius * 0.52f
            val bubbleBottom = centerY + radius * 0.32f
            bubblePath.reset()
            bubblePath.addRoundRect(
                bubbleLeft,
                bubbleTop,
                bubbleRight,
                bubbleBottom,
                radius * 0.25f,
                radius * 0.25f,
                android.graphics.Path.Direction.CW,
            )
            bubblePath.moveTo(bubbleLeft + radius * 0.2f, bubbleBottom)
            bubblePath.lineTo(bubbleLeft + radius * 0.05f, bubbleBottom + radius * 0.28f)
            bubblePath.lineTo(bubbleLeft + radius * 0.42f, bubbleBottom)
            canvas.drawPath(bubblePath, iconPaint)
            canvas.drawLine(centerX - radius * 0.25f, centerY, centerX - radius * 0.05f, centerY, iconPaint)
            canvas.drawLine(centerX + radius * 0.1f, centerY, centerX + radius * 0.3f, centerY, iconPaint)

            val sparkleX = centerX + radius * 0.58f
            val sparkleY = centerY - radius * 0.58f
            canvas.drawLine(sparkleX, sparkleY - radius * 0.23f, sparkleX, sparkleY + radius * 0.23f, sparklePaint)
            canvas.drawLine(sparkleX - radius * 0.23f, sparkleY, sparkleX + radius * 0.23f, sparkleY, sparklePaint)
        }
    }

    companion object {
        private const val TAG = "PhoneAI-FloatingBall"
        private const val CHANNEL_ID = "phoneai_floating_ball"
        private const val NOTIFICATION_ID = 0x5043
        @Volatile private var activeInstance: FloatingBallService? = null

        fun isRunning(): Boolean = activeInstance != null
    }
}
