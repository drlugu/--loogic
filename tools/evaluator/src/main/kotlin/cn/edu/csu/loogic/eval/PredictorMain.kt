package cn.edu.csu.loogic.eval

import cn.edu.csu.loogic.core.commitment.assembly.AssemblyPipeline
import cn.edu.csu.loogic.core.commitment.assembly.AssemblyRunResult
import cn.edu.csu.loogic.core.commitment.assembly.CommitmentAssembler
import cn.edu.csu.loogic.core.commitment.assembly.MessageForAssembly
import cn.edu.csu.loogic.core.commitment.assembly.ZoneResolver
import cn.edu.csu.loogic.core.commitment.extract.RuleBasedExtractor
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.json.Json

/**
 * 预测导出：对标注集里的文本跑规则抽取器，输出 evaluator 可直接对比的 `predictions-*.jsonl`。
 *
 * 用法：
 * ```
 * ./gradlew :tools:evaluator:runPredictor --args="--labels datasets/labeling/labels-v1.jsonl \
 *   --out datasets/labeling/predictions-v1.jsonl [--base-time 2026-11-20T10:00] [--zone Asia/Shanghai] [--limit 200]"
 * ```
 *
 * 基准时间：每条样本优先用标注里的 `receivedAt`；历史标注没有该字段时才需要 `--base-time`。
 * 若两者都缺，直接报错而不是用"当前时间"糊弄——否则相对时间（明天/周五）会被解析错，指标虚高。
 */
fun main(args: Array<String>) {
    val options = parseOptions(args)
    val zone = ZoneId.of(options.zone)
    val labels = Dataset.readLabels(Path.of(options.labels))
    val pipeline = AssemblyPipeline(
        zoneResolver = ZoneResolver { zone.id },
        extractor = RuleBasedExtractor(),
        assembler = CommitmentAssembler(),
    )
    val json = Json {
        encodeDefaults = true
        explicitNulls = false
    }

    val lines = ArrayList<String>(labels.size)
    var commitmentCount = 0
    labels.take(options.limit.coerceAtMost(labels.size)).forEach { label ->
        val baseMillis = resolveBaseMillis(label, options, zone)
        val message = MessageForAssembly(
            messageId = label.id,
            text = label.text,
            receivedAtMillis = baseMillis,
            sender = null,
            conversationKey = "labeling-${label.source}",
            sourcePackage = label.source,
        )
        val run = pipeline.process(message, nowMillis = baseMillis, userZoneOverride = zone.id)
        val commitment = when (run) {
            is AssemblyRunResult.Completed -> run.result.commitments.firstOrNull()
            is AssemblyRunResult.ZoneUnavailable -> null
        }
        val prediction = Predictions.from(label, commitment, zone)
        if (prediction.isCommitment) commitmentCount++
        lines += json.encodeToString(Prediction.serializer(), prediction)
    }

    val outPath = Path.of(options.out)
    outPath.toAbsolutePath().parent?.let { Files.createDirectories(it) }
    Files.writeString(outPath, lines.joinToString("\n", postfix = if (lines.isEmpty()) "" else "\n"))
    println("已导出 ${lines.size} 条预测（其中承诺 $commitmentCount 条）到 $outPath")
}

private data class Options(
    val labels: String,
    val out: String,
    val baseTime: LocalDateTime?,
    val zone: String,
    val limit: Int,
)

private fun parseOptions(args: Array<String>): Options {
    val values = mutableMapOf<String, String>()
    var index = 0
    while (index < args.size) {
        val key = args[index]
        require(key.startsWith("--")) { "未知参数：$key" }
        require(index + 1 < args.size) { "$key 缺少参数值" }
        values[key] = args[index + 1]
        index += 2
    }
    return Options(
        labels = values["--labels"] ?: error("缺少 --labels"),
        out = values["--out"] ?: error("缺少 --out"),
        baseTime = values["--base-time"]?.let { LocalDateTime.parse(it) },
        zone = values["--zone"] ?: ZoneId.systemDefault().id,
        limit = values["--limit"]?.toIntOrNull() ?: Int.MAX_VALUE,
    )
}

private fun resolveBaseMillis(label: LabeledMessage, options: Options, zone: ZoneId): Long {
    val base = label.receivedAt?.takeIf { it.isNotBlank() }?.let { LocalDateTime.parse(it) }
        ?: options.baseTime
        ?: throw IllegalArgumentException(
            "样本 ${label.id} 缺少 receivedAt，且未提供 --base-time；" +
                "相对时间（明天/周五）无法可靠解析，拒绝用当前时间兜底",
        )
    return base.atZone(zone).toInstant().toEpochMilli()
}
