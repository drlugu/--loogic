package cn.edu.csu.loogic.core.schedule

/**
 * 日程里的一段占用时间。
 *
 * 这是 M3（对账与冲突）的输入契约：它刻意**不区分**"来自聊天里的承诺"和"来自系统日历的事项" ——
 * 对冲突检测来说，两者都只是"某个时间段被占了"。抽取层（M2）负责把一句话变成 [TimeBlock]，
 * 日历层（M4）负责把系统日程读成 [TimeBlock]。
 *
 * 时间区间是**左闭右开** `[startMillis, endMillis)`：
 * 9:00–10:00 与 10:00–11:00 不算冲突，这是会议排期的常识。
 *
 * 零时长（`startMillis == endMillis`）表示"某个时刻前要做完"的截止型承诺，
 * 例如"周五前发你"。它只会与真正覆盖该时刻的区间冲突。
 */
data class TimeBlock(
    val id: String,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val priority: Priority = Priority.NORMAL,
    val source: BlockSource = BlockSource.COMMITMENT,
    /** 是否可改约。不可改约的（如对方定的会议）冲突更严重。 */
    val movable: Boolean = true,
) {
    init {
        require(endMillis >= startMillis) { "结束时间不能早于开始时间：$startMillis > $endMillis" }
    }

    val durationMillis: Long get() = endMillis - startMillis

    val isInstant: Boolean get() = endMillis == startMillis

    /**
     * 区间占位判定（左闭右开）。
     *
     * **不用于冲突结论**。原因不是结论不同，而是它**没有"瞬时点"这个概念**：
     * 零时长块在它眼里是空区间，能否得出正确结论取决于 `<` 与扫描线清理顺序的巧合。
     * 当前边界结论与 [ConflictDetector] 一致（都由 `TimeBlockOverlapsTest` 的一致性矩阵钉住），
     * 但这不构成"可以拿它做冲突判定"的理由 —— 冲突业务一律走 [ConflictDetector.detect]。
     */
    @Deprecated(
        message = "仅作占位判定，不表达瞬时点语义；冲突判定请使用 ConflictDetector",
        replaceWith = ReplaceWith("ConflictDetector().detect(listOf(this, other)).isNotEmpty()"),
        level = DeprecationLevel.WARNING,
    )
    fun overlaps(other: TimeBlock): Boolean =
        startMillis < other.endMillis && other.startMillis < endMillis

    /**
     * 与给定区间是否重叠（左闭右开）。
     *
     * 语义同 [overlaps]：只做占位判定，**不得用于冲突结论**。
     */
    @Deprecated(
        message = "仅作占位判定，不表达瞬时点语义；冲突判定请使用 ConflictDetector",
        replaceWith = ReplaceWith("ConflictDetector().detect(listOf(this, TimeBlock(\"probe\", \"probe\", start, end))).isNotEmpty()"),
        level = DeprecationLevel.WARNING,
    )
    fun overlaps(start: Long, end: Long): Boolean =
        startMillis < end && start < endMillis
}

/** 优先级。数值越大越不能让。 */
enum class Priority(val weight: Int) {
    LOW(1),
    NORMAL(2),
    HIGH(3),
    CRITICAL(4),
}

/** 这条占用从哪来，用于界面上给出不同措辞与不同处理策略。 */
enum class BlockSource(val label: String) {
    /** 从聊天里抽出来的承诺。 */
    COMMITMENT("聊天承诺"),

    /** 系统日历里已有的事项。 */
    CALENDAR("已有日程"),

    /** 固定会议、课程等不可动的时间。 */
    FIXED("固定安排"),
}
