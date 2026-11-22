package cn.edu.csu.loogic.eval

import java.time.ZoneId

/** 二分类混淆矩阵。 */
data class BinaryCounts(
    val truePositive: Int = 0,
    val falsePositive: Int = 0,
    val falseNegative: Int = 0,
    val trueNegative: Int = 0,
) {
    val total: Int get() = truePositive + falsePositive + falseNegative + trueNegative

    val precision: Double
        get() = if (truePositive + falsePositive == 0) 0.0 else truePositive.toDouble() / (truePositive + falsePositive)

    val recall: Double
        get() = if (truePositive + falseNegative == 0) 0.0 else truePositive.toDouble() / (truePositive + falseNegative)

    val f1: Double
        get() {
            val p = precision
            val r = recall
            return if (p + r == 0.0) 0.0 else 2 * p * r / (p + r)
        }

    val accuracy: Double
        get() = if (total == 0) 0.0 else (truePositive + trueNegative).toDouble() / total

    operator fun plus(other: BinaryCounts): BinaryCounts = BinaryCounts(
        truePositive = truePositive + other.truePositive,
        falsePositive = falsePositive + other.falsePositive,
        falseNegative = falseNegative + other.falseNegative,
        trueNegative = trueNegative + other.trueNegative,
    )
}

/** 单个字段的命中率。 */
data class FieldScore(val correct: Int = 0, val total: Int = 0) {
    val accuracy: Double get() = if (total == 0) 0.0 else correct.toDouble() / total
}

/** 一次评测的完整结果。 */
data class EvaluationReport(
    val binary: BinaryCounts,
    val direction: FieldScore,
    val what: FieldScore,
    val time: FieldScore,
    val labeledCount: Int,
    val predictedCount: Int,
    val missingPredictions: Int,
    val extraPredictions: Int,
    val syntheticCount: Int,
    val perSource: Map<String, BinaryCounts>,
)

/**
 * 评测逻辑。
 *
 * 判定口径：
 * - 以**标注集**为准做混淆矩阵：标注里没有、预测里多出来的，一律记 FP；
 *   标注里有、预测缺的，按"预测为非承诺"处理（正样本记 FN，负样本记 TN）。
 * - 字段级准确率只在**真正例**上统计，因为负样本没有字段可比。
 * - 时间用 IoU ≥ 0.5 判对，见 [TimeMatch]。
 */
object Evaluator {

    fun evaluate(
        labels: List<LabeledMessage>,
        predictions: List<Prediction>,
        minTimeOverlap: Double = TimeMatch.DEFAULT_MIN_OVERLAP,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): EvaluationReport {
        val predictionById = predictions.associateBy { it.id }
        val labelIds = labels.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }.toSet()

        var binary = BinaryCounts()
        var direction = FieldScore()
        var what = FieldScore()
        var time = FieldScore()
        val perSource = LinkedHashMap<String, BinaryCounts>()

        for (label in labels) {
            val prediction = predictionById[label.id]
            val counts = when {
                label.isCommitment && prediction?.isCommitment == true ->
                    BinaryCounts(truePositive = 1)
                !label.isCommitment && prediction?.isCommitment == true ->
                    BinaryCounts(falsePositive = 1)
                label.isCommitment && prediction?.isCommitment != true ->
                    BinaryCounts(falseNegative = 1)
                else ->
                    BinaryCounts(trueNegative = 1)
            }
            binary += counts
            perSource[label.source] = (perSource[label.source] ?: BinaryCounts()) + counts

            if (label.isCommitment && prediction?.isCommitment == true) {
                direction = direction.accumulate(compareDirection(label, prediction))
                what = what.accumulate(compareWhat(label, prediction))
                time = time.accumulate(compareTime(label, prediction, minTimeOverlap, zoneId))
            }
        }

        val extraPredictions = predictions.filter { it.id !in labelIds }
        // 标注集里没有、但被预测为正样本的，属于凭空多出来的承诺，计入误报
        binary += BinaryCounts(falsePositive = extraPredictions.count { it.isCommitment })

