package cn.edu.csu.loogic.core.ingest

import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage

/**
 * 一次采集调用的上下文。全部字段显式传入，管线自身无状态 ——
 * 于是同一份管线既能被通知服务并发调用，也能在单元测试里逐条构造。
 */
data class IngestContext(
    /** 用户是否开着采集总开关。 */
    val captureEnabled: Boolean = true,
    /** 用户勾选的允许应用包名。空集合表示一个都不采。 */
    val allowedPackages: Set<String> = emptySet(),
    /** 当前时间。 */
    val nowMillis: Long,
    /** 超过这个时长的通知视为历史补发，直接丢弃。 */
    val maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS,
    /** 自身包名，用于过滤我们自己的通知回声。 */
    val ownPackage: String? = null,
    /** 一条通知最多拆出几条消息，防止 MessagingStyle 把整段历史灌进来。 */
    val maxMessagesPerNotification: Int = 5,
) {
    companion object {
        /** 默认 30 分钟。监听器连上时系统会补发一批存量通知，不该算作"实时采集"。 */
        const val DEFAULT_MAX_AGE_MILLIS: Long = 30 * 60 * 1000L
    }
}

/**
 * 采集管线：把一条通知载荷变成 0..N 条 [RawMessage]，并记录每一条被丢弃的原因。
 *
 * 处理顺序（顺序本身就是规则）：
 * 开关 → 来源白名单 → 自身回声 → 群聊汇总 → 常驻通知 → 拆条 → 逐条校验（空/占位/时效）。
 */
class IngestPipeline {

    fun process(payload: NotificationPayload, context: IngestContext): IngestResult {
        if (!context.captureEnabled) {
            return IngestResult.reject(RejectReason.CAPTURE_DISABLED)
        }
        if (payload.sourcePackage.isBlank()) {
            return IngestResult.reject(RejectReason.EMPTY_CONTENT, "来源包名为空")
        }
        if (context.ownPackage != null && payload.sourcePackage == context.ownPackage) {
            return IngestResult.reject(RejectReason.SELF_ECHO, payload.sourcePackage)
        }
        if (payload.sourcePackage !in context.allowedPackages) {
            return IngestResult.reject(RejectReason.PACKAGE_NOT_ALLOWED, payload.sourcePackage)
        }
        if (payload.isGroupSummary) {
            return IngestResult.reject(RejectReason.GROUP_SUMMARY, payload.conversationTitle)
        }
        if (payload.isOngoing) {
            return IngestResult.reject(RejectReason.ONGOING_NOTIFICATION, payload.sourcePackage)
        }

        val candidates = extractCandidates(payload, context.maxMessagesPerNotification)
        if (candidates.isEmpty()) {
            return IngestResult.reject(RejectReason.EMPTY_CONTENT, payload.conversationKey)
        }

        return assemble(
            sourcePackage = payload.sourcePackage,
            conversationKey = payload.conversationKey,
            conversationTitle = payload.conversationTitle,
            channel = payload.channel,
            postedAtMillis = payload.postedAtMillis,
            candidates = candidates,
            context = context,
        )
    }

    /**
     * 用户主动交出的文本（分享、粘贴、手动录入）。
     *
     * 与通知不同：它不经过白名单 —— 用户点"保存"就是授权本身；
     * 但占位内容、空白、时效这些校验照做，避免垃圾数据污染标注集。
     */
    fun processUserProvided(
        text: String,
        channel: IngestChannel,
        context: IngestContext,
        conversationTitle: String = "手动录入",
        sourcePackage: String = USER_PROVIDED_SOURCE,
    ): IngestResult {
        return assemble(
            sourcePackage = sourcePackage,
            conversationKey = "user-provided",
            conversationTitle = conversationTitle,
            channel = channel,
            postedAtMillis = context.nowMillis,
            candidates = listOf(ChatMessage(sender = null, text = text, timestampMillis = null)),
            context = context,
        )
    }

    private fun assemble(
        sourcePackage: String,
        conversationKey: String,
        conversationTitle: String,
        channel: IngestChannel,
        postedAtMillis: Long,
        candidates: List<ChatMessage>,
        context: IngestContext,
    ): IngestResult {
        val accepted = ArrayList<RawMessage>(candidates.size)
        val rejections = ArrayList<IngestRejection>(0)

        for (candidate in candidates) {
            val text = candidate.text.trim()
            if (text.isEmpty()) {
                rejections += IngestRejection(RejectReason.EMPTY_CONTENT)
                continue
            }

            val rawReceivedAt = candidate.timestampMillis?.takeIf { it > 0L } ?: postedAtMillis
            // 未来时间戳（设备与发送方时钟偏差、伪造/损坏的通知）必须收敛到当前时间：
            // 否则消息会永远排在最前，且保留期清理（按 receivedAt 比较）也永远清不掉它。
            val receivedAt = rawReceivedAt.coerceAtMost(context.nowMillis)
            if (receivedAt < context.nowMillis - context.maxAgeMillis) {
                rejections += IngestRejection(RejectReason.TOO_OLD, text.take(24))
                continue
            }

            if (PlaceholderDetector.isPlaceholder(text)) {
                rejections += IngestRejection(RejectReason.PLACEHOLDER, text.take(24))
                continue
            }

            val sender = candidate.sender?.trim()?.takeIf { it.isNotEmpty() }
            val contentComplete = !PlaceholderDetector.looksTruncated(text)

            accepted += RawMessage(
                id = MessageIdFactory.forMessage(
                    sourcePackage = sourcePackage,
                    conversationKey = conversationKey,
                    sender = sender,
                    text = text,
                    receivedAtMillis = receivedAt,
                ),
                sourcePackage = sourcePackage,
                conversationKey = conversationKey,
                conversationTitle = conversationTitle,
                sender = sender,
                text = text,
                receivedAtMillis = receivedAt,
                capturedAtMillis = context.nowMillis,
                channel = channel,
                confidence = Confidence.of(
                    channel = channel,
                    contentComplete = contentComplete,
                    senderKnown = sender != null,
                ),
                contentComplete = contentComplete,
            )
        }

        return IngestResult(accepted = accepted, rejections = rejections)
    }

    /**
     * 从载荷里拆出候选消息。
     *
     * 优先级：MessagingStyle 的逐条消息 > InboxStyle 的多行 > 单条文本（bigText 优先于 text）。
     * 三者同时存在时只取最高优先级的一种，避免同一条消息被重复计入。
     */
    private fun extractCandidates(payload: NotificationPayload, limit: Int): List<ChatMessage> {
        val cap = limit.coerceAtLeast(1)

        if (payload.messages.isNotEmpty()) {
            return payload.messages.takeLast(cap)
        }

        if (payload.lines.isNotEmpty()) {
            return payload.lines
                .filter { it.isNotBlank() }
                .takeLast(cap)
                .map { ChatMessage(sender = null, text = it, timestampMillis = null) }
        }

        val single = sequenceOf(payload.bigText, payload.text, payload.subText)
            .filterNotNull()
            .firstOrNull { it.isNotBlank() }

        return single?.let { listOf(ChatMessage(sender = null, text = it, timestampMillis = null)) }
            ?: emptyList()
    }

    companion object {
        /** 手动录入/分享的来源标识，不是真实应用包名。 */
        const val USER_PROVIDED_SOURCE: String = "loogic.user_input"

        /** 便于测试与默认装配。 */
        val DEFAULT: IngestPipeline = IngestPipeline()
    }
}
