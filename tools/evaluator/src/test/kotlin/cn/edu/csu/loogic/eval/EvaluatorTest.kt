package cn.edu.csu.loogic.eval

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvaluatorTest {

    private fun label(
        id: String,
        isCommitment: Boolean,
        direction: String? = null,
        what: String? = null,
        start: String? = null,
        end: String? = null,
        source: String = "wechat",
        synthetic: Boolean = true,
    ) = LabeledMessage(
        id = id,
        text = "样本 $id",
        source = source,
        isCommitment = isCommitment,
        direction = direction,
        what = what,
        timeStart = start,
        timeEnd = end,
        synthetic = synthetic,
    )

    private fun prediction(
        id: String,
        isCommitment: Boolean,
        direction: String? = null,
        what: String? = null,
        start: String? = null,
        end: String? = null,
    ) = Prediction(
        id = id,
        isCommitment = isCommitment,
        direction = direction,
        what = what,
        timeStart = start,
        timeEnd = end,
    )

    @Test
    fun `全部预测正确时 F1 为 1`() {
        val labels = listOf(label("a", true), label("b", false))
        val predictions = listOf(prediction("a", true), prediction("b", false))

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(1.0, report.binary.f1, 0.0001)
        assertEquals(2, report.binary.total)
    }

    @Test
    fun `漏预测的正样本记为漏检`() {
        val labels = listOf(label("a", true), label("b", true))
        val predictions = listOf(prediction("a", true))

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(1, report.binary.truePositive)
        assertEquals(1, report.binary.falseNegative)
        assertEquals(0.5, report.binary.recall, 0.0001)
        assertEquals(1, report.missingPredictions)
    }

    @Test
    fun `多出来的预测记为误报`() {
        val labels = listOf(label("a", false))
        val predictions = listOf(prediction("a", false), prediction("z", true))

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(1, report.binary.falsePositive)
        assertEquals(1, report.extraPredictions)
        assertEquals(0.0, report.binary.precision, 0.0001)
    }

    @Test
    fun `把提议误判为承诺会拉低精确率`() {
        val labels = listOf(
            label("a", true, direction = "I_PROMISED", what = "给答复"),
            label("b", false),
        )
        val predictions = listOf(
            prediction("a", true, direction = "I_PROMISED", what = "给答复"),
            prediction("b", true),
        )

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(0.5, report.binary.precision, 0.0001)
        assertEquals(1.0, report.binary.recall, 0.0001)
    }

    @Test
    fun `字段级只在真正例上统计`() {
        val labels = listOf(
            label("a", true, direction = "THEY_PROMISED", what = "发报告", start = "2026-11-27T23:59"),
            label("b", false),
            label("c", true, direction = "I_PROMISED", what = "整理材料"),
        )
        val predictions = listOf(
            prediction("a", true, direction = "THEY_PROMISED", what = "发报告给你", start = "2026-11-27T23:59"),
            prediction("b", false),
            // c 漏预测，不应进入字段统计
        )

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(1, report.direction.total)
        assertEquals(1, report.direction.correct)
        assertEquals(1, report.what.correct)
        assertEquals(1, report.time.correct)
    }

    @Test
    fun `事项字段允许包含关系`() {
        val labels = listOf(label("a", true, direction = "I_PROMISED", what = "发报告"))
        val predictions = listOf(prediction("a", true, direction = "I_PROMISED", what = "发报告给你"))

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(1, report.what.correct)
    }

    @Test
    fun `方向大小写与空格不影响判定`() {
        val labels = listOf(label("a", true, direction = "I_PROMISED", what = "回邮件"))
        val predictions = listOf(prediction("a", true, direction = " i_promised ", what = "回邮件"))

        assertEquals(1, Evaluator.evaluate(labels, predictions).direction.correct)
    }

    @Test
    fun `历史标注词汇与新预测词汇可以混用`() {
        // 标注用旧词汇，预测用新词汇：应当判为一致
        val labels = listOf(label("a", true, direction = "THEY_PROMISED", what = "发报告"))
        val predictions = listOf(prediction("a", true, direction = "OTHER", what = "发报告"))

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(1, report.direction.correct)
        assertEquals(1, report.direction.total)
    }

    @Test
    fun `无法识别的方向词汇判错 而不是静默归一`() {
        val labels = listOf(label("a", true, direction = "OTHER", what = "发报告"))
        val predictions = listOf(prediction("a", true, direction = "对方", what = "发报告"))

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(0, report.direction.correct)
        assertEquals(1, report.direction.total)
    }

    @Test
    fun `时间差一天判错`() {
        val labels = listOf(label("a", true, direction = "I_PROMISED", what = "交材料", start = "2026-11-23T09:00", end = "2026-11-23T12:00"))
        val predictions = listOf(prediction("a", true, direction = "I_PROMISED", what = "交材料", start = "2026-11-24T09:00", end = "2026-11-24T12:00"))

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(1, report.time.total)
        assertEquals(0, report.time.correct)
    }

    @Test
    fun `按来源分组统计`() {
        val labels = listOf(
            label("a", true, source = "wechat"),
            label("b", false, source = "wechat"),
            label("c", true, source = "qq"),
        )
        val predictions = listOf(
            prediction("a", true),
            prediction("b", false),
            prediction("c", true),
        )

        val report = Evaluator.evaluate(labels, predictions)

        assertEquals(2, report.perSource.size)
        assertEquals(1.0, report.perSource.getValue("qq").f1, 0.0001)
        assertEquals(2, report.perSource.getValue("wechat").total)
    }

    @Test
    fun `报告包含关键指标与合计`() {
        val labels = listOf(label("a", true), label("b", false))
        val predictions = listOf(prediction("a", true), prediction("b", false))
        val markdown = Evaluator.renderMarkdown(Evaluator.evaluate(labels, predictions))

        assertTrue(markdown.contains("精确率"))
        assertTrue(markdown.contains("F1"))
        assertTrue(markdown.contains("标注 2 条"))
        assertFalse(markdown.contains("NaN"))
    }
}

class TimeMatchTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun at(hour: Int, minute: Int): Long =
        LocalDateTime.of(2026, 11, 23, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `完全相同的区间得分为 1`() {
        val a = TimeRange(at(9, 0), at(10, 0))
        assertEquals(1.0, TimeMatch.score(a, a), 0.0001)
    }

    @Test
    fun `相接不算重叠`() {
        val a = TimeRange(at(9, 0), at(10, 0))
        val b = TimeRange(at(10, 0), at(11, 0))
        assertEquals(0.0, TimeMatch.score(a, b), 0.0001)
    }

    @Test
    fun `同一小时段错开十分钟仍判命中`() {
        val a = TimeRange(at(9, 0), at(10, 0))
        val b = TimeRange(at(9, 10), at(10, 10))
        assertEquals(50.0 / 60.0, TimeMatch.score(a, b), 0.0001)
        assertTrue(TimeMatch.matches(a, b))
    }

    @Test
    fun `错开四十分钟判不中`() {
        val a = TimeRange(at(9, 0), at(10, 0))
        val b = TimeRange(at(9, 40), at(10, 40))
        assertFalse(TimeMatch.matches(a, b))
    }

    @Test
    fun `瞬时截止点落在区间内算命中`() {
        val point = TimeRange(at(15, 0), at(15, 0))
        val window = TimeRange(at(14, 0), at(16, 0))
        assertEquals(1.0, TimeMatch.score(point, window), 0.0001)
        assertTrue(TimeMatch.matches(point, window))
    }

    @Test
    fun `瞬时截止点在区间外判不中`() {
        val point = TimeRange(at(17, 0), at(17, 0))
        val window = TimeRange(at(14, 0), at(16, 0))
        assertFalse(TimeMatch.matches(point, window))
    }

    @Test
    fun `只写日期时按当天结束解析`() {
        val range = TimeMatch.parse("2026-11-27", null, zone)
        assertTrue(range != null)
        val local = java.time.Instant.ofEpochMilli(range!!.startMillis).atZone(zone)
        assertEquals(27, local.dayOfMonth)
        assertEquals(23, local.hour)
    }

    @Test
    fun `无法解析的时间返回空`() {
        assertEquals(null, TimeMatch.parse("下周三", null, zone))
    }
}
