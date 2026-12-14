package com.qingji.app.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.qingji.app.App
import com.qingji.app.data.Tx
import com.qingji.app.data.toTxOrNull
import com.qingji.app.recognize.ScreenshotJpeg
import com.qingji.app.recognize.VisionClient
import com.qingji.app.recognize.VisionException
import com.qingji.app.util.Fmt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 识别相册选取或由系统分享进来的一张支付截图。 */
sealed interface IntakeResult {
    /** 认出了一笔，交给记账面板预填 */
    data class Ok(val tx: Tx) : IntakeResult
    /** 认出来了但不能记（本人划转），或者根本没认出来 */
    data class Notice(val message: String) : IntakeResult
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
        val tx = r.toTxOrNull()
        if (tx == null) IntakeResult.Notice(transferMessage(r.amountCents)) else IntakeResult.Ok(tx)
    } catch (e: CancellationException) {
        throw e
    } catch (e: VisionException) {
        IntakeResult.Notice(e.message ?: "识别失败。")
    } catch (t: Throwable) {
        IntakeResult.Notice("识别出错了：${t.message ?: t.javaClass.simpleName}")
    }
}

internal fun transferMessage(cents: Long): String {
    val amount = if (cents > 0) " ${Fmt.money(cents)}" else ""
    return "识别为本人账户划转$amount，没有计入收支。"
}

/** 输入可能是 PNG 或 HEIC，按目标尺寸解码后统一转成 JPEG。 */
private fun shrink(ctx: Context, uri: Uri): ByteArray? {
    val resolver = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val options = BitmapFactory.Options().apply {
        inSampleSize = ScreenshotJpeg.sampleSize(bounds.outWidth, bounds.outHeight)
    }
    val src = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: return null
    return try {
        ScreenshotJpeg.encode(src)
    } finally {
        src.recycle()
    }
}
