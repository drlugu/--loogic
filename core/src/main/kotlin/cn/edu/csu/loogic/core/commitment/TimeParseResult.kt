package cn.edu.csu.loogic.core.commitment

/**
 * 一次时间解析的结果。
 *
 * 设计要点：**不确定性不进入 [TimeExpr]**。契约是冻结的，`TimeExpr` 只描述"已经解析出来的时间"；
 * "还需不需要问用户""有几个候选""为什么说不准"都属于解析过程的产物，放在这里。
 *
 * 三层含义要分清：
 * 1. [expr] 永远是一个**合法**的 `TimeExpr`（解析不出就是 VAGUE）；
 * 2. [needsConfirmation] 表示**必须让用户看一眼**才能继续（不等于"解析失败"）；
 * 3. [confidence] 只是内部排序/提示用，**不能替代用户确认**。
 */
data class TimeParseResult(
    /** 解析结果；解析失败时是保留原文的 VAGUE。 */
    val expr: TimeExpr,
    /** 是否需要用户确认后才能进入后续流程。 */
    val needsConfirmation: Boolean,
    /** 0..1 的置信度，仅用于排序与提示。 */
    val confidence: Float,
    /** 需要确认或未能解析时的原因；能确定时可以为 null。 */
    val reason: ParseReason?,
    /** 歧义时的候选（P0 不产生候选，结构上先留好）。 */
    val alternatives: List<TimeExpr> = emptyList(),
) {
    init {
        require(confidence in 0f..1f) { "confidence 必须在 0..1 之间：$confidence" }

        // 要说"需要确认"，就必须说清为什么 —— 否则确认页无从下手
        require(!needsConfirmation || reason != null) { "需要确认时必须给出 ParseReason" }

        if (expr.precision == TimePrecision.VAGUE) {
            require(needsConfirmation) { "模糊结果必须标记 needsConfirmation" }
            require(reason != null) { "模糊结果必须说明 ParseReason" }
            // TimeExpr 已保证 VAGUE 无窗口，这里再断言一次，防止将来改动遗漏
            require(expr.startMillis == null && expr.endMillis == null) {
                "模糊结果不得携带时间窗口"
            }
        }

        // 候选必须与主结果同基准、同时区，否则确认页无法一起展示
        alternatives.forEach { alternative ->
            require(alternative.baseMillis == expr.baseMillis) {
                "候选的 baseMillis 必须与主结果一致：${alternative.baseMillis} != ${expr.baseMillis}"
            }
            require(alternative.parseZoneId == expr.parseZoneId) {
                "候选的 parseZoneId 必须与主结果一致：${alternative.parseZoneId} != ${expr.parseZoneId}"
            }
        }
        require(alternatives.distinct().size == alternatives.size) { "候选不应重复" }
    }

    val hasAlternatives: Boolean get() = alternatives.isNotEmpty()
}
