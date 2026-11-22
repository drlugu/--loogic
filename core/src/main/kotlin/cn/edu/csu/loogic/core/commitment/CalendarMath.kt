package cn.edu.csu.loogic.core.commitment

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 本地日期/时刻 → 绝对毫秒，并把夏令时的三种情况显式区分出来。
 *
 * - 正常：[InstantResolution.Exact]
 * - 跳变缺口（本地时间不存在）：[InstantResolution.Gap]，调用方必须报 `DST_GAP`，**不得顺延**
 * - 重复时刻（本地时间出现两次）：[InstantResolution.Overlap]，主结果取较早，较晚的作为候选
 */
internal sealed interface InstantResolution {
    data class Exact(val millis: Long) : InstantResolution
    data object Gap : InstantResolution

    /** 同一个本地时间对应两个绝对时刻。 */
    data class Overlap(val earlierMillis: Long, val laterMillis: Long) : InstantResolution
}

internal object CalendarMath {

    fun startOfDay(date: LocalDate, zone: ZoneId): InstantResolution =
        resolve(date.atStartOfDay(), zone)

    fun atTime(date: LocalDate, hour: Int, minute: Int, zone: ZoneId): InstantResolution =
        resolve(date.atTime(hour, minute), zone)

    private fun resolve(local: LocalDateTime, zone: ZoneId): InstantResolution {
        val offsets = zone.rules.getValidOffsets(local)
        return when {
            offsets.isEmpty() -> InstantResolution.Gap
            offsets.size > 1 -> {
                val candidates = offsets.map { local.toInstant(it).toEpochMilli() }.sorted()
                InstantResolution.Overlap(earlierMillis = candidates.first(), laterMillis = candidates.last())
            }
            else -> InstantResolution.Exact(local.atZone(zone).toInstant().toEpochMilli())
        }
    }
}
