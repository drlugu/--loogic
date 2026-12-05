package cn.edu.csu.loogic.eval

import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.TimePrecision
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 标注样本 + 规则抽取结果 → evaluator 可读的预测（纯函数，便于单测）。
 *
 * 时间格式与标注约定一致：ISO 本地时间、精确到分钟，例如 `2026-11-21T15:00`。
 * 模糊时间（VAGUE）只保留 `timeRaw`，不生成具体起止，避免把"回头再说"伪造成时刻。
 */
object Predictions {

    private val formatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    fun from(label: LabeledMessage, commitment: Commitment?, zone: ZoneId): Prediction {
        if (commitment == null) {
            return Prediction(id = label.id, isCommitment = false, schemaVersion = DatasetSchema.CURRENT_VERSION)
        }

        val time = commitment.time
        val vague = time == null || time.precision == TimePrecision.VAGUE
        return Prediction(
            id = label.id,
            isCommitment = true,
            direction = commitment.direction.name,
            what = commitment.what,
            timeRaw = time?.raw,
            timeStart = if (vague) null else time?.startMillis?.let { format(it, zone) },
            timeEnd = if (vague) null else time?.endMillis?.let { format(it, zone) },
            confidence = commitment.confidence.toDouble(),
            schemaVersion = DatasetSchema.CURRENT_VERSION,
        )
    }

    private fun format(millis: Long, zone: ZoneId): String =
        formatter.format(Instant.ofEpochMilli(millis).atZone(zone))
}
