package com.phoneai.base.skills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.EnumMap

class QrCodeSkill(context: Context) {

    /**
     * Decode QR codes and barcodes from a base64-encoded image (data URL or raw).
     * Returns a JSON object with a results array and count.
     */
    fun scanImage(base64Image: String): JsonObject {
        val cleanBase64 = base64Image
            .substringAfter("base64,", base64Image)
            .replace(Regex("\\s+"), "")

        val bytes = try {
            Base64.decode(cleanBase64, Base64.DEFAULT)
        } catch (e: Exception) {
            return buildJsonObject {
                put("error", "Base64 解码失败: ${e.message}")
                put("count", 0)
            }
        }

        val bitmap = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            return buildJsonObject {
                put("error", "图片解码失败: ${e.message}")
                put("count", 0)
            }
        }

        if (bitmap == null) {
            return buildJsonObject {
                put("error", "无法解析图片数据 (${bytes.size} bytes)")
                put("count", 0)
            }
        }

        val results = decodeBarcodes(bitmap)
        bitmap.recycle()

        return buildJsonObject {
            put("count", results.size)
            put("image_size", "${bitmap.width}x${bitmap.height}")
            if (results.isEmpty()) {
                put("hint", "未检测到条码。请确认图片包含清晰的二维码/条形码。可尝试重新截取或使用更高清的图片。")
            }
            put("results", buildJsonArray {
                results.forEach { r ->
                    add(buildJsonObject {
                        put("content", r.text)
                        put("format", r.barcodeFormat.name)
                    })
                }
            })
        }
    }

    private fun decodeBarcodes(bitmap: Bitmap): List<Result> {
        val formats = listOf(
            BarcodeFormat.QR_CODE,
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.AZTEC,
            BarcodeFormat.PDF_417,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
            BarcodeFormat.CODE_93,
            BarcodeFormat.EAN_13,
            BarcodeFormat.EAN_8,
            BarcodeFormat.UPC_A,
            BarcodeFormat.UPC_E,
            BarcodeFormat.ITF,
            BarcodeFormat.CODABAR,
        )

        val reader = MultiFormatReader()

        // Strategy 1: scale up small images (helps with low-res QR codes)
        val scaledBitmap = if (bitmap.width < 800 || bitmap.height < 800) {
            val scale = 2
            Bitmap.createScaledBitmap(bitmap, bitmap.width * scale, bitmap.height * scale, true)
        } else {
            bitmap
        }

        // Strategy 2: try on the scaled image with different binarizers
        val result = tryAllStrategies(scaledBitmap, reader, formats)
        if (result != null) {
            if (scaledBitmap !== bitmap) scaledBitmap.recycle()
            return listOf(result)
        }

        // Strategy 3: try on inverted image (white QR on black background)
        val inverted = invertBitmap(scaledBitmap)
        val invResult = tryAllStrategies(inverted, reader, formats)
        inverted.recycle()
        if (scaledBitmap !== bitmap) scaledBitmap.recycle()
        if (invResult != null) return listOf(invResult)

        // Strategy 4: try on original (unscaled) image
        if (scaledBitmap !== bitmap) {
            val origResult = tryAllStrategies(bitmap, reader, formats)
            if (origResult != null) return listOf(origResult)
        }

        return emptyList()
    }

    private fun tryAllStrategies(
        bitmap: Bitmap,
        reader: MultiFormatReader,
        formats: List<BarcodeFormat>,
    ): Result? {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val source = RGBLuminanceSource(width, height, pixels)

        // Try different binarizers + hint combinations
        val strategies = listOf<(LuminanceSource) -> BinaryBitmap>(
            { s -> BinaryBitmap(HybridBinarizer(s)) },
            { s -> BinaryBitmap(GlobalHistogramBinarizer(s)) },
        )

        val hintCombos = listOf<Map<DecodeHintType, Any>>(
            mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.POSSIBLE_FORMATS to formats,
            ),
            mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.PURE_BARCODE to true,
                DecodeHintType.POSSIBLE_FORMATS to formats,
            ),
            // QR-only pass (fast, focused)
            mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            ),
        )

        for (binarizerFactory in strategies) {
            val binaryBitmap = binarizerFactory(source)
            for (hints in hintCombos) {
                try {
                    return reader.decode(binaryBitmap, hints)
                } catch (_: NotFoundException) {
                    // continue
                }
            }
        }

        return null
    }

    /** Invert bitmap colors (black becomes white, white becomes black). */
    private fun invertBitmap(bitmap: Bitmap): Bitmap {
        val inverted = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val cm = ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ))
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
        Canvas(inverted).drawBitmap(bitmap, 0f, 0f, paint)
        return inverted
    }
}
