package cn.edu.csu.loogic.core.commitment

/**
 * 数据的"自洽性问题"清单。
 *
 * 与 [ConfirmPolicy] 的分工：
 * - 本类回答**"这条数据本身是否自洽"**，用于诊断、日志、材料里的失败案例分析；
 * - [ConfirmPolicy] 回答**"是否需要打扰用户"**，用于产品流程。
 *
 * 两者有重叠但不等价：例如"承诺时间早于消息时间"是数据问题，但不一定需要用户确认；
 * 而"置信度低"不是数据问题，却必须请用户确认。
 */
enum class CommitmentIssue(val code: String, val message: String) {
    /** 方向说"我"，责任人却不是本人；或方向说"对方"，责任人却是本人。 */
    OWNER_DIRECTION_MISMATCH("owner_direction_mismatch", "责任人与承诺方向矛盾"),

    /** 责任人判断不出是谁。 */
    OWNER_UNKNOWN("owner_unknown", "责任人未确定"),

    /** 方向判断不出是"我"还是"对方"。 */
    DIRECTION_UNKNOWN("direction_unknown", "承诺方向未确定"),

    /** 完全没有时间表达。 */
    TIME_MISSING("time_missing", "缺少时间"),

    /** 有时间表达但解析不出具体日期。 */
    TIME_VAGUE("time_vague", "时间表达模糊，未解析到具体日期"),

    /** 时间基准不是证据消息的接收时间（可能误用了系统当前时间）。 */
    BASE_TIME_NOT_MESSAGE("base_time_not_message", "时间基准不是原始消息时间"),

    /** 解析出的时间早于消息本身，多半是解析错误。 */
    TIME_BEFORE_MESSAGE("time_before_message", "承诺时间早于消息时间"),

    /** 已排期/已完成却没有时间，不可能成立。 */
    SCHEDULED_WITHOUT_TIME("scheduled_without_time", "已写入或已完成的承诺缺少时间"),

    /** 置信度低于阈值。 */
    LOW_CONFIDENCE("low_confidence", "置信度低于阈值"),
    ;

    override fun toString(): String = "$code（$message）"
}

/** 只读校验器，不修改任何数据。 */
object CommitmentValidator {

    private val STATUSES_REQUIRING_TIME = setOf(
        CommitmentStatus.SCHEDULED,
        CommitmentStatus.IN_PROGRESS,
        CommitmentStatus.DONE,
    )

    fun validate(
        commitment: Commitment,
        minConfidence: Float = ConfirmPolicy.DEFAULT_MIN_CONFIDENCE,
    ): List<CommitmentIssue> {
        val issues = mutableListOf<CommitmentIssue>()

        // 方向与责任人必须互相匹配，不匹配就报出来，但**绝不丢数据**。
        //
        //   ME      → 必须是 Owner.Self
        //   OTHER   → 必须是 Owner.Person 或 Owner.Group（"别人"至少得知道是某个人或某个群）
        //   UNKNOWN → 不能是 Owner.Self（知道是我，方向就不会是未知）
        //
        // 说明：OTHER + Owner.Unknown 也算矛盾 —— 那种情况应表达为 UNKNOWN 方向 + Unknown 责任人，
        // 让下游明确知道"两件事都不知道"，而不是"知道是别人、但不知道是谁"。
        val ownerMatchesDirection = when (commitment.direction) {
            CommitmentDirection.ME -> commitment.owner is Owner.Self
            CommitmentDirection.OTHER ->
                commitment.owner is Owner.Person || commitment.owner is Owner.Group
            CommitmentDirection.UNKNOWN -> commitment.owner !is Owner.Self
        }
        if (!ownerMatchesDirection) issues += CommitmentIssue.OWNER_DIRECTION_MISMATCH

        if (commitment.direction == CommitmentDirection.UNKNOWN) issues += CommitmentIssue.DIRECTION_UNKNOWN
        if (commitment.owner is Owner.Unknown) issues += CommitmentIssue.OWNER_UNKNOWN

        val time = commitment.time
        if (time == null) {
            issues += CommitmentIssue.TIME_MISSING
            if (commitment.status in STATUSES_REQUIRING_TIME) issues += CommitmentIssue.SCHEDULED_WITHOUT_TIME
        } else {
            if (time.precision == TimePrecision.VAGUE) issues += CommitmentIssue.TIME_VAGUE
            if (time.baseSource == TimeBaseSource.MESSAGE_RECEIVED &&
                time.baseMillis != commitment.evidence.messageReceivedAtMillis
            ) {
                issues += CommitmentIssue.BASE_TIME_NOT_MESSAGE
            }
            val end = time.endMillis
            if (end != null && end < commitment.evidence.messageReceivedAtMillis) {
                issues += CommitmentIssue.TIME_BEFORE_MESSAGE
            }
        }

        if (commitment.confidence < minConfidence) issues += CommitmentIssue.LOW_CONFIDENCE

        return issues
    }
}
