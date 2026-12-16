package com.qingji.app.ai

import com.qingji.app.recognize.VisionModel

/** 仅适用于账本助手。自定义网关不接收厂商的思考参数。 */
enum class ChatEffort(val title: String, val deepSeek: String?, val openAI: String) {
    OFF("快速回答", null, "none"),
    LOW("标准思考", "low", "low"),
    HIGH("深度思考", "high", "high"),
    MAX("极致思考", "max", "xhigh");

    companion object {
        fun options(model: VisionModel): List<ChatEffort> = when (model) {
            is VisionModel.Custom, VisionModel.A6Api -> emptyList()
            is VisionModel.Gpt -> entries
            is VisionModel.Builtin -> when {
                model.thinking -> listOf(HIGH)
                model.flavor == VisionModel.Flavor.Bailian -> listOf(OFF, HIGH)
                else -> entries
            }
        }
    }
}
