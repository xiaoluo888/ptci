package com.qingji.app.service

import android.graphics.Bitmap
import com.qingji.app.recognize.ScreenshotJpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 把无障碍服务截取的单张画面压成 JPEG，全程只在内存中处理。 */
object ScreenCapture {

    sealed interface Shot {
        data class Ok(val jpeg: ByteArray) : Shot
        data object Empty : Shot
        data object Blank : Shot
    }

    suspend fun grab(service: PayAccessibilityService): Shot = withContext(Dispatchers.Default) {
        val bitmap = service.grabFrame() ?: return@withContext Shot.Empty
        try {
            if (isBlank(bitmap)) return@withContext Shot.Blank
            val jpeg = ScreenshotJpeg.encode(bitmap) ?: return@withContext Shot.Empty
            Shot.Ok(jpeg)
        } catch (_: RuntimeException) {
            Shot.Empty
        } finally {
            bitmap.recycle()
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
}
