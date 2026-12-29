package com.phoneai.convo.assist

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.phoneai.convo.llm.AppSettings

/** Coordinates the process-local floating-ball service without creating an Activity. */
object FloatingBallController {
    const val ACTION_START = "com.phoneai.convo.action.FLOATING_BALL_START"
    const val ACTION_STOP = "com.phoneai.convo.action.FLOATING_BALL_STOP"
    const val ACTION_SHOW = "com.phoneai.convo.action.FLOATING_BALL_SHOW"
    const val ACTION_HIDE = "com.phoneai.convo.action.FLOATING_BALL_HIDE"
    const val ACTION_REFRESH = "com.phoneai.convo.action.FLOATING_BALL_REFRESH"

    private const val SESSION_RESTORE_DELAY_MS = 220L
    private const val SESSION_SHOW_TIMEOUT_MS = 1_800L
    private val mainHandler = Handler(Looper.getMainLooper())
    private var sessionShowRequested = false
    private var sessionVisible = false
    private var sessionShowToken = 0
    private var pendingRestore: Runnable? = null

    fun canDrawOverlays(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun start(context: Context): Boolean {
        if (!canDrawOverlays(context)) {
            FloatingBallTrace.warn("start blocked: overlay permission is missing")
            return false
        }
        return runCatching {
            FloatingBallTrace.info("start requested enabled=${AppSettings(context).floatingBallEnabled}")
            val intent = Intent(context, FloatingBallService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
            true
        }.getOrElse {
            FloatingBallTrace.warn("start failed", it)
            false
        }
    }

    fun stop(context: Context) {
        FloatingBallTrace.info("stop requested")
        runCatching {
            context.startService(
                Intent(context, FloatingBallService::class.java).setAction(ACTION_STOP),
            )
        }.onFailure { FloatingBallTrace.warn("stop request failed", it) }
    }

    fun show(context: Context) {
        if (!AppSettings(context).floatingBallEnabled) {
            FloatingBallTrace.info("show ignored: floating ball is disabled")
            return
        }
        FloatingBallTrace.info("show requested running=${FloatingBallService.isRunning()}")
        if (FloatingBallService.isRunning()) send(context, ACTION_SHOW) else start(context)
    }

    fun hide(context: Context) {
        FloatingBallTrace.info("hide requested running=${FloatingBallService.isRunning()}")
        if (FloatingBallService.isRunning()) send(context, ACTION_HIDE)
    }

    fun refresh(context: Context) {
        FloatingBallTrace.info("refresh requested")
        send(context, ACTION_REFRESH)
    }

    fun onSessionShowRequested(context: Context) {
        val appContext = context.applicationContext
        FloatingBallTrace.info("session show requested")
        sessionShowRequested = true
        sessionVisible = false
        sessionShowToken++
        cancelPendingRestore()
        hide(appContext)
        val token = sessionShowToken
        mainHandler.postDelayed({
            if (token != sessionShowToken || sessionVisible) return@postDelayed
            sessionShowRequested = false
            show(appContext)
        }, SESSION_SHOW_TIMEOUT_MS)
    }

    fun onSessionShown(context: Context) {
        FloatingBallTrace.info("session shown; hiding ball")
        sessionShowRequested = false
        sessionVisible = true
        sessionShowToken++
        cancelPendingRestore()
        hide(context.applicationContext)
    }

    fun onSessionReplacementRequested(context: Context) {
        onSessionShowRequested(context)
    }

    fun onSessionHidden(context: Context) {
        FloatingBallTrace.info("session hidden; scheduling ball restore")
        sessionVisible = false
        if (sessionShowRequested) return
        scheduleRestore(context.applicationContext)
    }

    private fun scheduleRestore(context: Context) {
        cancelPendingRestore()
        val restore = Runnable {
            pendingRestore = null
            FloatingBallTrace.info("session restore fired visible=$sessionVisible requested=$sessionShowRequested")
            if (!sessionVisible && !sessionShowRequested) show(context)
        }
        pendingRestore = restore
        mainHandler.postDelayed(restore, SESSION_RESTORE_DELAY_MS)
    }

    private fun cancelPendingRestore() {
        pendingRestore?.let(mainHandler::removeCallbacks)
        pendingRestore = null
    }

    private fun send(context: Context, action: String) {
        FloatingBallTrace.info("send action=$action")
        runCatching {
            context.startService(Intent(context, FloatingBallService::class.java).setAction(action))
        }.onFailure { FloatingBallTrace.warn("send action=$action failed", it) }
    }
}
