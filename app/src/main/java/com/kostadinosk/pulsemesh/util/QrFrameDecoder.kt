// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.InvertedLuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * Decodes a QR code from a camera luminance (Y) plane. Not thread safe: keep one per analyzer.
 *
 * Camera rows are often padded, so the row stride can be larger than the width. Reading the
 * plane as if stride == width shears the picture and nothing decodes, so the stride is honoured.
 */
class QrFrameDecoder {
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true
            )
        )
    }

    fun decode(luma: ByteArray, width: Int, height: Int, rowStride: Int = width): String? {
        if (width <= 0 || height <= 0 || rowStride < width) return null
        if (luma.size < rowStride * (height - 1) + width) return null
        val tight = if (rowStride == width) {
            luma
        } else {
            ByteArray(width * height).also { out ->
                for (y in 0 until height) System.arraycopy(luma, y * rowStride, out, y * width, width)
            }
        }
        val source = PlanarYUVLuminanceSource(tight, width, height, 0, 0, width, height, false)
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: Exception) {
            try {
                // light-on-dark codes (some screens in dark themes)
                reader.decodeWithState(BinaryBitmap(HybridBinarizer(InvertedLuminanceSource(source)))).text
            } catch (_: Exception) {
                null
            }
        } finally {
            reader.reset()
        }
    }
}
