package cn.edu.csu.loogic.core.ingest

/**
 * 被丢弃的原因。每一种都要能解释给用户看，也要能在自检页上计数 —— 这是"数据诚实"的基础：
 * 我们不但要说采集到了什么，还要说漏掉了什么、为什么漏。
 */
enum class RejectReason(val label: String) {
    /** 用户关掉了采集总开关。 */
    CAPTURE_DISABLED("采集已关闭"),

    /** 来源应用不在用户勾选的允许列表里。 */
    PACKAGE_NOT_ALLOWED("应用不在允许列表"),

    /** 群聊汇总通知（与各条子通知重复）。 */
    GROUP_SUMMARY("群聊汇总通知"),

    /** 非消息类常驻通知（音乐播放器、下载进度等）。 */
    ONGOING_NOTIFICATION("非消息类常驻通知"),

    /** 只有占位内容，例如"[图片]"或"你收到 3 条新消息"。 */
    PLACEHOLDER("仅占位内容"),

    /** 通知里没有任何可用文本。 */
    EMPTY_CONTENT("内容为空"),

    /** 我们自己发出的通知，避免自采集回声。 */
    SELF_ECHO("自身通知回声"),

    /** 通知太旧（连接后系统补发的历史通知），不属于实时采集范围。 */
    TOO_OLD("超出时效窗口"),
}

/** 一条被丢弃的记录。 */
data class IngestRejection(
    val reason: RejectReason,
    val detail: String? = null,
)

/**
 * 一次处理的结果。
 *
 * 用"接受 + 丢弃清单"而不是单一 sealed 结果，是因为一条通知可能同时产生
 * 多条可用消息和多条占位消息，计数需要完整。
 */
data class IngestResult(
    val accepted: List<cn.edu.csu.loogic.core.model.RawMessage> = emptyList(),
    val rejections: List<IngestRejection> = emptyList(),
) {
    val isEmpty: Boolean get() = accepted.isEmpty() && rejections.isEmpty()

    companion object {
        fun reject(reason: RejectReason, detail: String? = null) =
            IngestResult(rejections = listOf(IngestRejection(reason, detail)))
    }
}
