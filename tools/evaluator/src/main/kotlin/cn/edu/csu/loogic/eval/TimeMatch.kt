package cn.edu.csu.loogic.eval

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 解析后的时间区间，毫秒。 */
data class TimeRange(val startMillis: Long, val endMillis: Long) {
    val isEmpty: Boolean get() = endMillis == startMillis
    val durationMillis: Long get() = endMillis - startMillis
}

/**
 * 时间归一化的对比。
 *
 * 为什么不用字符串相等：`2026-11-27T23:59`、`2026-11-27T23:59:00`、`2026-11-27` 是同一个意思。
 *
 * 为什么不用 IoU（交并比）：IoU 对"同样长度、整体平移"过于严厉 ——
 * 两个 60 分钟的块错开 10 分钟，IoU 只有 0.71 但人一看就是对的；
 * 而错开 40 分钟时 IoU 0.2，也确实该判错。改判据是**较短一方的被覆盖率**：
 * 两个块重叠部分占较短块的比例 ≥ 阈值即算命中。瞬时点（截止型承诺）单独处理：
 * 落在对方区间内就算完全命中。
 */
object TimeMatch {

    /** 默认覆盖率阈值：重叠部分至少占较短一方的 50%。 */
    const val DEFAULT_MIN_OVERLAP: Double = 0.5

    fun parse(startText: String?, endText: String?, zoneId: ZoneId = ZoneId.systemDefault()): TimeRange? {
        val start = parseSingle(startText, zoneId) ?: return null
        val end = parseSingle(endText, zoneId) ?: start
        return if (end >= start) TimeRange(start, end) else TimeRange(end, start)
    }

    /**
     * 0..1 的匹配分：1 表示完全覆盖，0 表示毫无重叠。
     */
    fun score(a: TimeRange, b: TimeRange): Double {
        if (a.isEmpty) return if (contains(b, a.startMillis)) 1.0 else 0.0
        if (b.isEmpty) return if (contains(a, b.startMillis)) 1.0 else 0.0

        val overlapStart = maxOf(a.startMillis, b.startMillis)
        val overlapEnd = minOf(a.endMillis, b.endMillis)
        val overlap = (overlapEnd - overlapStart).coerceAtLeast(0L)
        if (overlap <= 0L) return 0.0

        val shorter = minOf(a.durationMillis, b.durationMillis)
        if (shorter <= 0L) return 0.0
        return (overlap.toDouble() / shorter.toDouble()).coerceIn(0.0, 1.0)
    }

    fun matches(expected: TimeRange?, actual: TimeRange?, minOverlap: Double = DEFAULT_MIN_OVERLAP): Boolean {
        if (expected == null && actual == null) return true
        if (expected == null || actual == null) return false
        return score(expected, actual) >= minOverlap
    }

    private fun contains(range: TimeRange, point: Long): Boolean =
        point in range.startMillis..range.endMillis

    private fun parseSingle(text: String?, zoneId: ZoneId): Long? {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return null

        return runCatching {
            LocalDateTime.parse(value).atZone(zoneId).toInstant().toEpochMilli()
        }.recoverCatching {
            // 只给到日期时按当天结束处理：这是"周五前"这类截止型表达的常见含义
            LocalDate.parse(value).atTime(23, 59, 59).atZone(zoneId).toInstant().toEpochMilli()
        }.getOrNull()
    }
}
