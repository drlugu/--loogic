package cn.edu.csu.loogic.core.schedule

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 改约建议配置。
 *
 * 默认值取自"大学生一天的可安排区间"：8:00–22:00，15 分钟粒度，
 * 最短半小时的整块时间 —— 太碎的间隙提出来也没意义。
 */
data class AdvisorConfig(
    val dayStartHour: Int = 8,
    val dayEndHour: Int = 22,
    val granularityMinutes: Int = 15,
    val minSlotMinutes: Long = 30L,
    val searchDays: Int = 7,
    val maxCandidates: Int = 2,
    val avoidWeekend: Boolean = false,
) {
    init {
        require(dayStartHour in 0..23) { "dayStartHour 必须在 0..23" }
        require(dayEndHour in 1..24) { "dayEndHour 必须在 1..24" }
        require(dayEndHour > dayStartHour) { "dayEndHour 必须晚于 dayStartHour" }
        require(granularityMinutes > 0) { "granularityMinutes 必须为正" }
        require(maxCandidates > 0) { "maxCandidates 必须为正" }
    }
}

/** 一个可用的候选时间。 */
data class Suggestion(
    val startMillis: Long,
    val endMillis: Long,
    val score: Long,
) {
    val durationMinutes: Long get() = (endMillis - startMillis) / 60_000L
}

/**
 * 改约建议：冲突发生后，给用户两个"可以选"的时间，而不是只说一句"你撞车了"。
 *
 * 打分逻辑刻意朴素且可解释：
 * 1. 越接近原时间越好（同一天、相近时段最容易被接受）；
 * 2. 同一天里优先与原时间同一时段；
 * 3. 每日只取一个最优，避免给出"同一天两个都行"这种等于没给的选择。
 *
 * 全部计算是纯函数式，不读系统时钟（`nowMillis` 显式传入），因此可测。
 */
class RescheduleAdvisor(
    private val config: AdvisorConfig = AdvisorConfig(),
    private val detector: ConflictDetector = ConflictDetector(),
) {

    fun suggest(
        target: TimeBlock,
        occupied: List<TimeBlock>,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<Suggestion> {
        val durationMinutes = durationMinutesOf(target)
        val durationMillis = durationMinutes * 60_000L
        val others = occupied.filter { it.id != target.id }

        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val candidates = ArrayList<Suggestion>()

        for (dayOffset in 0 until config.searchDays) {
            val day = today.plusDays(dayOffset.toLong())
            if (config.avoidWeekend && isWeekend(day)) continue

            val best = bestSlotInDay(target, day, durationMinutes, durationMillis, others, nowMillis, zoneId)
            if (best != null) candidates += best
        }

        return candidates
            .sortedWith(compareBy({ it.score }, { it.startMillis }))
            .take(config.maxCandidates)
    }

    /** 冲突里可被移动的一侧，没有可移动的就返回 null（只能请用户自己决定）。 */
    fun movableSideOf(conflict: Conflict): TimeBlock? = when {
        conflict.first.movable && !conflict.second.movable -> conflict.first
        conflict.second.movable && !conflict.first.movable -> conflict.second
        conflict.first.movable && conflict.second.movable ->
            if (conflict.first.priority.weight <= conflict.second.priority.weight) conflict.first else conflict.second
        else -> null
    }

    private fun bestSlotInDay(
        target: TimeBlock,
        day: LocalDate,
        durationMinutes: Long,
        durationMillis: Long,
        occupied: List<TimeBlock>,
        nowMillis: Long,
        zoneId: ZoneId,
    ): Suggestion? {
        val dayStart = day.atStartOfDay(zoneId).plusHours(config.dayStartHour.toLong())
        val totalMinutes = (config.dayEndHour - config.dayStartHour) * 60L

        var best: Suggestion? = null
        var offset = 0L

        while (offset + durationMinutes <= totalMinutes) {
            val startMillis = dayStart.plusMinutes(offset).toInstant().toEpochMilli()
            offset += config.granularityMinutes.toLong()

            val endMillis = startMillis + durationMillis
            if (endMillis <= nowMillis) continue
            if (occupied.any { it.occupies(startMillis, endMillis) }) continue

            val score = scoreOf(target, startMillis, zoneId)
            if (best == null || score < best.score) {
                best = Suggestion(startMillis, endMillis, score)
            }
        }

        return best
    }

    /**
     * 分数越小越好：
     * - 与目标开始时间的距离（主因：越接近原时间越容易被接受）；
     * - 与目标时段的小时分差（同一天里尽量同一时间做同一件事）。
     *
     * 刻意不加"未来太远"的惩罚项：目标时间本身就在过去时，第一项已经足以把候选压到最近。
     */
    private fun scoreOf(
        target: TimeBlock,
        startMillis: Long,
        zoneId: ZoneId,
    ): Long {
        val distanceToTarget = kotlin.math.abs(startMillis - target.startMillis)
        val timeOfDayPenalty = kotlin.math.abs(
            minuteOfDay(target.startMillis, zoneId) - minuteOfDay(startMillis, zoneId),
        ) * 60_000L

        return distanceToTarget + timeOfDayPenalty
    }

    private fun minuteOfDay(millis: Long, zoneId: ZoneId): Int {
        val time = Instant.ofEpochMilli(millis).atZone(zoneId).toLocalTime()
        return time.hour * 60 + time.minute
    }

    private fun durationMinutesOf(target: TimeBlock): Long {
        val fromBlock = target.durationMillis / 60_000L
        return maxOf(config.minSlotMinutes, fromBlock)
    }

    private fun isWeekend(day: LocalDate): Boolean = when (day.dayOfWeek) {
        java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY -> true
        else -> false
    }

    /**
     * 候选时段是否被某段占用挡住（左闭右开）。
     *
     * 这里是**占位判定**，不是冲突结论：截止点（零时长）不占用任何时段，
     * 因此不参与"这个空档能不能用"的判断。冲突结论一律由 [ConflictDetector] 给出。
     */
    private fun TimeBlock.occupies(start: Long, end: Long): Boolean =
        startMillis < end && start < endMillis
}
