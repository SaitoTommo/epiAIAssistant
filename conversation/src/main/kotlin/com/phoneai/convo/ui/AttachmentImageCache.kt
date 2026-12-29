package com.phoneai.convo.ui

import android.graphics.Bitmap
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.phoneai.convo.agent.ChatItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Build an O(1) cache key for an attachment image without hashing or comparing
 * multi-MB base64 strings on the main thread.
 */
internal fun attachmentBitmapCacheKey(
    globalId: String,
    fileName: String,
    ts: String,
    base64Content: String,
    maxDimension: Int,
): String {
    if (globalId.isNotBlank()) {
        return "id:$globalId:${base64Content.length}:$maxDimension"
    }
    return "anon:$fileName:$ts:${base64Content.length}:${base64Content.take(32)}:${base64Content.takeLast(32)}:$maxDimension"
}

internal object AttachmentImageCache {
    private val maxSizeKb =
        (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceIn(8 * 1024, 32 * 1024)

    private val cache = object : LruCache<String, Bitmap>(maxSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun get(cacheKey: String): Bitmap? {
        val bitmap = cache.get(cacheKey) ?: return null
        return if (bitmap.isRecycled) null else bitmap
    }

    suspend fun getOrDecode(
        cacheKey: String,
        base64Content: String,
        maxDimension: Int,
    ): Bitmap? {
        get(cacheKey)?.let { return it }
        return try {
            val decoded = withContext(Dispatchers.Default) {
                val bytes = Base64.decode(base64Content, Base64.DEFAULT)
                decodeBitmapRespectingExif(bytes, maxDimension)
            }
            if (decoded != null) {
                cache.put(cacheKey, decoded)
            }
            decoded
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}

internal data class AttachmentBitmapState(
    val bitmap: Bitmap?,
    val isLoading: Boolean,
)

@Composable
internal fun rememberAttachmentBitmap(
    item: ChatItem.Attachment,
    maxDimension: Int,
): AttachmentBitmapState {
    if (!item.mimeType.startsWith("image/") || item.content.isBlank()) {
        return AttachmentBitmapState(null, false)
    }
    val cacheKey = remember(item.globalId, item.fileName, item.ts, item.content.length, maxDimension) {
        attachmentBitmapCacheKey(item.globalId, item.fileName, item.ts, item.content, maxDimension)
    }
    val cached = AttachmentImageCache.get(cacheKey)
    val state by produceState(
        initialValue = if (cached != null) {
            AttachmentBitmapState(cached, isLoading = false)
        } else {
            AttachmentBitmapState(null, isLoading = true)
        },
        key1 = cacheKey,
    ) {
        if (value.bitmap == null) {
            val decoded = AttachmentImageCache.getOrDecode(cacheKey, item.content, maxDimension)
            value = AttachmentBitmapState(decoded, isLoading = false)
        }
    }
    return if (cached != null && state.bitmap == null) {
        AttachmentBitmapState(cached, isLoading = false)
    } else {
        state
    }
}
