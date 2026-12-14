package com.qingji.app.recognize

import java.time.LocalDate

/**
 * 一笔交易的种类。取值与模型 schema 里的 enum 完全一致，
 * 只加不改：老版本模型返回的值必须永远能解析出来。
 */
enum class PaymentKind(val raw: String) {
    Expense("expense"),
    Income("income"),
    Refund("refund"),
    IncomingTransfer("incoming_transfer"),
    InternalTransfer("internal_transfer"),
    Unknown("unknown");

    companion object {
        fun of(raw: String?): PaymentKind? = entries.firstOrNull { it.raw == raw }
    }
}

/**
 * 模型返回的原始字段，不做任何业务解释。
 * 校验与归类在 [VisionMapping] 里做，方便单测覆盖。
 *
 * [deductCents] 是页面上没实际走账的抵扣（红包、优惠券、立减）。模型只负责把页面上的
 * 两个数字照抄下来，减法由客户端做，避免让它判断「这个数是不是已经扣过了」。
 */
data class ExtractedPayment(
    val kind: PaymentKind,
    val amountCents: Long,
    val merchant: String?,
    val paidAt: String?,
    val category: String?,
    val deductCents: Long = 0L
) {
    /** 真正进出的钱。可能为负（校验层会拦），调用方不要直接信 */
    val netCents: Long get() = amountCents - deductCents
}

/**
 * 过完校验、可以落到账本上的一笔。
 * 与 UI 的 CardDraft 分开：识别层不该依赖界面。
 */
data class Recognized(
    val kind: PaymentKind,
    val amountCents: Long,
    val income: Boolean,
    val merchant: String,
    val category: String,
    val paidAt: Long?,
    val dateOnly: LocalDate? = null
) {
    /** 本人账户之间的划转不进收支，只提示一句 */
    val isInternalTransfer: Boolean get() = kind == PaymentKind.InternalTransfer
}
