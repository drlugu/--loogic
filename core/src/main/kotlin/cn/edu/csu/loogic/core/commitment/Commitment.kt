package cn.edu.csu.loogic.core.commitment

/**
 * M2（承诺抽取）的输出契约：一条从聊天里抽出来、可被用户确认的事项。
 *
 * 它刻意**不**包含算法细节（用哪个模型、prompt 是什么），只描述"抽取结果长什么样"。
 * 这样 M2 的实现可以从规则版换成模型版，M4/M5 不需要改。
 *
 * 构造即校验的字段只有四条底线：ID 不能空、事项不能空、置信度在 0..1、抽取时间有效。
 * 其余一致性问题交给 [CommitmentValidator] 输出问题清单，而不是直接抛异常 ——
 * 抽取结果来自不可信输入（模型输出、用户分享的文本），崩掉会丢数据，
 * 标记问题并转成"待确认"更合理。取舍理由见 ADR 0004。
 */
data class Commitment(
    /** 稳定 ID，建议由证据指纹派生，保证同一条消息重复抽取不会产生多条。 */
    val id: String,
    /** 承诺方向（相对手机使用者）。 */
    val direction: CommitmentDirection,
    /** 责任人。与 [direction] 是两个维度，不可互相替代。 */
    val owner: Owner,
    /** 事项内容，动宾短语，例如"发报告"。 */
    val what: String,
    /** 时间表达；抽出不来时为 null（并应标记 needsConfirm）。 */
    val time: TimeExpr?,
    /** 原文证据，必须可回链到 M1 的消息。 */
    val evidence: Evidence,
    /** 0..1 的置信度。**不等于用户确认**。 */
    val confidence: Float,
    /** 是否必须请用户确认后才能进入日历。 */
    val needsConfirm: Boolean,
    /** 当前状态，见状态机。 */
    val status: CommitmentStatus,
    /** 抽取发生的时刻（系统时间），用于调试与评测，不用于时间解析。 */
    val extractedAtMillis: Long,
    /** 前置条件，例如"如果老师同意的话"。没说就是 null。 */
    val condition: String? = null,
    /** 地点，例如"图书馆"。没说就是 null。 */
    val place: String? = null,
) {
    init {
        require(id.isNotBlank()) { "承诺必须有稳定 ID" }
        require(what.isNotBlank()) { "事项内容不能为空" }
        require(confidence in 0f..1f) { "置信度必须在 0..1 之间：$confidence" }
        require(extractedAtMillis > 0L) { "抽取时间必须有效" }
    }

    /**
     * 是否满足**进入写日历流程**的前置条件。
     *
     * 注意措辞：它只表示"数据层面可以写了"，**不代表已经获得用户授权**。
     * 授权由 [status] 表达（必须是 `CONFIRMED` 或此前已确认过的 `SCHEDULED`），
     * 而状态机本身不允许未确认状态进入 `SCHEDULED` —— 两者是双保险，缺一不可。
     *
     * 当前代码库中**没有任何日历写入实现**（M4 尚未开始），所以不存在绕过路径；
     * 等 M4 落地时，写入前必须先调 `withStatus(SCHEDULED)`（见下），再读本属性。
     */
    val isReadyForCalendar: Boolean
        get() = status.allowsCalendarWrite && time?.hasResolvedWindow == true && !needsConfirm

    /**
     * 状态流转。非法流转直接抛异常 —— 因为状态机是代码自己驱动的事件，
     * 不是外部输入，非法流转属于编码错误，越早暴露越好（与字段校验的宽松策略不同）。
     *
     * 进入 [CommitmentStatus.SCHEDULED] 时额外强制两条：必须有已解析的时间、且不存在待确认项。
     * 这是"未确认不得写日历"的第二道闸：即使有人拿到了 `CONFIRMED` 状态，
     * 也不能带着 `needsConfirm = true` 或空时间去排期。
     */
    fun withStatus(next: CommitmentStatus): Commitment {
        require(status.canTransitionTo(next)) {
            "非法状态流转：${status.label} → ${next.label}"
        }
        if (next == CommitmentStatus.SCHEDULED) {
            require(time?.hasResolvedWindow == true) {
                "进入「已写入日历」前必须有已解析的时间（当前时间：${time?.raw ?: "缺失"}）"
            }
            require(!needsConfirm) {
                "存在待用户确认的字段时，不得进入「已写入日历」"
            }
        }
        return copy(status = next)
    }
}
