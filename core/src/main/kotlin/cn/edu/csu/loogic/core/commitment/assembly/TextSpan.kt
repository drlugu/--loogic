package cn.edu.csu.loogic.core.commitment.assembly

/**
 * 文本区间：**UTF-16 code unit 的半开区间** `[start, endExclusive)`。
 *
 * 为什么不用 Kotlin 的 `IntRange`：`IntRange` 两端都是闭区间（`0..5` 包含 5），
 * 而文本切片习惯用 `substring(start, endExclusive)`。两者混用会在相邻/重叠判断、
 * 身份偏移与 Emoji 边界上出错，因此显式建模。
 *
 * 约定：
 * - `start` 包含，`endExclusive` 不包含；
 * - 单位是 UTF-16 code unit（即 Kotlin `String` 下标）；
 * - 取原文用 [slice]；
 * - 空区间是否合法由**字段用途**决定（时间片段不允许为空，见装配器校验）。
 */
data class TextSpan(
    val start: Int,
    val endExclusive: Int,
) : Comparable<TextSpan> {

    init {
        require(start >= 0) { "区间起点不能为负：$start" }
        require(endExclusive >= start) { "区间终点不能小于起点：[$start, $endExclusive)" }
    }

    val length: Int get() = endExclusive - start

    val isEmpty: Boolean get() = endExclusive == start

    fun slice(text: String): String = text.substring(start, endExclusive)

    /** 与另一个区间是否重叠（相邻不算重叠）。 */
    fun overlaps(other: TextSpan): Boolean =
        start < other.endExclusive && other.start < endExclusive

    /** 是否紧邻（一个的终点正好是另一个的起点）。 */
    fun isAdjacentTo(other: TextSpan): Boolean =
        endExclusive == other.start || other.endExclusive == start

    operator fun contains(offset: Int): Boolean = offset >= start && offset < endExclusive

    override fun compareTo(other: TextSpan): Int = compareValuesBy(this, other, { it.start }, { it.endExclusive })

    override fun toString(): String = "[$start, $endExclusive)"
}
