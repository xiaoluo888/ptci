package com.qingji.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.qingji.app.App
import com.qingji.app.data.Dedup
import com.qingji.app.recognize.Recognized
import com.qingji.app.recognize.VisionClient
import com.qingji.app.recognize.VisionException
import com.qingji.app.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.ZoneId

/** 识别相册选取或由系统分享进来的一张支付截图。 */
sealed interface IntakeResult {
    /** 认出了一笔，交给记账面板预填 */
    data class Ok(val seed: DraftSeed) : IntakeResult
    /** 认出来了但不能记（本人划转），或者根本没认出来 */
    data class Notice(val message: String) : IntakeResult
}

/** 发给模型的长边上限，与 [com.qingji.app.service.ScreenCapture] 保持一致 */
private const val MAX_EDGE = 1600

internal fun Recognized.toDraftSeed(now: Long = System.currentTimeMillis()): DraftSeed {
    val time = paidAt ?: dateOnly?.atStartOfDay(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: now
    return DraftSeed(
        cents = amountCents,
        merchant = merchant,
        category = category,
        income = income,
        time = time,
        fingerprint = Dedup.identity(amountCents, merchant, income, paidAt, time, dateOnly = dateOnly != null)
    )
}

suspend fun intakeScreenshot(ctx: Context, uri: Uri): IntakeResult = withContext(Dispatchers.IO) {
    val model = App.prefs.visionModel
        ?: return@withContext IntakeResult.Notice(VisionException.MissingModel.message!!)
    val key = App.prefs.apiKey(model)
    if (key.isEmpty()) return@withContext IntakeResult.Notice(VisionException.MissingKey.message!!)

    val jpeg = try {
        shrink(ctx, uri)
    } catch (_: java.io.IOException) {
        null
    } catch (_: RuntimeException) {
        null
    } ?: return@withContext IntakeResult.Notice("这张图读不出来，换一张试试。")

    try {
        val r = VisionClient.recognize(jpeg, model, key)
        if (r.isInternalTransfer) {
            val message = if (r.amountCents > 0) {
                "识别为本人账户划转 ${Fmt.money(r.amountCents)}，没有计入收支。"
            } else {
                "识别为本人账户划转，没有计入收支。"
            }
            IntakeResult.Notice(message)
        } else {
            IntakeResult.Ok(r.toDraftSeed())
        }
    } catch (e: VisionException) {
        IntakeResult.Notice(e.message ?: "识别失败。")
    } catch (t: Throwable) {
        IntakeResult.Notice("识别出错了：${t.message ?: t.javaClass.simpleName}")
    }
}

/** 输入可能是 PNG 或 HEIC，按目标尺寸解码后统一转成 JPEG。 */
private fun shrink(ctx: Context, uri: Uri): ByteArray? {
    val resolver = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    // 先按 2 的幂降采样，保留至少 1600 的长边，再精确缩放，避免金额和时间的小字变糊。
    val edge = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (edge / (sample * 2) >= MAX_EDGE) sample *= 2

    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val src = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: return null
    try {
        val srcEdge = maxOf(src.width, src.height)
        val scaled = if (srcEdge > MAX_EDGE) {
            val ratio = MAX_EDGE.toFloat() / srcEdge
            Bitmap.createScaledBitmap(
                src,
                (src.width * ratio).toInt().coerceAtLeast(1),
                (src.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            src
        }
        return try {
            val out = ByteArrayOutputStream(256 * 1024)
            if (scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)) out.toByteArray() else null
        } finally {
            if (scaled !== src) scaled.recycle()
        }
    } finally {
        src.recycle()
    }
}
