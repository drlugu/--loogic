package cn.edu.csu.loogic.core.commitment

import cn.edu.csu.loogic.core.schedule.BlockSource
import cn.edu.csu.loogic.core.schedule.ConflictDetector
import cn.edu.csu.loogic.core.schedule.TimeBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 截止/日程与 M3 的映射（Mapper + Detector 集成）。
 *
 * 重点验证「截止不占用时间」这条业务语义，而不只是测试通过：
 * 截止窗口若被映射成占用块，会与整周每一场会议"冲突"，那是错的。
 */
class CommitmentScheduleMapperTest {

    private val base = CommitmentFixtures.MESSAGE_AT
    private val day = CommitmentFixtures.DAY
    private val zone = "Asia/Shanghai"

    private fun meeting(startMillis: Long, endMillis: Long) = TimeBlock(
        id = "m-1",
        title = "开会",
        startMillis = startMillis,
        endMillis = endMillis,
    )

    private fun deadline(atMillis: Long) = TimeExpr.deadlineAt("周五前", base, atMillis, zone)

    // ---- 占用块 ----

    @Test
    fun `普通窗口映射为占用块 且不增加时长`() {
        val window = TimeExpr.window("明天上午", base, base + day, base + day + 4 * 60 * 60_000L, TimePrecision.HALF_DAY, zone)

        val block = requireNotNull(CommitmentScheduleMapper.toOccupancyBlock(window, id = "c-1", title = "写材料"))

        assertEquals(base + day, block.startMillis)
        assertEquals(base + day + 4 * 60 * 60_000L, block.endMillis)
        assertEquals(4 * 60 * 60_000L, block.durationMillis)
        assertEquals(BlockSource.COMMITMENT, block.source)
    }

    @Test
    fun `固定时刻映射为占用用的零时长点`() {
        val instant = TimeExpr.instant("周五 15 点见", base, base + day, zone)

        val block = requireNotNull(CommitmentScheduleMapper.toOccupancyBlock(instant, id = "c-2", title = "见面"))

        assertTrue(block.isInstant)
        assertEquals(0L, block.durationMillis)
    }

    @Test
    fun `截止不映射为占用块`() {
        assertNull(
            "精确截止不是占用",
            CommitmentScheduleMapper.toOccupancyBlock(deadline(base + day), id = "c-3", title = "交报告"),
        )

        val deadlineWindow = TimeExpr.deadlineWindow("这周内必须交", base, base, base + 5 * day, zone)
        assertNull(
            "截止窗口不是占用，否则会与整周会议误报冲突",
            CommitmentScheduleMapper.toOccupancyBlock(deadlineWindow, id = "c-4", title = "交材料"),
        )
    }

    // ---- 截止块 ----

    @Test
    fun `精确截止映射为零时长截止块`() {
        val block = requireNotNull(
            CommitmentScheduleMapper.toDeadlineBlock(deadline(base + 3 * day), id = "c-5", title = "交报告"),
        )

        assertTrue(block.isInstant)
        assertEquals(0L, block.durationMillis)
        assertEquals(base + 3 * day, block.startMillis)
    }

    @Test
    fun `截止窗口的截止时刻取右边界`() {
        val deadlineWindow = TimeExpr.deadlineWindow(
            raw = "这周内必须交",
            baseMillis = base,
            startMillis = base,
            endMillis = base + 5 * day,
            parseZoneId = zone,
        )

        val block = requireNotNull(CommitmentScheduleMapper.toDeadlineBlock(deadlineWindow, id = "c-6", title = "交材料"))

        assertEquals("截止时刻等于窗口右边界", base + 5 * day, block.startMillis)
        assertTrue(block.isInstant)
    }

    @Test
    fun `非截止不映射为截止块`() {
        val window = TimeExpr.dayWindow("周五交报告", base, base + day, zone)
        assertNull(CommitmentScheduleMapper.toDeadlineBlock(window, id = "c-7", title = "交报告"))
    }

    // ---- 与检测器集成 ----

    @Test
    fun `截止点落在会议内部 会被检出`() {
        val block = requireNotNull(
            CommitmentScheduleMapper.toDeadlineBlock(deadline(base + 30 * 60_000L), id = "c-8", title = "交报告"),
        )

        val conflicts = ConflictDetector().detect(listOf(meeting(base, base + 60 * 60_000L), block))

        assertEquals(1, conflicts.size)
        assertEquals("c-8", conflicts.single().second.id)
    }

    @Test
    fun `截止点落在会议边界 不算冲突`() {
        val atStart = requireNotNull(
            CommitmentScheduleMapper.toDeadlineBlock(deadline(base), id = "c-9", title = "交报告"),
        )
        val atEnd = requireNotNull(
            CommitmentScheduleMapper.toDeadlineBlock(deadline(base + 60 * 60_000L), id = "c-10", title = "交报告"),
        )
        val the = meeting(base, base + 60 * 60_000L)

        assertTrue("起点边界不算冲突", ConflictDetector().detect(listOf(the, atStart)).isEmpty())
        assertTrue("终点边界不算冲突", ConflictDetector().detect(listOf(the, atEnd)).isEmpty())
    }

    @Test
    fun `普通相邻窗口不冲突`() {
        val previous = meeting(base - 60 * 60_000L, base)
        val current = requireNotNull(
            CommitmentScheduleMapper.toOccupancyBlock(
                TimeExpr.dayWindow("周五", base, base, zone),
                id = "c-11",
                title = "写材料",
            ),
        )

        assertTrue(ConflictDetector().detect(listOf(previous, current)).isEmpty())
    }

    @Test
    fun `正数 minOverlap 下瞬时截止冲突仍被报出`() {
        val block = requireNotNull(
            CommitmentScheduleMapper.toDeadlineBlock(deadline(base + 30 * 60_000L), id = "c-12", title = "交报告"),
        )

        val strict = ConflictDetector(minOverlapMillis = 30 * 60_000L)
            .detect(listOf(meeting(base, base + 60 * 60_000L), block))

        assertEquals("零时长冲突不受阈值影响", 1, strict.size)
    }

    @Test
    fun `模糊时间两个映射都为空`() {
        val vague = TimeExpr.vague("尽快", base, zone)

        assertNull(CommitmentScheduleMapper.toOccupancyBlock(vague, id = "c-13", title = "回复"))
        assertNull(CommitmentScheduleMapper.toDeadlineBlock(vague, id = "c-13", title = "回复"))
    }

    @Test
    fun `时间缺失时两个映射都为空`() {
        assertNull(CommitmentScheduleMapper.toOccupancyBlock(null, id = "c-14", title = "未知"))
        assertNull(CommitmentScheduleMapper.toDeadlineBlock(null, id = "c-14", title = "未知"))
    }

    // ---- 承诺级别 ----

    @Test
    fun `承诺级别的截止映射用事项作为标题`() {
        val commitment = CommitmentFixtures.commitment(
            time = TimeExpr.deadlineAt("周五前", CommitmentFixtures.MESSAGE_AT, base + 3 * day, zone),
        )

        val block = requireNotNull(CommitmentScheduleMapper.toDeadlineBlock(commitment))

        assertEquals(commitment.id, block.id)
        assertEquals("发报告", block.title)
        assertFalse(block.movable.not())
    }
}
