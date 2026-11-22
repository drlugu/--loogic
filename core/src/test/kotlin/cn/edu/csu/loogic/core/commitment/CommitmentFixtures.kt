package cn.edu.csu.loogic.core.commitment

/** 测试用夹具：一条"周五前把报告发你"的标准承诺。 */
internal object CommitmentFixtures {

    /** 固定基准时间，避免测试依赖当前时钟。 */
    const val MESSAGE_AT: Long = 1_764_000_000_000L

    const val MINUTE: Long = 60_000L
    const val DAY: Long = 86_400_000L

    fun evidence(
        quote: String = "周五前把报告发你",
        at: Long = MESSAGE_AT,
    ): Evidence = Evidence(
        messageId = "msg-1",
        quote = quote,
        messageReceivedAtMillis = at,
        conversationKey = "conv-1",
        sender = "张三",
        sourcePackage = "com.tencent.mm",
    )

    fun deadlineTime(
        at: Long = MESSAGE_AT,
        target: Long = MESSAGE_AT + 3 * DAY,
    ): TimeExpr = TimeExpr.deadlineAt(
        raw = "周五前",
        baseMillis = at,
        atMillis = target,
        parseZoneId = "Asia/Shanghai",
    )

    fun commitment(
        id: String = "c-1",
        direction: CommitmentDirection = CommitmentDirection.OTHER,
        owner: Owner = Owner.Person("张三"),
        what: String = "发报告",
        time: TimeExpr? = deadlineTime(),
        evidence: Evidence = evidence(),
        confidence: Float = 0.9f,
        needsConfirm: Boolean = false,
        status: CommitmentStatus = CommitmentStatus.PENDING_CONFIRM,
        extractedAtMillis: Long = MESSAGE_AT + MINUTE,
        condition: String? = null,
        place: String? = null,
    ): Commitment = Commitment(
        id = id,
        direction = direction,
        owner = owner,
        what = what,
        time = time,
        evidence = evidence,
        confidence = confidence,
        needsConfirm = needsConfirm,
        status = status,
        extractedAtMillis = extractedAtMillis,
        condition = condition,
        place = place,
    )
}
