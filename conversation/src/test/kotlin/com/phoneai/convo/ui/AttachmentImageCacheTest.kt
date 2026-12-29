package com.phoneai.convo.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AttachmentImageCacheTest {
    @Test fun usesGlobalIdWhenNonBlankAndVariesWithDimensionAndLength() {
        val base = attachmentBitmapCacheKey(
            globalId = "conv1:att1",
            fileName = "photo.jpg",
            ts = "123",
            base64Content = "AAAA",
            maxDimension = 1024,
        )
        assertEquals("id:conv1:att1:4:1024", base)

        val otherDimension = attachmentBitmapCacheKey(
            globalId = "conv1:att1",
            fileName = "photo.jpg",
            ts = "123",
            base64Content = "AAAA",
            maxDimension = 2048,
        )
        assertNotEquals(base, otherDimension)

        val otherLength = attachmentBitmapCacheKey(
            globalId = "conv1:att1",
            fileName = "photo.jpg",
            ts = "123",
            base64Content = "AAAAAA",
            maxDimension = 1024,
        )
        assertNotEquals(base, otherLength)
    }

    @Test fun fallsBackToAnonFingerprintWhenGlobalIdBlank() {
        val head = "A".repeat(32)
        val tail = "B".repeat(32)
        val content = head + "C".repeat(40) + tail
        val key = attachmentBitmapCacheKey(
            globalId = "",
            fileName = "clip.png",
            ts = "456",
            base64Content = content,
            maxDimension = 256,
        )
        assertEquals("anon:clip.png:456:${content.length}:$head:$tail:256", key)
    }

    @Test fun anonymousKeysDifferOnHeadOrTailBytes() {
        val middle = "C".repeat(40)
        val headA = "A".repeat(32)
        val headB = "D".repeat(32)
        val tailA = "B".repeat(32)
        val tailB = "E".repeat(32)
        val contentA = headA + middle + tailA
        val contentB = headA + middle + tailB
        val contentC = headB + middle + tailA

        val keyA = attachmentBitmapCacheKey("", "clip.png", "456", contentA, 256)
        val keyB = attachmentBitmapCacheKey("", "clip.png", "456", contentB, 256)
        val keyC = attachmentBitmapCacheKey("", "clip.png", "456", contentC, 256)

        assertNotEquals(keyA, keyB)
        assertNotEquals(keyA, keyC)
    }
}
