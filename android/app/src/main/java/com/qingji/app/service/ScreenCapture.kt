package com.qingji.app.service

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** 把无障碍服务截取的单张画面压成 JPEG，全程只在内存中处理。 */
object ScreenCapture {

    private const val MAX_EDGE = 1600
    private const val JPEG_QUALITY = 82

    sealed interface Shot {
        data class Ok(val jpeg: ByteArray) : Shot
        data object Empty : Shot
        data object Blank : Shot
    }

    suspend fun grab(service: PayAccessibilityService): Shot = withContext(Dispatchers.Default) {
        val bitmap = service.grabFrame() ?: return@withContext Shot.Empty
        try {
            finish(bitmap)
        } catch (_: RuntimeException) {
            Shot.Empty
        } finally {
            bitmap.recycle()
        }
    }

    private fun finish(bitmap: Bitmap): Shot {
        if (isBlank(bitmap)) return Shot.Blank
        val scaled = scaleDown(bitmap)
        return try {
            val jpeg = compress(scaled)
            if (jpeg == null) Shot.Empty else Shot.Ok(jpeg)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /**
     * 只认「整屏一个颜色」。采样到 24×24，全部像素与第一个像素的差值都在 ±2 以内才算空。
     * 判据故意保守：白底支付页上总有文字和按钮，不会被误判成空。
     */
    private fun isBlank(bmp: Bitmap): Boolean {
        val tiny = Bitmap.createScaledBitmap(bmp, 24, 24, false)
        return try {
            val pixels = IntArray(24 * 24)
            tiny.getPixels(pixels, 0, 24, 0, 0, 24, 24)
            val first = pixels[0]
            val r0 = (first shr 16) and 0xFF
            val g0 = (first shr 8) and 0xFF
            val b0 = first and 0xFF
            pixels.all { p ->
                kotlin.math.abs(((p shr 16) and 0xFF) - r0) <= 2 &&
                    kotlin.math.abs(((p shr 8) and 0xFF) - g0) <= 2 &&
                    kotlin.math.abs((p and 0xFF) - b0) <= 2
            }
        } catch (_: Throwable) {
            false
        } finally {
            if (tiny !== bmp) tiny.recycle()
        }
    }

    private fun scaleDown(src: Bitmap): Bitmap {
        val edge = maxOf(src.width, src.height)
        if (edge <= MAX_EDGE) return src
        val ratio = MAX_EDGE.toFloat() / edge
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun compress(bmp: Bitmap): ByteArray? {
        val out = ByteArrayOutputStream(256 * 1024)
        return try {
            if (bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) out.toByteArray() else null
        } catch (_: Throwable) {
            null
        }
    }
}
