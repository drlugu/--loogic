package cn.edu.csu.loogic.core.commitment

/**
 * 生产用的解析器入口（**不是全局单例**，每次调用创建一个新实例）。
 *
 * 顺序按已批准的优先级：
 * 1. [DeadlineRuleNormalizer] —— 截止优先，避免"周五前"被当成日程；
 * 2. [DateTimeRuleNormalizer] —— 普通日期 + 时刻；
 * 3. 安全回退 —— 全都不认识时返回 VAGUE。
 *
 * 三条保证（由 [CompositeTimeNormalizer] 落实并有测试）：
 * - 截止规则优先；
 * - 明确结论（缺年份/无效/需确认）不会被回退吞掉；
 * - 程序异常向上抛出，不伪装成解析失败。
 *
 * P4 只提供入口，**不接入 M2 抽取主流程**。
 */
object TimeNormalizerFactory {

    fun create(): TimeNormalizer = CompositeTimeNormalizer(
        delegates = listOf(
            DeadlineRuleNormalizer(),
            DateTimeRuleNormalizer(),
        ),
    )
}
