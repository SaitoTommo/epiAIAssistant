package com.phoneai.convo.mcp

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.phoneai.base.BaseEventLog
import com.phoneai.base.mcp.McpHostService
import kotlinx.coroutines.delay
import java.net.ConnectException

object BaseMcpSupport {
    private const val TAG = "PhoneAI-Convo"
    private const val EXTRA_WAKE_REASON = "wake_reason"
    private const val LOCAL_MCP_SERVICE = "com.phoneai.base.mcp.McpHostService"
    const val ACTION_BASE_MCP_RETURNED = "com.phoneai.convo.action.BASE_MCP_RETURNED"
    private const val BASE_MCP_URL_HINT = "127.0.0.1:8765"
    private const val SERVER_START_POPUP_TEXT = "正在启动本地 MCP 服务"

    private var foregroundWakeRequested = false

    suspend fun connectWithWake(
        context: Context,
        bridge: McpBridge,
        onStatus: (String) -> Unit = {},
    ) {
        try {
            onStatus("正在检查 MCP 服务…")
            bridge.connectAll(onStatus)
            return
        } catch (first: Exception) {
            if (!looksLikeBaseMcpConnectionError(first)) throw first
            Log.w(TAG, "Local MCP connection failed; starting service then retrying: ${first.message}", first)
            BaseEventLog.add("MCP 基础服务未响应，准备启动本地服务后重试：${first.message.orEmpty().take(300)}")
            onStatus("本地 MCP 服务未响应，正在启动...")
            val started = requestBaseMcpForegroundStart(context, "mcp_connect_retry")
            delay(1_500L)
            try {
                onStatus("本地 MCP 服务已请求启动，正在重试 MCP 连接…")
                bridge.connectAll(onStatus)
            } catch (second: Exception) {
                BaseEventLog.add("MCP 重试失败：${second.message.orEmpty().take(300)}")
                throw IllegalStateException(explainConnectFailure(second, started), second)
            }
        }
    }

    fun requestBaseMcpForegroundStart(context: Context, reason: String): Boolean {
        val intent = Intent()
            .setClassName(context.applicationContext.packageName, LOCAL_MCP_SERVICE)
            .putExtra(EXTRA_WAKE_REASON, reason)
        return try {
            Log.i(TAG, "requestLocalMcpStart reason=$reason intent=$intent")
            showServerStartPopup(context)
            ContextCompat.startForegroundService(context.applicationContext, intent)
            foregroundWakeRequested = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "requestLocalMcpStart failed reason=$reason: ${e.message}", e)
            false
        }
    }

    fun reloadBaseMcpResources(context: Context): Boolean {
        val intent = Intent(McpHostService.ACTION_RELOAD_RESOURCES)
            .setClassName(context.applicationContext.packageName, LOCAL_MCP_SERVICE)
            .putExtra(EXTRA_WAKE_REASON, "resource_manager_reload")
        return try {
            ContextCompat.startForegroundService(context.applicationContext, intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "reloadBaseMcpResources failed: ${e.message}", e)
            false
        }
    }

    fun markForegroundWakeReturned() {
        foregroundWakeRequested = false
    }

    fun assistantReturnIntent(reason: String): Intent =
        Intent(ACTION_BASE_MCP_RETURNED)
            .setClassName("com.phoneai.convo", "com.phoneai.convo.MainActivity")
            .putExtra(EXTRA_WAKE_REASON, reason)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun showServerStartPopup(context: Context) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, SERVER_START_POPUP_TEXT, Toast.LENGTH_LONG).show()
        }
    }

    fun explainError(error: Throwable, phase: String): String {
        val raw = error.message.orEmpty()
        return when {
            looksLikeBaseMcpConnectionError(error) ->
                explainConnectFailure(error, requestedStart = false)
            raw.contains("LLM HTTP 401") || raw.contains("HTTP 401") ->
                "$phase 失败：LLM 返回 401。请检查 API Key、Base URL 和模型配置。"
            raw.contains("LLM HTTP 403") || raw.contains("HTTP 403") ->
                "$phase 失败：LLM 返回 403。请确认当前模型/API Key 有访问权限。"
            raw.contains("LLM HTTP 404") || raw.contains("HTTP 404") ->
                "$phase 失败：LLM 返回 404。请检查 Base URL 是否包含正确的 /v1，以及模型名是否存在。"
            raw.contains("LLM HTTP 429") || raw.contains("HTTP 429") ->
                "$phase 失败：LLM 返回 429，请稍后重试，或检查服务商额度/限流。"
            raw.contains("LLM HTTP 5") || Regex("HTTP 5\\d\\d").containsMatchIn(raw) ->
                "$phase 失败：LLM 服务端返回 5xx，请稍后重试，必要时检查模型服务日志。"
            raw.contains("HTTP", ignoreCase = true) ->
                "$phase 失败：出现 HTTP 错误：$raw。请检查 Base URL、网络、模型名、API Key，以及本地 MCP 服务状态。"
            else ->
                "$phase 失败：${raw.ifBlank { error::class.java.simpleName }}。请检查 LLM 设置、网络连接和本地 MCP 服务状态。"
        }
    }

    private fun explainConnectFailure(error: Throwable, requestedStart: Boolean): String {
        val startText = if (requestedStart) {
            "助手已尝试启动同一 APK 内的本地 MCP 服务。"
        } else {
            "助手会尝试启动同一 APK 内的本地 MCP 服务后重连。"
        }
        return "本地 MCP 服务连接失败：无法连接到 $BASE_MCP_URL_HINT。$startText\n" +
            "这通常表示本地 foreground service 尚未启动、通知权限未授予，或系统暂时阻止了服务启动。\n" +
            "处理办法：确认通知权限已允许，然后回到助手重新连接。\n" +
            "原始错误：${error.message.orEmpty().ifBlank { error::class.java.simpleName }}"
    }

    private fun looksLikeBaseMcpConnectionError(error: Throwable): Boolean {
        val chain = generateSequence(error as Throwable?) { it.cause }.toList()
        return chain.any { it is ConnectException } ||
            chain.any { it.message.orEmpty().contains(BASE_MCP_URL_HINT) } ||
            chain.any { it.message.orEmpty().contains("Connection refused", ignoreCase = true) } ||
            chain.any { it.message.orEmpty().contains("Failed to connect", ignoreCase = true) } ||
            chain.any { it.message.orEmpty().contains("No MCP servers connected", ignoreCase = true) }
    }
}
