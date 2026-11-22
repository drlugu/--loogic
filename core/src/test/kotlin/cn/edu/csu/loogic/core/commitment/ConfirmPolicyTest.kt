package cn.edu.csu.loogic.core.commitment

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmPolicyTest {

    private val base = CommitmentFixtures.MESSAGE_AT

    @Test
    fun `完整且高置信的数据不需要确认`() {
        assertFalse(ConfirmPolicy.requiresConfirm(CommitmentFixtures.commitment()))
    }

    @Test
    fun `低置信度要求确认`() {
        assertTrue(ConfirmPolicy.requiresConfirm(CommitmentFixtures.commitment(confidence = 0.6f)))
    }

    @Test
    fun `缺少时间要求确认`() {
        assertTrue(ConfirmPolicy.requiresConfirm(CommitmentFixtures.commitment(time = null)))
    }

    @Test
    fun `模糊时间要求确认`() {
        assertTrue(
            ConfirmPolicy.requiresConfirm(
                CommitmentFixtures.commitment(time = TimeExpr.vague("尽快", base, "Asia/Shanghai")),
            ),
        )
    }

    @Test
    fun `责任人未知要求确认`() {
        assertTrue(
            ConfirmPolicy.requiresConfirm(
                CommitmentFixtures.commitment(
                    direction = CommitmentDirection.UNKNOWN,
                    owner = Owner.Unknown,
                ),
            ),
        )
    }

    @Test
    fun `方向未知要求确认`() {
        assertTrue(
            ConfirmPolicy.requiresConfirm(
                CommitmentFixtures.commitment(
                    direction = CommitmentDirection.UNKNOWN,
                    owner = Owner.Person("张三"),
                ),
            ),
        )
    }

    @Test
    fun `高置信度不等于已确认 状态仍决定能否写日历`() {
        val veryConfidentButUnconfirmed = CommitmentFixtures.commitment(
            confidence = 1.0f,
            needsConfirm = false,
            status = CommitmentStatus.CANDIDATE,
        )

        assertFalse(ConfirmPolicy.requiresConfirm(veryConfidentButUnconfirmed))
        assertFalse(veryConfidentButUnconfirmed.isReadyForCalendar)
    }

    @Test
    fun `结构矛盾时建议标记需要确认`() {
        val inconsistent = CommitmentFixtures.commitment(
            direction = CommitmentDirection.ME,
            owner = Owner.Person("张三"),
            confidence = 0.99f,
            needsConfirm = false,
        )

        assertFalse(ConfirmPolicy.requiresConfirm(inconsistent))
        assertTrue(ConfirmPolicy.suggestNeedsConfirm(inconsistent))
    }
}
