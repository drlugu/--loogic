package cn.edu.csu.loogic.core.calendar

import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.Evidence
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimePrecision
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 写日历前的冲突检查：只比较占用型承诺，点事件与截止不参与。 */
class CommitmentConflictCheckerTest {

    private val zoneId = "Asia/Shanghai"
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun at(h: Int, min: Int = 0): Long =
        LocalDateTime.of(2026, 11, 21, h, min).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun window(id: String, start: Long, end: Long, what: String = "开会") = Commitment(
        id = id,
        direction = CommitmentDirection.ME,
        owner = Owner.Self,
        what = what,
        time = TimeExpr.window("明天", base, start, end, TimePrecision.HOUR, zoneId),
        evidence = Evidence("m-$id", "明天开会", base, "conv-1"),
        confidence = 0.9f,
        needsConfirm = false,
        status = CommitmentStatus.SCHEDULED,
        extractedAtMillis = base,
    )

    private fun instant(id: String) = Commitment(
        id = id,
        direction = CommitmentDirection.ME,
        owner = Owner.Self,
        what = "签到",
        time = TimeExpr.instant("明天9点", base, at(9), zoneId),
        evidence = Evidence("m-$id", "明天9点签到", base, "conv-1"),
        confidence = 0.9f,
        needsConfirm = false,
        status = CommitmentStatus.SCHEDULED,
        extractedAtMillis = base,
    )

    private fun deadline(id: String) = Commitment(
        id = id,
        direction = CommitmentDirection.ME,
        owner = Owner.Self,
        what = "交报告",
        time = TimeExpr.deadlineWindow("周五前", base, base, at(18), zoneId),
        evidence = Evidence("m-$id", "周五前交报告", base, "conv-1"),
        confidence = 0.9f,
        needsConfirm = false,
        status = CommitmentStatus.SCHEDULED,
        extractedAtMillis = base,
    )

    @Test
    fun `时间重叠产生冲突`() {
        val existing = listOf(window("a", at(9), at(11)))
        val candidate = window("b", at(10), at(12))

        val conflicts = CommitmentConflictChecker.conflicts(candidate, existing)

        assertEquals(1, conflicts.size)
        assertTrue(conflicts.single().first.id == "b" || conflicts.single().second.id == "b")
    }

    @Test
    fun `首尾相接不算冲突`() {
        val existing = listOf(window("a", at(9), at(10)))
        val candidate = window("b", at(10), at(11))

        assertTrue(CommitmentConflictChecker.conflicts(candidate, existing).isEmpty())
    }

    @Test
    fun `点事件不参与冲突`() {
        val existing = listOf(window("a", at(9), at(11)))
        val candidate = instant("b")

        assertTrue(CommitmentConflictChecker.conflicts(candidate, existing).isEmpty())
    }

    @Test
    fun `截止任务不占时间 不构成冲突`() {
        val existing = listOf(window("a", at(9), at(11)))
        val candidate = deadline("b")

        assertTrue(CommitmentConflictChecker.conflicts(candidate, existing).isEmpty())
    }

    @Test
    fun `不与自己冲突`() {
        val candidate = window("a", at(9), at(11))

        assertTrue(CommitmentConflictChecker.conflicts(candidate, listOf(candidate)).isEmpty())
    }
}
