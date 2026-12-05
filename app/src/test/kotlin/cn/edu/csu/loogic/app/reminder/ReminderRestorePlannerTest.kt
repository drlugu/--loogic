package cn.edu.csu.loogic.app.reminder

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

/** 开机恢复提醒的筛选规则。 */
class ReminderRestorePlannerTest {

    private val zoneId = "Asia/Shanghai"
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun at(day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(2026, 11, day, hour, minute).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun commitment(
        id: String,
        status: CommitmentStatus,
        start: Long,
        end: Long,
    ) = Commitment(
        id = id,
        direction = CommitmentDirection.ME,
        owner = Owner.Self,
        what = "开会",
        time = TimeExpr.window("明天", base, start, end, TimePrecision.HOUR, zoneId),
        evidence = Evidence("m-$id", "明天开会", base, "conv-1"),
        confidence = 0.9f,
        needsConfirm = false,
        status = status,
        extractedAtMillis = base,
    )

    @Test
    fun `只恢复已写入日历且尚未到提醒时间的承诺`() {
        val future = commitment("a", CommitmentStatus.SCHEDULED, at(21, 9), at(21, 10))
        val past = commitment("b", CommitmentStatus.SCHEDULED, at(19, 9), at(19, 10))
        val pending = commitment("c", CommitmentStatus.PENDING_CONFIRM, at(21, 9), at(21, 10))

        val result = ReminderRestorePlanner.dueReminders(
            commitments = listOf(future, past, pending),
            nowMillis = at(20, 12),
            reminderMinutes = 10,
        )

        assertEquals(1, result.size)
        assertEquals("a", result.single().commitmentId)
    }

    @Test
    fun `提前分钟数影响提醒时刻`() {
        val item = commitment("a", CommitmentStatus.SCHEDULED, at(21, 9), at(21, 10))

        val ten = ReminderRestorePlanner.dueReminders(listOf(item), at(20, 12), 10).single()
        val thirty = ReminderRestorePlanner.dueReminders(listOf(item), at(20, 12), 30).single()

        assertEquals(at(21, 9) - 10 * 60_000L, ten.reminderAtMillis)
        assertEquals(at(21, 9) - 30 * 60_000L, thirty.reminderAtMillis)
    }

    @Test
    fun `已过提醒时间的不再补提醒`() {
        val item = commitment("a", CommitmentStatus.SCHEDULED, at(21, 9), at(21, 10))

        val result = ReminderRestorePlanner.dueReminders(
            commitments = listOf(item),
            nowMillis = at(21, 8, 55),
            reminderMinutes = 10,
        )

        assertTrue("提醒时刻已过，不应重排", result.isEmpty())
    }

    @Test
    fun `截止与点事件没有日历事件 不参与恢复`() {
        val deadline = commitment("d", CommitmentStatus.SCHEDULED, at(21, 9), at(21, 9))
            .copy(
                time = TimeExpr.deadlineWindow("周五前", base, base, at(21, 0), zoneId),
            )
        val instant = commitment("i", CommitmentStatus.SCHEDULED, at(21, 9), at(21, 9))
            .copy(time = TimeExpr.instant("明天9点", base, at(21, 9), zoneId))

        val result = ReminderRestorePlanner.dueReminders(
            commitments = listOf(deadline, instant),
            nowMillis = at(20, 12),
            reminderMinutes = 10,
        )

        assertTrue(result.isEmpty())
    }
}
