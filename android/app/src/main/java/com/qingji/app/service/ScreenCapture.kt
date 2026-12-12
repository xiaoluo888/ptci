package com.qingji.app.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.ByteArrayOutputStream

/**
 * 截屏取一帧，压成 JPEG 交给视觉模型。
 *
 * 三点约束，改代码前先看懂：
 * 1. **必须跑在前台服务里**。Android 14 起，拿 MediaProjection 之前
 *    调用方必须已经以 mediaProjection 类型进入前台，否则直接抛 SecurityException。
 *    宿主是 [BubbleService]。
 * 2. **一次授权只能建一个虚拟屏**（Android 14 的限制），所以虚拟屏在 attach 时建好复用，
 *    不在每次截图时重建。屏幕方向变了就放弃这一帧，转回来还能用。
 * 3. **不落盘**。Bitmap 压缩成字节数组就地回收，全程只在内存里，
 *    所以没有「识别完还要删截图」这一步，也不需要在相册里留痕。
 */
object ScreenCapture {

    private const val MAX_EDGE = 1600
    private const val JPEG_QUALITY = 82
    private const val WAIT_MS = 1200L

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var width = 0
    private var height = 0

    @Volatile
    var ready: Boolean = false
        private set

    sealed class Shot {
        class Ok(val jpeg: ByteArray) : Shot()
        object NotReady : Shot()
        /** 授权时是竖屏、现在是横屏（或反过来），这一帧取不到 */
        object SizeChanged : Shot()
        object Empty : Shot()
        /**
         * 整张图是同一个颜色。Android 14 起系统授权框默认是「共享一个应用」，
         * 用户只选了一个 App 时，切到别的界面就只剩空帧。
         */
        object Blank : Shot()
    }

    /**
     * 用系统授权结果建好虚拟屏。调用前必须已经 startForeground(mediaProjection)。
     */
    fun attach(ctx: Context, resultCode: Int, data: Intent): Boolean {
        release()
        val mgr = ctx.getSystemService(MediaProjectionManager::class.java) ?: return false
        val p = try {
            mgr.getMediaProjection(resultCode, data)
        } catch (t: Throwable) {
            null
        } ?: return false

        val metrics = ctx.resources.displayMetrics
        val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            (ctx.getSystemService(WindowManager::class.java))?.currentWindowMetrics?.bounds
        } else {
            null
        }
        width = bounds?.width() ?: metrics.widthPixels
        height = bounds?.height() ?: metrics.heightPixels
        if (width <= 0 || height <= 0) {
            p.stop()
            return false
        }

        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        // Android 14 要求回调必须先注册，再建虚拟屏
        p.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    release()
                }
            },
            main
        )
        val d = try {
            p.createVirtualDisplay(
                "qingji-capture",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                r.surface,
                null,
                main
            )
        } catch (t: Throwable) {
            r.close()
            p.stop()
            return false
        }

        projection = p
        reader = r
        display = d
        ready = true
        return true
    }

    fun release() {
        ready = false
        try {
            display?.release()
        } catch (_: Throwable) {
        }
        display = null
        try {
            reader?.close()
        } catch (_: Throwable) {
        }
        reader = null
        try {
            projection?.stop()
        } catch (_: Throwable) {
        }
        projection = null
    }

    /**
     * 现在能不能截屏。无障碍的静默截图（API 30+）和录屏任一可用即可。
     * 注意不能只看 [ready]——那只代表录屏，静默截图根本不需要它。
     */
    fun canCapture(): Boolean =
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PayAccessibilityService.instance != null) || ready

    /**
     * 截一张图。**先走无障碍的静默截图**，不行才退回录屏。
     *
     * 顺序不能反：录屏会在状态栏挂「屏幕共享中」并常驻一条通知，
     * 每记一笔账就亮一次，用户会疯。无障碍截图完全没有这些痕迹。
     */
    suspend fun grabAny(ctx: Context): Shot {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            PayAccessibilityService.instance?.let { svc ->
                val bmp = svc.grabFrame()
                if (bmp != null) return finish(bmp)
            }
        }
        return grab(ctx)
    }

    /** 判空 + 缩放 + 压 JPEG，三条路径共用 */
    private fun finish(src: Bitmap): Shot {
        var blank = false
        val jpeg = try {
            blank = isBlank(src)
            val scaled = scaleDown(src)
            if (scaled !== src) src.recycle()
            compress(scaled).also { scaled.recycle() }
        } catch (_: Throwable) {
            null
        }
        return when {
            blank -> Shot.Blank
            jpeg == null -> Shot.Empty
            else -> Shot.Ok(jpeg)
        }
    }

    /** 取当前这一帧。调用方要先把悬浮球藏起来，否则球会出现在图里。 */
    suspend fun grab(ctx: Context): Shot = withContext(Dispatchers.Default) {
        val r = reader ?: return@withContext Shot.NotReady
        if (!sizeMatches(ctx)) return@withContext Shot.SizeChanged

        var image: Image? = null
        val deadline = SystemClock.uptimeMillis() + WAIT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            image = try {
                r.acquireLatestImage()
            } catch (_: Throwable) {
                null
            }
            if (image != null) break
            delay(20)
        }
        val img = image ?: return@withContext Shot.Empty

        try {
            val bmp = toBitmap(img) ?: return@withContext Shot.Empty
            return@withContext finish(bmp)
        } finally {
            try {
                img.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun sizeMatches(ctx: Context): Boolean {
        val metrics = ctx.resources.displayMetrics
        val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            (ctx.getSystemService(WindowManager::class.java))?.currentWindowMetrics?.bounds
        } else {
            null
        }
        val w = bounds?.width() ?: metrics.widthPixels
        val h = bounds?.height() ?: metrics.heightPixels
        return w == width && h == height
    }

    /**
     * ImageReader 给的是带行填充的 RGBA，rowStride 常常比 width*4 大，
     * 直接 copyPixelsFromBuffer 会得到斜切的图，必须按行补齐再裁掉。
     */
    private fun toBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        if (rowPadding < 0) return null

        val padded = Bitmap.createBitmap(
            image.width + rowPadding / pixelStride,
            image.height,
            Bitmap.Config.ARGB_8888
        )
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        if (rowPadding == 0) return padded
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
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
            bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }
}
