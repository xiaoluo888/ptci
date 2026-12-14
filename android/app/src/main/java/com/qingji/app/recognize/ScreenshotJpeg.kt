package com.qingji.app.recognize

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/** 截屏、相册和系统分享共用同一套图片规格，全程只在内存里处理。 */
internal object ScreenshotJpeg {
    private const val MAX_EDGE = 1600
    private const val QUALITY = 82

    // 解码时只做粗采样，不能让长边提前缩到 1600 以下，否则小字会糊。
    fun sampleSize(width: Int, height: Int): Int {
        val edge = maxOf(width, height)
        var sample = 1
        while (edge / (sample * 2) >= MAX_EDGE) sample *= 2
        return sample
    }

    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
        val edge = maxOf(width, height)
        if (edge <= MAX_EDGE) return width to height
        fun scaled(side: Int) = (side.toLong() * MAX_EDGE / edge).toInt().coerceAtLeast(1)
        return scaled(width) to scaled(height)
    }

    /** 原图由调用方回收，这里只回收缩放产生的临时图。 */
    fun encode(src: Bitmap): ByteArray? {
        val (width, height) = targetSize(src.width, src.height)
        val scaled = if (width == src.width && height == src.height) {
            src
        } else {
            Bitmap.createScaledBitmap(src, width, height, true)
        }
        return try {
            val out = ByteArrayOutputStream(256 * 1024)
            if (scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) out.toByteArray() else null
        } finally {
            if (scaled !== src) scaled.recycle()
        }
    }
}
