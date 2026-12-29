package com.phoneai.convo.store

internal object MemoryValidation {
    const val MAX_CONTENT_CHARS = 100

    fun accepts(content: String): Boolean = content.isNotBlank() && content.length <= MAX_CONTENT_CHARS

}
