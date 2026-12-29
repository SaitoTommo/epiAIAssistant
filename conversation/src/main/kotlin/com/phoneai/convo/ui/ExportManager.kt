package com.phoneai.convo.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Process-lived export queue. Export work must not inherit a composable's
 * rememberCoroutineScope because configuration changes dispose that scope.
 */
object ExportManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val activeCounts = mutableStateMapOf<String, Int>()

    fun isActive(key: String): Boolean = (activeCounts[key] ?: 0) > 0

    fun launch(
        context: Context,
        key: String,
        failurePrefix: String,
        traceId: String,
        block: suspend (Context) -> Unit,
    ) {
        val appContext = context.applicationContext
        ExportTrace.log(traceId, "QUEUE", "key=$key active=${activeCounts[key] ?: 0}")
        scope.launch {
            activeCounts[key] = (activeCounts[key] ?: 0) + 1
            ExportTrace.log(traceId, "TASK START", "key=$key active=${activeCounts[key]}")
            try {
                block(appContext)
                ExportTrace.log(traceId, "TASK SUCCESS", "key=$key")
            } catch (cancelled: CancellationException) {
                ExportTrace.log(traceId, "TASK CANCELLED", "key=$key message=${cancelled.message}")
                throw cancelled
            } catch (error: Throwable) {
                ExportTrace.failure(traceId, failurePrefix, error)
                Toast.makeText(
                    appContext,
                    "$failurePrefix：${error.message ?: error::class.java.simpleName}",
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                val remaining = (activeCounts[key] ?: 1) - 1
                if (remaining <= 0) activeCounts.remove(key) else activeCounts[key] = remaining
                ExportTrace.log(traceId, "TASK END", "key=$key remaining=${remaining.coerceAtLeast(0)}")
            }
        }
    }
}
