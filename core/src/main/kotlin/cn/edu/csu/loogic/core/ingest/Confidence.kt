package cn.edu.csu.loogic.core.ingest

import cn.edu.csu.loogic.core.model.IngestChannel

/**
 * 可信度计算。
 *
 * 三个因子相乘：
 * 1. 通道先验（[IngestChannel.baseConfidence]）；
 * 2. 内容完整度 —— 被折叠的通知只能看半句，可信度必须显著下调；
 * 3. 发送者是否已知 —— 不知道是谁说的，"谁答应了谁"就无法确定。
 *
 * 下游约定：低于 [CONFIRM_THRESHOLD] 的消息，M2 必须标记为"待用户确认"，不得直接写进日历。
 */
object Confidence {

    /** 内容不完整时的折扣。 */
    const val INCOMPLETE_FACTOR: Float = 0.45f

    /** 发送者未知时的折扣。 */
    const val UNKNOWN_SENDER_FACTOR: Float = 0.95f

    /** 低于此值的抽取结果一律进"待确认"。 */
    const val CONFIRM_THRESHOLD: Float = 0.70f

    fun of(
        channel: IngestChannel,
        contentComplete: Boolean,
        senderKnown: Boolean,
    ): Float {
        var value = channel.baseConfidence
        if (!contentComplete) value *= INCOMPLETE_FACTOR
        if (!senderKnown) value *= UNKNOWN_SENDER_FACTOR
        return value.coerceIn(0f, 1f)
    }

    fun needsConfirm(confidence: Float, threshold: Float = CONFIRM_THRESHOLD): Boolean =
        confidence < threshold
}
