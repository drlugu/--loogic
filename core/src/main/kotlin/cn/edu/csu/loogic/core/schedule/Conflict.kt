package cn.edu.csu.loogic.core.schedule

/**
 * 两段占用撞在一起。
 *
 * 保留重叠区间的起止，是为了让界面能说清"撞了多久"，而不是笼统地说"冲突"。
 */
data class Conflict(
    val first: TimeBlock,
    val second: TimeBlock,
    val overlapStartMillis: Long,
    val overlapEndMillis: Long,
    val severity: Severity,
) {
    val overlapMillis: Long get() = overlapEndMillis - overlapStartMillis

    /** 两个占用里更"不能让"的那一个，改约时优先动另一个。 */
    val anchor: TimeBlock get() = if (first.priority.weight >= second.priority.weight) first else second
}

/** 冲突严重程度。名字是给界面用的，权重是给排序用的。 */
enum class Severity(val weight: Int, val label: String) {
    LOW(1, "轻微"),
    MEDIUM(2, "需注意"),
    HIGH(3, "严重"),
    CRITICAL(4, "必须处理"),
    ;

    /** 升一级，已经最高则保持。 */
    fun escalate(): Severity = when (this) {
        LOW -> MEDIUM
        MEDIUM -> HIGH
        HIGH -> CRITICAL
        CRITICAL -> CRITICAL
    }
}
