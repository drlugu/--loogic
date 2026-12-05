package cn.edu.csu.loogic.eval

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 标注样本 + 抽取结果 → evaluator 预测 的转换规则。 */
class PredictionsTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(zone).toInstant().toEpochMilli()

    private fun at(day: Int, hour: Int): Long =
        LocalDateTime.of(2026, 11, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun commitment(direction: CommitmentDirection, time: TimeExpr?): Commitment = Commitment(
        id = "m-1",
        direction = direction,
        owner = Owner.Self,
        what = "开会",
        time = time,
        evidence = Evidence("m-1", "明天下午三点开会", base, "conv-1"),
        confidence = 0.9f,
        needsConfirm = false,
        status = CommitmentStatus.CANDIDATE,
        extractedAtMillis = base,
    )

    @Test
    fun `窗口时间转成 ISO 分钟`() {
        val label = LabeledMessage(id = "m-1", text = "明天下午三点开会")
        val commitment = commitment(
            CommitmentDirection.ME,
            TimeExpr.window("明天下午三点", base, at(21, 15), at(21, 16), TimePrecision.HOUR, zone.id),
        )

        val prediction = Predictions.from(label, commitment, zone)

        assertTrue(prediction.isCommitment)
        assertEquals("ME", prediction.direction)
        assertEquals("开会", prediction.what)
        assertEquals("明天下午三点", prediction.timeRaw)
        assertEquals("2026-11-21T15:00", prediction.timeStart)
        assertEquals("2026-11-21T16:00", prediction.timeEnd)
        assertEquals(2, prediction.schemaVersion)
        assertEquals(0.9, prediction.confidence!!, 1e-6)
    }

    @Test
    fun `截止点转成相同起止时间`() {
        val label = LabeledMessage(id = "m-1", text = "周五前交报告")
        val commitment = commitment(
            CommitmentDirection.OTHER,
            TimeExpr.deadlineAt("周五前", base, at(21, 0), zone.id),
        )

        val prediction = Predictions.from(label, commitment, zone)

        assertEquals("OTHER", prediction.direction)
        assertEquals("2026-11-21T00:00", prediction.timeStart)
        assertEquals(prediction.timeStart, prediction.timeEnd)
    }

    @Test
    fun `没有承诺时输出非承诺预测`() {
        val prediction = Predictions.from(LabeledMessage(id = "x", text = "哈哈哈"), null, zone)

        assertFalse(prediction.isCommitment)
        assertNull(prediction.direction)
        assertNull(prediction.timeStart)
        assertEquals(2, prediction.schemaVersion)
    }

    @Test
    fun `模糊时间不输出具体起止`() {
        val label = LabeledMessage(id = "m-1", text = "回头再说")
        val commitment = commitment(
            CommitmentDirection.UNKNOWN,
            TimeExpr.vague("回头再说", base, zone.id),
        )

        val prediction = Predictions.from(label, commitment, zone)

        assertTrue(prediction.isCommitment)
        assertEquals("回头再说", prediction.timeRaw)
        assertNull(prediction.timeStart)
        assertNull(prediction.timeEnd)
    }
}
