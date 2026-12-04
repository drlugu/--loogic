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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 日历写入映射：什么该写、写成什么样、什么时候不写。 */
class CalendarEventFactoryTest {

    private val zoneId = "Asia/Shanghai"
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun millis(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun commitment(
        time: TimeExpr?,
        status: CommitmentStatus = CommitmentStatus.CONFIRMED,
        needsConfirm: Boolean = false,
        what: String = "开会",
    ) = Commitment(
        id = "c-1",
        direction = CommitmentDirection.ME,
        owner = Owner.Self,
        what = what,
        time = time,
        evidence = Evidence("m-1", "明天9点开会", base, "conv-1", "张三", "com.tencent.mm"),
        confidence = 0.9f,
        needsConfirm = needsConfirm,
        status = status,
        extractedAtMillis = base,
    )

    @Test
    fun `已确认的完整时段 生成日历事件`() {
        val time = TimeExpr.window(
            raw = "明天9点到11点",
            baseMillis = base,
            startMillis = millis(2026, 11, 21, 9),
            endMillis = millis(2026, 11, 21, 11),
            precision = TimePrecision.HOUR,
            parseZoneId = zoneId,
        )

        val spec = CalendarEventFactory.from(commitment(time))

        assertNotNull(spec)
        spec!!
        assertEquals("开会", spec.title)
        assertEquals(millis(2026, 11, 21, 9), spec.startMillis)
        assertEquals(millis(2026, 11, 21, 11), spec.endMillis)
        assertEquals(zoneId, spec.timeZone)
        assertTrue(spec.description.contains("明天9点开会"))
        assertEquals(spec.startMillis - 10 * 60_000L, spec.reminderAtMillis)
    }

    @Test
    fun `未确认的承诺不写日历`() {
        val time = TimeExpr.window(
            "明天9点到11点", base, millis(2026, 11, 21, 9), millis(2026, 11, 21, 11),
            TimePrecision.HOUR, zoneId,
        )

        assertNull(CalendarEventFactory.from(commitment(time, status = CommitmentStatus.CANDIDATE)))
        assertNull(CalendarEventFactory.from(commitment(time, needsConfirm = true)))
    }

    @Test
    fun `截止任务不写日历`() {
        val deadline = TimeExpr.deadlineWindow(
            raw = "周五前",
            baseMillis = base,
            startMillis = base,
            endMillis = millis(2026, 11, 21, 0),
            parseZoneId = zoneId,
        )

        assertNull(CalendarEventFactory.from(commitment(deadline)))
    }

    @Test
    fun `精确时刻不凑时长 不写日历`() {
        val instant = TimeExpr.instant("明天9点整", base, millis(2026, 11, 21, 9), zoneId)

        assertNull(CalendarEventFactory.from(commitment(instant)))
    }

    @Test
    fun `模糊时间不写日历`() {
        val vague = TimeExpr.vague("回头再说", base, zoneId)

        assertNull(CalendarEventFactory.from(commitment(vague)))
    }

    @Test
    fun `没有时间不写日历`() {
        assertNull(CalendarEventFactory.from(commitment(null)))
    }
}
