package cn.edu.csu.loogic.core.commitment

/**
 * 组合解析器：按顺序尝试每个规则解析器，全都"不认识"时才回退到安全实现。
 *
 * 为什么需要它：P1 只有日期规则，P2 会加时刻规则，P3 会加截止规则。
 * 每个规则只认自己那一段，组合器负责串起来 —— 而不是写一个巨大的 if 链。
 *
 * 三条纪律：
 * 1. **不引入全局单例**：由调用方构造注入，测试可以随意替换；
 * 2. **只有"不认识"才回退**：委托返回 `UNSUPPORTED_FORMAT` 才继续问下一个；
 *    像 `MISSING_YEAR`、`INVALID_INPUT` 这种**明确结论**必须原样返回，
 *    否则更具体的原因会被回退吞掉；
 * 3. **不捕获异常**：规则解析器内部的程序错误必须抛出，不能被"安全回退"掩盖 ——
 *    回退是产品行为，不是错误处理。
 */
class CompositeTimeNormalizer(
    private val delegates: List<TimeNormalizer>,
    private val fallback: TimeNormalizer = SafeFallbackTimeNormalizer(),
) : TimeNormalizer {

    init {
        require(delegates.isNotEmpty()) { "组合解析器至少需要一个规则解析器" }
    }

    override fun parse(text: String, receivedAtMillis: Long, zoneId: String): TimeParseResult {
        for (delegate in delegates) {
            val result = delegate.parse(text, receivedAtMillis, zoneId)
            if (result.reason != ParseReason.UNSUPPORTED_FORMAT) return result
        }

        val fallbackResult = fallback.parse(text, receivedAtMillis, zoneId)
        // 回退只负责"没有规则认识"，不该产出需要确认以外的判断
        return if (fallbackResult.reason == null) {
            fallbackResult.copy(
                needsConfirmation = true,
                reason = ParseReason.UNSUPPORTED_FORMAT,
            )
        } else {
            fallbackResult
        }
    }
}
