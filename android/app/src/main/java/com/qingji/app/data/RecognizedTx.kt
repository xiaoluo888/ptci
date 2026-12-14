package com.qingji.app.data

import com.qingji.app.parse.PayParser
import com.qingji.app.recognize.Recognized
import java.time.ZoneId

internal const val SCREENSHOT_SOURCE = "截图"

/** 本人划转只展示提示。其他截图按实际识别到的时间精度生成指纹。 */
internal fun Recognized.toTxOrNull(
    source: String = SCREENSHOT_SOURCE,
    auto: Boolean = false,
    now: Long = System.currentTimeMillis()
): Tx? {
    if (isInternalTransfer) return null
    val time = paidAt ?: dateOnly?.atStartOfDay(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: now
    return Tx(
        amountCents = amountCents, merchant = merchant, category = category, income = income,
        source = source, ts = time, auto = auto,
        fingerprint = Dedup.identity(amountCents, merchant, income, paidAt, time, dateOnly = dateOnly != null)
    )
}

/** 无障碍文字和通知都没有确切的交易时间，按滚动窗口查重。 */
internal fun PayParser.Result.toTx(now: Long = System.currentTimeMillis()) = Tx(
    amountCents = amountCents, merchant = merchant, category = category, income = income,
    source = source, ts = now, auto = true,
    fingerprint = Dedup.identity(amountCents, merchant, income, paidAt = null, now = now)
)
