package cn.edu.csu.loogic.core.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentValidatorTest {

    private val base = CommitmentFixtures.MESSAGE_AT

    @Test
    fun `自洽的数据没有问题`() {
        val issues = CommitmentValidator.validate(CommitmentFixtures.commitment())
        assertEquals(emptyList<CommitmentIssue>(), issues)
    }

    @Test
    fun `方向为我 但责任人不是本人 属于矛盾`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(
                direction = CommitmentDirection.ME,
                owner = Owner.Person("张三"),
            ),
        )
        assertTrue(issues.contains(CommitmentIssue.OWNER_DIRECTION_MISMATCH))
    }

    @Test
    fun `方向为对方 但责任人是我 属于矛盾`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(
                direction = CommitmentDirection.OTHER,
                owner = Owner.Self,
            ),
        )
        assertTrue(issues.contains(CommitmentIssue.OWNER_DIRECTION_MISMATCH))
    }

    @Test
    fun `方向为我 责任人为本人 是自洽的`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(
                direction = CommitmentDirection.ME,
                owner = Owner.Self,
            ),
        )
        assertEquals(emptyList<CommitmentIssue>(), issues)
    }

    @Test
    fun `责任人未知会被报出`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(
                direction = CommitmentDirection.UNKNOWN,
                owner = Owner.Unknown,
            ),
        )
        assertTrue(issues.contains(CommitmentIssue.OWNER_UNKNOWN))
        assertTrue(issues.contains(CommitmentIssue.DIRECTION_UNKNOWN))
    }

    @Test
    fun `缺少时间会被报出`() {
        val issues = CommitmentValidator.validate(CommitmentFixtures.commitment(time = null))
        assertTrue(issues.contains(CommitmentIssue.TIME_MISSING))
    }

    @Test
    fun `时间模糊会被报出`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(time = TimeExpr.vague("尽快", base, "Asia/Shanghai")),
        )
        assertTrue(issues.contains(CommitmentIssue.TIME_VAGUE))
    }

    @Test
    fun `基准时间与证据时间不一致会被报出`() {
        val wrongBase = TimeExpr.deadlineAt(
            raw = "周五前",
            baseMillis = base + CommitmentFixtures.DAY,
            atMillis = base + 4 * CommitmentFixtures.DAY,
            parseZoneId = "Asia/Shanghai",
        )
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(time = wrongBase),
        )
        assertTrue(issues.contains(CommitmentIssue.BASE_TIME_NOT_MESSAGE))
    }

    @Test
    fun `承诺时间早于消息时间会被报出`() {
        val past = TimeExpr.deadlineAt(
            raw = "周五前",
            baseMillis = base,
            atMillis = base - CommitmentFixtures.DAY,
            parseZoneId = "Asia/Shanghai",
        )
        val issues = CommitmentValidator.validate(CommitmentFixtures.commitment(time = past))
        assertTrue(issues.contains(CommitmentIssue.TIME_BEFORE_MESSAGE))
    }

    @Test
    fun `已排期却缺少时间会被报出`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(
                status = CommitmentStatus.SCHEDULED,
                time = null,
            ),
        )
        assertTrue(issues.contains(CommitmentIssue.SCHEDULED_WITHOUT_TIME))
    }

    @Test
    fun `置信度低于阈值会被报出`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(confidence = 0.5f),
        )
        assertTrue(issues.contains(CommitmentIssue.LOW_CONFIDENCE))
    }

    @Test
    fun `方向为对方 但责任人未知 属于矛盾且数据不被丢弃`() {
        val commitment = CommitmentFixtures.commitment(
            direction = CommitmentDirection.OTHER,
            owner = Owner.Unknown,
        )

        val issues = CommitmentValidator.validate(commitment)

        assertTrue(issues.contains(CommitmentIssue.OWNER_DIRECTION_MISMATCH))
        // 关键：矛盾只是被标记，原始字段原样保留
        assertEquals(Owner.Unknown, commitment.owner)
        assertEquals(CommitmentDirection.OTHER, commitment.direction)
    }

    @Test
    fun `方向未知 但责任人是我 属于矛盾`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(
                direction = CommitmentDirection.UNKNOWN,
                owner = Owner.Self,
            ),
        )
        assertTrue(issues.contains(CommitmentIssue.OWNER_DIRECTION_MISMATCH))
    }

    @Test
    fun `方向未知 且责任人未知 是自洽的`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(
                direction = CommitmentDirection.UNKNOWN,
                owner = Owner.Unknown,
            ),
        )
        assertFalse(issues.contains(CommitmentIssue.OWNER_DIRECTION_MISMATCH))
        assertTrue(issues.contains(CommitmentIssue.OWNER_UNKNOWN))
        assertTrue(issues.contains(CommitmentIssue.DIRECTION_UNKNOWN))
    }

    @Test
    fun `群体责任人不会被视为未知`() {
        val issues = CommitmentValidator.validate(
            CommitmentFixtures.commitment(
                direction = CommitmentDirection.OTHER,
                owner = Owner.Group("项目组", memberCount = 5),
            ),
        )
        assertTrue(issues.isEmpty())
    }
}
