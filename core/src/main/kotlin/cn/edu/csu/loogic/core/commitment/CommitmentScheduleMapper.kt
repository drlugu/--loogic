package cn.edu.csu.loogic.core.commitment

import cn.edu.csu.loogic.core.schedule.BlockSource
import cn.edu.csu.loogic.core.schedule.Priority
import cn.edu.csu.loogic.core.schedule.TimeBlock

/**
 * 把 M2 的 [TimeExpr] 映射成 M3 的 [TimeBlock] —— 全项目**唯一**的转换点。
 *
 * ## 为什么分成两个函数
 *
 * 日程事件和截止任务是两种东西，混在一起会出错：
 *
 * | 概念 | 例子 | 在 M3 里的表示 | 用哪个函数 |
 * |---|---|---|---|
 * | **有起止的日程事件** | 周五 15:00–16:00 开会 | 占用窗口 `[s, e)` | [toOccupancyBlock] |
 * | **有明确截止时刻的任务** | 周五前交报告（截止周六 00:00） | 零时长块 `[t, t]` | [toDeadlineBlock] |
 * | **只有完成窗口的任务** | 这周内必须交 | 取窗口右边界为零时长块 | [toDeadlineBlock] |
 *
 * 关键点：**截止不占用时间**。若把"这周内必须交"映射成一个占满一周的块，
 * 它会和这一周里的每一场会议都"冲突"——那是错的。所以：
 *
 * - [toOccupancyBlock] 对任何 `isDeadline = true` 的表达返回 **null**（显式拒绝，不静默降级）；
 * - [toDeadlineBlock] 只接受截止表达，产出**截止时刻**的零时长块。
 *
 * M4 接线时两个都要调：先取占用块做冲突检测，再把截止块单独提示"这是截止，不是会议"。
 *
 * ## 其他约束
 *
 * 1. 冲突判定一律走 `ConflictDetector`；`TimeBlock.overlaps()` 已 `@Deprecated`（占位判定用）。
 * 2. `ConflictDetector` 的 `minOverlapMillis` 不影响瞬时点冲突（T1-R2 修复）。
 * 3. 瞬时点**严格落在区间内部**才算冲突，落在起点/终点边界都不算（M3 冻结语义）。
 */
object CommitmentScheduleMapper {

    /**
     * 映射为**占用块**（会议类）。
     *
     * - 普通窗口 → `[start, end)`；
     * - 固定时刻（非截止的点）→ `[t, t]` 零时长；
     * - 截止（点或窗口）→ `null`：截止不占用时间；
     * - 模糊或缺失 → `null`（需要用户补时间，而不是当作无冲突）。
     */
    fun toOccupancyBlock(
        time: TimeExpr?,
        id: String,
        title: String,
        priority: Priority = Priority.NORMAL,
        source: BlockSource = BlockSource.COMMITMENT,
        movable: Boolean = true,
    ): TimeBlock? {
        if (time == null) return null
        if (!time.occupiesTime) return null

        val start = time.startMillis ?: return null
        val end = time.endMillis ?: return null

        return TimeBlock(
            id = id,
            title = title,
            startMillis = start,
            endMillis = end,
            priority = priority,
            source = source,
            movable = movable,
        )
    }

    /**
     * 映射为**截止块**：零时长，落在截止时刻。
     *
     * - 精确截止（`INSTANT`）→ `[t, t]`；
     * - 截止窗口（`RANGE`）→ 取右边界 `end` 作为截止时刻；
     * - 非截止或时间缺失 → `null`。
     *
     * 返回的块 `durationMillis == 0`，**不得**再给它补时长。
     */
    fun toDeadlineBlock(
        time: TimeExpr?,
        id: String,
        title: String,
        priority: Priority = Priority.NORMAL,
        movable: Boolean = true,
    ): TimeBlock? {
        if (time == null || !time.isDeadline) return null
        val deadline = time.deadlineMillis ?: return null

        return TimeBlock(
            id = id,
            title = title,
            startMillis = deadline,
            endMillis = deadline,
            priority = priority,
            source = BlockSource.COMMITMENT,
            movable = movable,
        )
    }

    /** 承诺级别的占用块；截止型返回 null。 */
    fun toOccupancyBlock(
        commitment: Commitment,
        priority: Priority = Priority.NORMAL,
        movable: Boolean = true,
    ): TimeBlock? = toOccupancyBlock(
        time = commitment.time,
        id = commitment.id,
        title = commitment.what,
        priority = priority,
        movable = movable,
    )

    /** 承诺级别的截止块；非截止返回 null。 */
    fun toDeadlineBlock(
        commitment: Commitment,
        priority: Priority = Priority.NORMAL,
        movable: Boolean = true,
    ): TimeBlock? = toDeadlineBlock(
        time = commitment.time,
        id = commitment.id,
        title = commitment.what,
        priority = priority,
        movable = movable,
    )
}
