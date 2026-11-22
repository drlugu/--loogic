package cn.edu.csu.loogic.core.model

/**
 * 采集通道。
 *
 * [baseConfidence] 是"这条通道拿到的内容有多可信"的先验值，用于下游（M2 抽取）决定
 * 是否需要请用户确认，也用于跨通道重复时挑选更可信的那一条。
 *
 * 数值不是拍脑袋定的，依据见 docs/adr/0003-接入通道优先级.md：
 * 分享与手动录入是人主动给的，几乎不会错；通知监听会被系统折叠、截断；
 * 无障碍能拿到更完整的文本，但依赖用户额外授权。
 */
enum class IngestChannel(
    val label: String,
    val baseConfidence: Float,
    val priority: Int,
) {
    /** 通知监听（NotificationListenerService），主通道。 */
    NOTIFICATION("通知监听", 0.90f, 1),

    /** 无障碍服务（AccessibilityService），补全通道。 */
    ACCESSIBILITY("无障碍", 0.95f, 2),

    /** 系统分享（ACTION_SEND），用户主动交出的一条消息。 */
    SHARE("系统分享", 1.00f, 3),

    /** 剪贴板，用户主动读取。 */
    CLIPBOARD("剪贴板", 0.85f, 4),

    /** 应用内手动录入。 */
    MANUAL("手动录入", 1.00f, 5),
}
