package cn.edu.csu.loogic.core.commitment

/**
 * 证据：这条承诺是从哪条消息、哪句话来的。
 *
 * 为什么单独成对象而不是散落在 [Commitment] 里：
 * 1. 界面上"查看原文"是一个独立区块，今后可能支持多条证据（跨消息的上下文）；
 * 2. 评测时要知道结论对应哪条标注样本，靠 [messageId] 对齐；
 * 3. 硬性要求"任何结论都能回链原文"，把它做成必填字段比写在文档里更难被绕过。
 */
data class Evidence(
    /** 对应 M1 的 `RawMessage.id`（内容指纹）。 */
    val messageId: String,
    /** 原文证据句子，可为整条消息。**不做改写**。 */
    val quote: String,
    /** 该消息的接收时间，同时作为时间解析的基准。 */
    val messageReceivedAtMillis: Long,
    /** 会话标识，便于界面把同一会话的多条承诺放在一起。 */
    val conversationKey: String,
    /** 发送者显示名；M1 拿不到时为 null。 */
    val sender: String? = null,
    /** 来源应用包名，用于统计与隐私展示。 */
    val sourcePackage: String? = null,
) {
    init {
        require(messageId.isNotBlank()) { "证据必须指向一条具体消息" }
        require(quote.isNotBlank()) { "证据必须保留原文" }
        require(messageReceivedAtMillis > 0L) { "证据必须带消息时间" }
        require(conversationKey.isNotBlank()) { "证据必须带会话标识" }
    }
}
