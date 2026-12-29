package com.phoneai.convo.scheduler

import android.content.Context
import com.phoneai.convo.agent.Agent
import com.phoneai.convo.agent.SharedAgent
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.llm.LlmClient
import com.phoneai.convo.mcp.BaseMcpSupport
import com.phoneai.convo.mcp.McpBridge

object AgentTaskRuntimeFactory {
    suspend fun ensureAgent(context: Context, conversationId: String): Agent {
        if (SharedAgent.bridge == null) {
            val settings = AppSettings(context)
            val bridge = McpBridge(settings.mcpServers, context)
            BaseMcpSupport.connectWithWake(context, bridge)
            val llm = LlmClient.fromSettings(context)
            SharedAgent.configure(context, bridge, llm, settings.maxToolIterations)
        }
        return SharedAgent.ensureAgent(context, conversationId)
    }
}
