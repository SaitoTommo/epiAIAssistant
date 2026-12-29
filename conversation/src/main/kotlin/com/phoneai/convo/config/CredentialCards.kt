package com.phoneai.convo.config

import android.content.Context
import android.net.Uri
import android.text.TextUtils
import com.phoneai.convo.agent.ChatItem
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Uses the existing card host, with a local-only action intercepted BEFORE ordinary card logging,
 * intent dispatch and assistant continuation.
 */
object CredentialCards {
    private data class Request(
        val target: String,
        val endpoint: String,
        val field: String,
        val expiresAt: Long,
        val conversationId: String,
    )

    private val pending = ConcurrentHashMap<String, Request>()

    fun create(
        context: Context,
        target: String,
        field: String,
        conversationId: String,
        timestamp: String,
    ): ChatItem.Card {
        val endpoint = ConfigurationService(context).credentialTarget(target)
        require(
            field == "apiKey" ||
                (target.startsWith("mcp:") &&
                    (field in setOf("clientSecret", "extraConfigJson") ||
                        field.startsWith("header:")))
        ) {
            "Unsupported credential field"
        }
        if (field.startsWith("header:"))
            require(field.removePrefix("header:").matches(Regex("[A-Za-z0-9-]+"))) {
                "Invalid header name"
            }
        pending.entries.removeAll { it.value.expiresAt < System.currentTimeMillis() }
        val token = UUID.randomUUID().toString()
        pending[token] =
            Request(target, endpoint, field, System.currentTimeMillis() + 600_000, conversationId)
        val html =
            """
            <section data-card-title="填写接入凭据" style="font-family:var(--phoneai-font-family);color:var(--phoneai-on-surface)">
              <h3>填写接入凭据</h3>
              <p>${TextUtils.htmlEncode(target)}</p>
              <p style="overflow-wrap:anywhere">${TextUtils.htmlEncode(endpoint)}</p>
              <p>仅保存到本机，不发送给助手。此输入请求十分钟后失效。</p>
              <form method="GET" action="card-credential://save">
                <input type="hidden" name="ref" value="$token">
                <input type="password" name="value" autocomplete="off" autocapitalize="off" spellcheck="false" required
                  aria-label="凭据" style="box-sizing:border-box;width:100%;padding:12px;color:var(--phoneai-on-surface);background:transparent;border:1px solid var(--phoneai-outline);border-radius:8px">
                <p><button type="submit" style="padding:10px;color:var(--phoneai-on-primary);background:var(--phoneai-primary);border:0;border-radius:8px">保存到本机</button></p>
              </form>
              <a href="card-credential://cancel?ref=$token" style="color:var(--phoneai-primary)">取消</a>
            </section>
        """
                .trimIndent()
        return ChatItem.Card(
            "inline",
            html,
            timestamp,
            id = "credential:$token",
            batchId = "credential:$token",
        )
    }

    data class Submission(val message: String, val continuation: String)

    fun submit(context: Context, cardId: String, conversationId: String, uri: Uri): Submission {
        // Never include uri, the submitted value or a caught exception in logs.
        val token = uri.getQueryParameter("ref").orEmpty()
        val request = pending[token]
        if (
            request == null ||
                cardId != "credential:$token" ||
                request.conversationId != conversationId
        ) {
            return Submission("输入请求已失效，请重新获取凭据卡片。", "credential_expired")
        }
        if (request.expiresAt < System.currentTimeMillis()) {
            pending.remove(token)
            return Submission("输入请求已过期，请重新获取凭据卡片。", "credential_expired")
        }
        if (uri.host == "cancel") {
            pending.remove(token)
            return Submission("已取消填写。", "credential_cancelled")
        }
        if (uri.host != "save") return Submission("不支持此操作。", "credential_failed")
        return try {
            ConfigurationService(context)
                .saveCredential(
                    request.target,
                    request.endpoint,
                    uri.getQueryParameter("value").orEmpty(),
                    request.field,
                )
            pending.remove(token)
            Submission("凭据已保存到本机。", "credential_saved?target=${Uri.encode(request.target)}")
        } catch (_: Exception) {
            pending.remove(token)
            Submission("保存失败或目标配置已变化，请重新获取凭据卡片。", "credential_failed")
        }
    }
}
