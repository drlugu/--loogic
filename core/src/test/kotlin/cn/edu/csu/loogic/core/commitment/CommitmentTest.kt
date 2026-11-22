package cn.edu.csu.loogic.core.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentTest {

    @Test
    fun `事项内容不能为空`() {
        assertThrows(IllegalArgumentException::class.java) {
            CommitmentFixtures.commitment(what = "  ")
        }
    }

    @Test
    fun `ID 不能为空`() {
        assertThrows(IllegalArgumentException::class.java) {
            CommitmentFixtures.commitment(id = "")
        }
    }

    @Test
    fun `置信度必须落在 0 到 1`() {
        assertThrows(IllegalArgumentException::class.java) {
            CommitmentFixtures.commitment(confidence = 1.5f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CommitmentFixtures.commitment(confidence = -0.1f)
        }
    }

    @Test
    fun `抽取时间必须有效`() {
        assertThrows(IllegalArgumentException::class.java) {
            CommitmentFixtures.commitment(extractedAtMillis = 0L)
        }
    }

    @Test
    fun `未知责任人可以构造 交由校验器判断`() {
        val commitment = CommitmentFixtures.commitment(
            direction = CommitmentDirection.UNKNOWN,
            owner = Owner.Unknown,
        )

        assertEquals(Owner.Unknown, commitment.owner)
        assertEquals(CommitmentDirection.UNKNOWN, commitment.direction)
    }

    @Test
    fun `条件与地点可以为空`() {
        val commitment = CommitmentFixtures.commitment()
        assertEquals(null, commitment.condition)
        assertEquals(null, commitment.place)
    }

    @Test
    fun `合法状态流转返回新对象且不改原对象`() {
        val pending = CommitmentFixtures.commitment(status = CommitmentStatus.PENDING_CONFIRM)

        val confirmed = pending.withStatus(CommitmentStatus.CONFIRMED)

        assertEquals(CommitmentStatus.PENDING_CONFIRM, pending.status)
        assertEquals(CommitmentStatus.CONFIRMED, confirmed.status)
        assertEquals(pending.id, confirmed.id)
    }

    @Test
    fun `未确认状态不能直接跳到已写入日历`() {
        val candidate = CommitmentFixtures.commitment(status = CommitmentStatus.CANDIDATE)

        assertThrows(IllegalArgumentException::class.java) {
            candidate.withStatus(CommitmentStatus.SCHEDULED)
        }
    }

    @Test
    fun `进入已写入日历 必须已有解析好的时间`() {
        val confirmedWithoutTime = CommitmentFixtures.commitment(
            status = CommitmentStatus.CONFIRMED,
            time = null,
            needsConfirm = false,
        )

        assertThrows(IllegalArgumentException::class.java) {
            confirmedWithoutTime.withStatus(CommitmentStatus.SCHEDULED)
        }
    }

    @Test
    fun `进入已写入日历 必须不存在待确认项`() {
        val confirmedButPending = CommitmentFixtures.commitment(
            status = CommitmentStatus.CONFIRMED,
            needsConfirm = true,
        )

        assertThrows(IllegalArgumentException::class.java) {
            confirmedButPending.withStatus(CommitmentStatus.SCHEDULED)
        }
    }

    @Test
    fun `满足条件时可以进入已写入日历`() {
        val confirmed = CommitmentFixtures.commitment(
            status = CommitmentStatus.CONFIRMED,
            needsConfirm = false,
        )

        val scheduled = confirmed.withStatus(CommitmentStatus.SCHEDULED)

        assertEquals(CommitmentStatus.SCHEDULED, scheduled.status)
        assertTrue(scheduled.isReadyForCalendar)
    }

    @Test
    fun `具备全部条件时才可就绪写日历`() {
        val ready = CommitmentFixtures.commitment(
            status = CommitmentStatus.CONFIRMED,
            needsConfirm = false,
        )
        assertTrue(ready.isReadyForCalendar)

        assertFalse(
            "未确认不得写日历",
            CommitmentFixtures.commitment(status = CommitmentStatus.PENDING_CONFIRM).isReadyForCalendar,
        )
        assertFalse(
            "仍需用户确认不得写日历",
            CommitmentFixtures.commitment(status = CommitmentStatus.CONFIRMED, needsConfirm = true).isReadyForCalendar,
        )
        assertFalse(
            "没有时间不得写日历",
            CommitmentFixtures.commitment(status = CommitmentStatus.CONFIRMED, time = null).isReadyForCalendar,
        )
        assertFalse(
            "模糊时间不得写日历",
            CommitmentFixtures.commitment(
                status = CommitmentStatus.CONFIRMED,
                time = TimeExpr.vague("尽快", CommitmentFixtures.MESSAGE_AT, "Asia/Shanghai"),
            ).isReadyForCalendar,
        )
    }
}
