package com.phoneai.convo.llm

/** Keep provider error bodies out of logs: gateways can echo request headers. */
class LlmHttpException(val statusCode: Int, val category: String) :
    RuntimeException("LLM HTTP $statusCode ($category)") {
    companion object {
        fun from(statusCode: Int, body: String): LlmHttpException {
            val category =
                when {
                    body.contains("MissingSessionID", ignoreCase = true) -> "missing_session"
                    statusCode == 401 -> "authentication"
                    statusCode == 403 -> "permission_or_subscription"
                    statusCode == 404 -> "endpoint_or_model"
                    statusCode == 429 -> "rate_or_quota_limit"
                    statusCode in 300..399 -> "redirect_requires_explicit_endpoint"
                    statusCode >= 500 -> "upstream_unavailable"
                    else -> "request_or_protocol"
                }
            return LlmHttpException(statusCode, category)
        }
    }
}
