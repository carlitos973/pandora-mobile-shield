package com.squeezecoin.pandorashield.engine

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/** FOSS QR decode. No Google ML Kit. */
object QrDecoder {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(
            BarcodeFormat.QR_CODE,
            BarcodeFormat.AZTEC,
            BarcodeFormat.DATA_MATRIX,
        ),
        DecodeHintType.TRY_HARDER to true,
    )

    fun decodeBitmap(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return decodeLuminance(RGBLuminanceSource(width, height, pixels))
    }

    fun decodeYPlane(y: ByteArray, rowStride: Int, width: Int, height: Int, rotationDegrees: Int): String? {
        if (width <= 0 || height <= 0 || y.isEmpty()) return null
        val upright = rotateY(y, rowStride, width, height, rotationDegrees)
        val source = PlanarYUVLuminanceSource(
            upright.bytes,
            upright.width,
            upright.height,
            0,
            0,
            upright.width,
            upright.height,
            false,
        )
        return decodeLuminance(source)
    }

    private fun decodeLuminance(source: com.google.zxing.LuminanceSource): String? {
        return try {
            val reader = MultiFormatReader()
            reader.setHints(hints)
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            // MultiFormatReader has no native state to retain.
        }
    }

    private data class Plane(val bytes: ByteArray, val width: Int, val height: Int)

    private fun rotateY(y: ByteArray, rowStride: Int, width: Int, height: Int, rotationDegrees: Int): Plane {
        val packed = ByteArray(width * height)
        for (row in 0 until height) {
            val src = row * rowStride
            if (src + width <= y.size) {
                System.arraycopy(y, src, packed, row * width, width)
            }
        }
        val turns = ((rotationDegrees % 360) + 360) % 360
        if (turns == 0) return Plane(packed, width, height)
        val outW = if (turns == 180) width else height
        val outH = if (turns == 180) height else width
        val out = ByteArray(outW * outH)
        for (row in 0 until height) {
            for (col in 0 until width) {
                val value = packed[row * width + col]
                val index = when (turns) {
                    90 -> col * outW + (height - 1 - row)
                    180 -> (height - 1 - row) * width + (width - 1 - col)
                    else -> (width - 1 - col) * outW + row
                }
                if (index in out.indices) out[index] = value
            }
        }
        return Plane(out, outW, outH)
    }
}
