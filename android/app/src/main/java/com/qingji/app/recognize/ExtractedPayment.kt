package com.qingji.app.recognize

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
 */
data class ExtractedPayment(
    val kind: PaymentKind,
    val amountCents: Long,
    val merchant: String?,
    val paidAt: String?,
    val category: String?
)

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
    val paidAt: Long?
) {
    /** 本人账户之间的划转不进收支，只提示一句 */
    val isInternalTransfer: Boolean get() = kind == PaymentKind.InternalTransfer
}
