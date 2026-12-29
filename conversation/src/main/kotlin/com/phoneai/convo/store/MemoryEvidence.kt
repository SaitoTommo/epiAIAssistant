package com.phoneai.convo.store

import kotlinx.serialization.Serializable

@Serializable
data class MemoryEvidence(val id: String, val conversationId: String, val turnId: String,
                          val observedAt: Long, val quote: String)

@Serializable
data class MemoryMetadata(
    val category: String = "fact",
    val certainty: String = "explicit",
    val status: String = "active",
    val claimKey: String = "",
    val reason: String = "",
    val evidence: List<MemoryEvidence> = emptyList(),
    val observedAt: Long = 0,
) {
    fun validate() {
        require(category in setOf("profile", "preference", "workflow", "fact")) { "无效记忆分类" }
        require(certainty in setOf("explicit", "inferred")) { "certainty 必须是 explicit 或 inferred" }
        require(status in setOf("active", "historical", "superseded")) { "无效记忆状态" }
        require(claimKey.length <= 100 && reason.length <= 500 && evidence.size <= 30) { "记忆元数据超过限制" }
    }
    fun label(): String = "${when (category) { "profile" -> "个人信息"; "preference" -> "兴趣偏好"; "workflow" -> "工作流"; else -> "长期事实" }} · ${if (certainty == "inferred") "推断，待核实" else "明确记录"} · $status"
}
