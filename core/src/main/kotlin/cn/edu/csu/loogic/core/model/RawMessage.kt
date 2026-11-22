package cn.edu.csu.loogic.core.model

/**
 * 一条被采集到的原始消息 —— M1（消息接入）的出口，M2（承诺抽取）的入口。
 *
 * 这一层刻意不理解"承诺"，只保证：来源可追溯、内容完整度可判断、可信度可比较。
 * 抽取层拿到它以后，任何结论都必须能回链到 [id] 与 [text]。
 */
data class RawMessage(
    /** 稳定 ID：同一分钟的同一内容只会存在一条，见 MessageIdFactory。 */
    val id: String,
    /** 来源应用包名，例如 com.tencent.mm。 */
    val sourcePackage: String,
    /** 会话标识：同一个人/群聊在多次通知之间保持不变。 */
    val conversationKey: String,
    /** 会话显示名：群名或联系人名。 */
    val conversationTitle: String,
    /** 发送者；无法确定时为 null（例如通知被折叠成一行摘要）。 */
    val sender: String?,
    /** 原文。不做任何清洗，保留用户看到的样子。 */
    val text: String,
    /** 消息本身的时间（毫秒）：优先用通知里带的发送时间，缺失时退回通知投递时间。 */
    val receivedAtMillis: Long,
    /** 我们把它存下来的时间（毫秒）。 */
    val capturedAtMillis: Long,
    /** 采集通道。 */
    val channel: IngestChannel,
    /** 0..1 的可信度，含义见 IngestChannel 与 Confidence。 */
    val confidence: Float,
    /** 内容是否完整；false 表示通知被折叠/截断，只有部分文本。 */
    val contentComplete: Boolean,
)
