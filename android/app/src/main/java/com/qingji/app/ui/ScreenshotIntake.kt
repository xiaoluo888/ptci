package com.qingji.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.qingji.app.App
import com.qingji.app.recognize.VisionClient
import com.qingji.app.recognize.VisionException
import com.qingji.app.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * 从相册挑一张已经截好的支付截图来识别。
 *
 * 这条路跟悬浮球那条共用同一个识别客户端，区别只在图从哪来：
 * 球走系统截屏，这里走相册。对应 iOS 账本页那个「取景器」按钮。
 */
sealed interface IntakeResult {
    /** 认出了一笔，交给记账面板预填 */
    data class Ok(val seed: DraftSeed) : IntakeResult
    /** 认出来了但不能记（本人划转），或者根本没认出来 */
    data class Notice(val message: String) : IntakeResult
}

suspend fun intakeScreenshot(ctx: Context, uri: Uri): IntakeResult = withContext(Dispatchers.IO) {
    val model = App.prefs.visionModel
    val key = App.prefs.apiKey(model.provider)
    if (key.isEmpty()) return@withContext IntakeResult.Notice(VisionException.MissingKey.message!!)

    val raw = try {
        ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    } catch (_: Throwable) {
        null
    } ?: return@withContext IntakeResult.Notice("这张图打不开，换一张试试。")

    val jpeg = shrink(raw) ?: return@withContext IntakeResult.Notice("这张图读不出来，换一张试试。")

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
            IntakeResult.Ok(
                DraftSeed(
                    cents = r.amountCents,
                    merchant = r.merchant,
                    category = r.category,
                    income = r.income,
                    time = com.qingji.app.recognize.VisionMapping.ledgerTime(r.paidAt)
                )
            )
        }
    } catch (e: VisionException) {
        IntakeResult.Notice(e.message ?: "识别失败。")
    } catch (t: Throwable) {
        IntakeResult.Notice("识别出错了：${t.message ?: t.javaClass.simpleName}")
    }
}

/** 相册里可能是 PNG/HEIC，统一转成限长的 JPEG 再发，省流量也省 token */
private fun shrink(raw: ByteArray): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val edge = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (edge / sample > 1600) sample *= 2

    val bmp = try {
        BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (_: Throwable) {
        null
    } ?: return null

    return try {
        ByteArrayOutputStream(256 * 1024).also { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
    } finally {
        bmp.recycle()
    }
}