        return EvaluationReport(
            binary = binary,
            direction = direction,
            what = what,
            time = time,
            labeledCount = labels.size,
            predictedCount = predictions.size,
            missingPredictions = labels.count { it.id !in predictionById.keys },
            extraPredictions = extraPredictions.size,
            syntheticCount = labels.count { it.synthetic },
            perSource = perSource,
        )
    }

    fun renderMarkdown(report: EvaluationReport): String = buildString {
        val b = report.binary
        appendLine("# 抽取评测报告")
        appendLine()
        appendLine("样本：标注 ${report.labeledCount} 条（其中合成样例 ${report.syntheticCount} 条），预测 ${report.predictedCount} 条")
        if (report.missingPredictions > 0 || report.extraPredictions > 0) {
            appendLine("对齐：缺预测 ${report.missingPredictions} 条，多出预测 ${report.extraPredictions} 条")
        }
        appendLine()
        appendLine("## 一、是不是承诺（二分类）")
        appendLine()
        appendLine("| 指标 | 数值 |")
        appendLine("|---|---|")
        appendLine("| 精确率 Precision | ${b.precision.percent()} |")
        appendLine("| 召回率 Recall | ${b.recall.percent()} |")
        appendLine("| F1 | ${b.f1.percent()} |")
        appendLine("| 准确率 Accuracy | ${b.accuracy.percent()} |")
        appendLine("| TP / FP / FN / TN | ${b.truePositive} / ${b.falsePositive} / ${b.falseNegative} / ${b.trueNegative} |")
        appendLine()
        appendLine("## 二、字段级（仅真正例）")
        appendLine()
        appendLine("| 字段 | 命中 | 统计 | 准确率 |")
        appendLine("|---|---|---|---|")
        appendLine("| 方向（谁答应谁） | ${report.direction.correct} | ${report.direction.total} | ${report.direction.accuracy.percent()} |")
        appendLine("| 事项 | ${report.what.correct} | ${report.what.total} | ${report.what.accuracy.percent()} |")
        appendLine("| 时间（重叠≥阈值） | ${report.time.correct} | ${report.time.total} | ${report.time.accuracy.percent()} |")
        appendLine()

        if (report.perSource.size > 1) {
            appendLine("## 三、按来源")
            appendLine()
            appendLine("| 来源 | 样本 | P | R | F1 |")
            appendLine("|---|---|---|---|---|")
            report.perSource.entries
                .sortedByDescending { it.value.total }
                .forEach { (source, counts) ->
                    appendLine("| $source | ${counts.total} | ${counts.precision.percent()} | ${counts.recall.percent()} | ${counts.f1.percent()} |")
                }
            appendLine()
        }

        appendLine("> 说明：本报告由 `tools/evaluator` 生成，口径见 docs/标注与评测.md。")
    }

    /**
     * 方向比对：先归一为标准词汇再比。
     * 老标注（I_PROMISED/THEY_PROMISED）与新预测（ME/OTHER）可以混用；
     * 认不出的写法一律判错，不做模糊匹配。
     */
    private fun compareDirection(label: LabeledMessage, prediction: Prediction): Boolean {
        val expected = DirectionVocabulary.canonical(label.direction) ?: return false
        val actual = DirectionVocabulary.canonical(prediction.direction) ?: return false
        return expected == actual
    }

    private fun compareWhat(label: LabeledMessage, prediction: Prediction): Boolean {
        val expected = label.what?.trim()?.replace(" ", "") ?: return false
        val actual = prediction.what?.trim()?.replace(" ", "") ?: return false
        if (expected.isEmpty() || actual.isEmpty()) return false
        if (expected == actual) return true
        // 允许包含关系：标注"发报告"，预测"把报告发给你"，视为命中
        return expected.contains(actual) || actual.contains(expected)
    }

    private fun compareTime(
        label: LabeledMessage,
        prediction: Prediction,
        minTimeOverlap: Double,
        zoneId: ZoneId,
    ): Boolean {
        if (label.timeStart == null && label.timeEnd == null) return false
        val expected = TimeMatch.parse(label.timeStart, label.timeEnd, zoneId)
        val actual = TimeMatch.parse(prediction.timeStart, prediction.timeEnd, zoneId)
        return TimeMatch.matches(expected, actual, minTimeOverlap)
    }

    private fun FieldScore.accumulate(correct: Boolean): FieldScore =
        FieldScore(correct = this.correct + if (correct) 1 else 0, total = this.total + 1)

    private fun Double.percent(): String = String.format("%.1f%%", this * 100)
}
