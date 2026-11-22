package cn.edu.csu.loogic.core.commitment

/**
 * 时间解析器。把一段聊天文本转成**冻结的** [TimeExpr]。
 *
 * 三条铁律（来自已冻结的 M2 契约）：
 *
 * 1. **基准只来自消息**：[receivedAtMillis] 是消息接收时间，解析器不得读取系统当前时间；
 * 2. **时区只来自调用方**：[zoneId] 由应用层取设备时区后显式传入，解析器不自己读设备时区，
 *    也绝不猜测消息发送者的时区；
 * 3. **宁可说不准**：识别不了就返回 VAGUE + 需要确认，绝不编造日期或时段。
 *
 * 实现分阶段：
 * - [SafeFallbackTimeNormalizer]：P0，只做输入校验与安全回退；
 * - 规则解析器（P1–P3）将实现同一接口，逐步替换默认实现。
 */
interface TimeNormalizer {

    /**
     * @param text 消息原文；不得为空（空文本属于上游错误）
     * @param receivedAtMillis 消息接收时间戳（epoch 毫秒），必须 > 0
     * @param zoneId IANA 时区 ID，例如 `Asia/Shanghai`
     */
    fun parse(text: String, receivedAtMillis: Long, zoneId: String): TimeParseResult
}

/**
 * P0 的安全回退实现：**不做任何自然语言解析**，把所有非空文本都当作"暂不支持"，
 * 返回保留原文的 VAGUE，并标记需要用户确认。
 *
 * 它的价值有两个：
 * 1. 让上层（M2 抽取流水线、M5 确认页）现在就能按最终接口接起来；
 * 2. 把"绝不做猜测"这条约束用代码固定下来——后续加规则时，只会让它**少走**这个分支，
 *    不会让它变得更愿意猜。
 *
 * 输入校验策略：
 * - 空文本、非法时区、无效时间戳 → **抛 [IllegalArgumentException]**。
 *   这些都是调用方错误（M1 已保证不产出空消息、应用层保证传合法时区），
 *   静默返回一个"看起来正常"的结果会掩盖 bug；
 * - 非空但识别不了 → 返回 VAGUE（这是产品状态，不是错误）。
 */
class SafeFallbackTimeNormalizer : TimeNormalizer {

    override fun parse(text: String, receivedAtMillis: Long, zoneId: String): TimeParseResult {
        NormalizerInput.requireValid(text, receivedAtMillis, zoneId)

        // 原文原样保留（含首尾空格），不做 trim —— 用户核对时需要看到真实内容
        val vague = TimeExpr.vague(
            raw = text,
            baseMillis = receivedAtMillis,
            parseZoneId = zoneId,
        )

        return TimeParseResult(
            expr = vague,
            needsConfirmation = true,
            confidence = 0f,
            reason = ParseReason.UNSUPPORTED_FORMAT,
        )
    }
}
