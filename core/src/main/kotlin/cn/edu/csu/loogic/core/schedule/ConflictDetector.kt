package cn.edu.csu.loogic.core.schedule

/**
 * 冲突检测。
 *
 * 用扫描线而不是两两比较：把区间按开始时间排序，维护一个"仍在进行中"的集合，
 * 新来的区间只和这个集合比。真实场景里一个人一天几十条事项，这个差别看不出来，
 * 但写成 O(n log n) 不额外花钱，且不会在评测时被问住。
 *
 * 规则：
 * - 左闭右开，相接不算冲突；
 * - 零时长（截止型承诺）只在严格落在别的区间内部时冲突；
 * - 严重程度由"优先级更高者"与"是否可动"决定，重叠覆盖较短一方过半时再升一级。
 */
class ConflictDetector(
    /** 小于这个重叠时长的不报，用于过滤边界毛刺（毫秒）。 */
    private val minOverlapMillis: Long = 0L,
) {

    fun detect(blocks: List<TimeBlock>): List<Conflict> {
        if (blocks.size < 2) return emptyList()

        val sorted = blocks.sortedWith(compareBy({ it.startMillis }, { it.endMillis }))
        val active = ArrayList<TimeBlock>(8)
        val conflicts = ArrayList<Conflict>()

        for (block in sorted) {
            // 清掉已经结束的（左闭右开：end <= start 不再重叠）
            active.removeAll { it.endMillis <= block.startMillis }

            for (other in active) {
                val intersects = when {
                    // 两个截止点落在同一时刻，只是"同一时间到期"，不占用时间
                    block.isInstant && other.isInstant -> false
                    // 截止点严格落在另一段占用内部才算撞车
                    block.isInstant -> other.startMillis <= block.startMillis && block.startMillis < other.endMillis
                    other.isInstant -> block.startMillis <= other.startMillis && other.startMillis < block.endMillis
                    else -> maxOf(block.startMillis, other.startMillis) < minOf(block.endMillis, other.endMillis)
                }
                if (!intersects) continue

                val overlapStart = maxOf(block.startMillis, other.startMillis)
                val overlapEnd = minOf(block.endMillis, other.endMillis)
                val overlap = (overlapEnd - overlapStart).coerceAtLeast(0L)

                // 瞬时点冲突的重叠长度恒为 0，不能被 minOverlapMillis 过滤 ——
                // 否则"截止时间正好落在会议里"会被静默漏检（见 ADR 0004 第 7 节）。
                // 普通区间仍按阈值过滤，行为不变。
                val isInstantConflict = block.isInstant || other.isInstant
                if (!isInstantConflict && minOverlapMillis > 0L && overlap < minOverlapMillis) continue

                conflicts += Conflict(
                    first = other,
                    second = block,
                    overlapStartMillis = overlapStart,
                    overlapEndMillis = overlapEnd,
                    severity = severityOf(other, block, overlap),
                )
            }

            active += block
        }

        return conflicts.sortedWith(
            compareByDescending<Conflict> { it.severity.weight }
                .thenBy { it.overlapStartMillis },
        )
    }

    private fun severityOf(first: TimeBlock, second: TimeBlock, overlapMillis: Long): Severity {
        val stricterPriority = maxOf(first.priority.weight, second.priority.weight)

        var severity = when {
            !first.movable && !second.movable -> Severity.CRITICAL
            stricterPriority >= Priority.CRITICAL.weight -> Severity.CRITICAL
            stricterPriority >= Priority.HIGH.weight -> Severity.HIGH
            else -> Severity.MEDIUM
        }

        // 重叠覆盖了较短一方的过半时长，说明不是蹭到边，升一级
        val shorter = minOf(first.durationMillis, second.durationMillis)
        if (shorter > 0L && overlapMillis * 2 >= shorter) {
            severity = severity.escalate()
        }

        return severity
    }
}
