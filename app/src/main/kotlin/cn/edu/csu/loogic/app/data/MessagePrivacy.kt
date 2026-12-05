package cn.edu.csu.loogic.app.data

import cn.edu.csu.loogic.core.text.TextLength

/**
 * 最近消息的展示脱敏策略（纯函数，便于单测）。
 *
 * 采集页会展示聊天原文、会话名与发送者，截图/投屏/当众演示时容易泄露；用户可在采集页开启
 * 「遮挡原文」，开启后列表只显示长度与占位文案。数据本身不受影响，仍在本机库中。
 */
object MessagePrivacy {

    private const val MASK = "••••••"
    private const val MASKED_CONVERSATION = "会话已遮挡"
    private const val MASKED_SENDER = "发送者已遮挡"

    fun preview(text: String, hide: Boolean): String =
        // 用用户感知字符数（码点）而不是 String.length：emoji 等代理对在 UTF-16 里 length=2，
        // 用户感知是 1 个字；遮挡后不应给出错误的"字数"。
        if (!hide) text else "$MASK（${TextLength.codePoints(text)} 字，已遮挡）"

    fun conversationTitle(title: String, hide: Boolean): String =
        if (hide) MASKED_CONVERSATION else title

    fun sender(sender: String?, hide: Boolean, unknownLabel: String): String = when {
        hide -> MASKED_SENDER
        sender.isNullOrBlank() -> unknownLabel
        else -> sender
    }
}
