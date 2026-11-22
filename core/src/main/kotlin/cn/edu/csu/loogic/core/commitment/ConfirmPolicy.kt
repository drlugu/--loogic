package cn.edu.csu.loogic.core.commitment

/**
 * 什么情况下必须请用户确认。
 *
 * 一条原则先写在这里：**置信度低 ⇒ 必须确认；置信度高 ⇏ 已确认。**
 * 模型的自信只是"要不要打扰用户"的输入，不能替用户签字。真正能不能写日历，
 * 由 [CommitmentStatus] 的状态机保证（未确认状态没有通往 `SCHEDULED` 的边）。
 *
 * 触发确认的四种情形，对应 PRD 里的"模糊时间/责任人不明/性质歧义/关键字段缺失"：
 * 1. 置信度低于阈值；
 * 2. 没有时间，或时间只是模糊表达；
 * 3. 责任人未知；
 * 4. 方向未知（分不清是我答应别人，还是别人答应我）。
 */
object ConfirmPolicy {

    /** 默认阈值，与 `Confidence.CONFIRM_THRESHOLD` 保持一致。 */
    const val DEFAULT_MIN_CONFIDENCE: Float = 0.70f

    fun requiresConfirm(
        commitment: Commitment,
        minConfidence: Float = DEFAULT_MIN_CONFIDENCE,
    ): Boolean {
        if (commitment.confidence < minConfidence) return true

        val time = commitment.time
        if (time == null) return true
        if (time.precision == TimePrecision.VAGUE) return true

        if (commitment.owner is Owner.Unknown) return true
        if (commitment.direction.needsUserInput) return true

        return false
    }

    /**
     * 抽取阶段应该给 `needsConfirm` 赋值成什么。
     *
     * 与 [requiresConfirm] 的区别：这里还并入 [CommitmentValidator] 判出的"方向与责任人矛盾"
     * 这类结构性问题 —— 数据自相矛盾时，必须让人看一眼。
     */
    fun suggestNeedsConfirm(
        commitment: Commitment,
        minConfidence: Float = DEFAULT_MIN_CONFIDENCE,
    ): Boolean {
        if (requiresConfirm(commitment, minConfidence)) return true
        return CommitmentValidator
            .validate(commitment, minConfidence)
            .any { it == CommitmentIssue.OWNER_DIRECTION_MISMATCH }
    }
}
