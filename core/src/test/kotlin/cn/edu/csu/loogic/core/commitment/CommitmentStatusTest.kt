package cn.edu.csu.loogic.core.commitment

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentStatusTest {

    @Test
    fun `转移表覆盖全部状态`() {
        assertTrue("新增状态后必须补转移表", CommitmentStatus.isTransitionTableComplete())
    }

    @Test
    fun `候选不能直接写入日历`() {
        assertFalse(CommitmentStatus.CANDIDATE.canTransitionTo(CommitmentStatus.SCHEDULED))
        assertFalse(CommitmentStatus.CANDIDATE.allowsCalendarWrite)
    }

    @Test
    fun `待确认不能直接写入日历`() {
        assertFalse(CommitmentStatus.PENDING_CONFIRM.canTransitionTo(CommitmentStatus.SCHEDULED))
        assertFalse(CommitmentStatus.PENDING_CONFIRM.allowsCalendarWrite)
    }

    @Test
    fun `待修改不能直接写入日历`() {
        assertFalse(CommitmentStatus.NEEDS_EDIT.canTransitionTo(CommitmentStatus.SCHEDULED))
        assertFalse(CommitmentStatus.NEEDS_EDIT.allowsCalendarWrite)
    }

    @Test
    fun `已确认可以写入日历`() {
        assertTrue(CommitmentStatus.CONFIRMED.canTransitionTo(CommitmentStatus.SCHEDULED))
        assertTrue(CommitmentStatus.CONFIRMED.allowsCalendarWrite)
    }

    @Test
    fun `已排期允许更新日历 因为它此前已获确认`() {
        assertTrue(CommitmentStatus.SCHEDULED.allowsCalendarWrite)
        assertTrue(CommitmentStatus.SCHEDULED.canTransitionTo(CommitmentStatus.NEEDS_EDIT))
    }

    @Test
    fun `终态没有后继状态`() {
        val terminals = CommitmentStatus.entries.filter { it.isTerminal }
        assertTrue("终态数量应为 3", terminals.size == 3)

        terminals.forEach { status ->
            assertTrue(
                "终态 $status 不应有后继",
                CommitmentStatus.allowedTransitions(status).isEmpty(),
            )
        }
    }

    @Test
    fun `冲突待处理可以回到已确认或直接排期`() {
        assertTrue(CommitmentStatus.CONFLICT_PENDING.canTransitionTo(CommitmentStatus.CONFIRMED))
        assertTrue(CommitmentStatus.CONFLICT_PENDING.canTransitionTo(CommitmentStatus.SCHEDULED))
    }

    @Test
    fun `忽略与取消都只能从有效状态进入`() {
        assertTrue(CommitmentStatus.CANDIDATE.canTransitionTo(CommitmentStatus.IGNORED))
        assertTrue(CommitmentStatus.PENDING_CONFIRM.canTransitionTo(CommitmentStatus.CANCELLED))
        assertFalse(CommitmentStatus.DONE.canTransitionTo(CommitmentStatus.CANCELLED))
    }
}
