package cn.edu.csu.loogic.eval

import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * 命令行入口。
 *
 * 用法：
 * ```
 * ./gradlew :tools:evaluator:run --args="--labels datasets/labeling/sample-labels.jsonl \
 *     --predictions datasets/labeling/sample-predictions.jsonl"
 * ```
 *
 * 退出码：0 通过；1 未达阈值（可用于 CI 卡住指标回退）；2 参数错误；3 数据错误。
 */
fun main(args: Array<String>) {
    val options = runCatching { CliOptions.parse(args) }.getOrElse {
        System.err.println("参数错误：${it.message}")
        printUsage()
        exitProcess(2)
    }

    if (options.help) {
        printUsage()
        return
    }

    val report = try {
        val labels = Dataset.readLabels(options.labels)
        val predictions = Dataset.readPredictions(options.predictions)
        Evaluator.evaluate(labels, predictions, options.minTimeOverlap)
    } catch (e: Dataset.DatasetException) {
        System.err.println("数据错误：${e.message}")
        exitProcess(3)
    }

    val markdown = Evaluator.renderMarkdown(report)
    print(markdown)

    options.out?.let { path ->
        Dataset.writeReport(path, markdown)
        println()
        println("报告已写入 $path")
    }

    val failures = buildList {
        if (report.binary.f1 < options.minF1) add("F1 ${report.binary.f1.percent()} < 阈值 ${options.minF1.percent()}")
        if (report.binary.recall < options.minRecall) add("Recall ${report.binary.recall.percent()} < 阈值 ${options.minRecall.percent()}")
        if (report.binary.precision < options.minPrecision) add("Precision ${report.binary.precision.percent()} < 阈值 ${options.minPrecision.percent()}")
    }

    if (failures.isNotEmpty()) {
        System.err.println()
        System.err.println("未达阈值：")
        failures.forEach { System.err.println(" - $it") }
        exitProcess(1)
    }
}

private data class CliOptions(
    val labels: Path,
    val predictions: Path,
    val out: Path? = null,
    val minF1: Double = 0.0,
    val minRecall: Double = 0.0,
    val minPrecision: Double = 0.0,
    val minTimeOverlap: Double = TimeMatch.DEFAULT_MIN_OVERLAP,
    val help: Boolean = false,
) {
    companion object {
        fun parse(args: Array<String>): CliOptions {
            var labels: Path? = null
            var predictions: Path? = null
            var out: Path? = null
            var minF1 = 0.0
            var minRecall = 0.0
            var minPrecision = 0.0
            var minTimeOverlap = TimeMatch.DEFAULT_MIN_OVERLAP
            var help = false

            var index = 0
            while (index < args.size) {
                when (val arg = args[index]) {
                    "--help", "-h" -> help = true
                    "--labels" -> labels = Path.of(requireValue(args, ++index, arg))
                    "--predictions" -> predictions = Path.of(requireValue(args, ++index, arg))
                    "--out" -> out = Path.of(requireValue(args, ++index, arg))
                    "--min-f1" -> minF1 = requireRatio(args, ++index, arg)
                    "--min-recall" -> minRecall = requireRatio(args, ++index, arg)
                    "--min-precision" -> minPrecision = requireRatio(args, ++index, arg)
                    "--min-time-overlap" -> minTimeOverlap = requireRatio(args, ++index, arg)
                    else -> throw IllegalArgumentException("未知参数：$arg")
                }
                index++
            }

            if (help) {
                return CliOptions(labels = Path.of("."), predictions = Path.of("."), help = true)
            }

            return CliOptions(
                labels = labels ?: throw IllegalArgumentException("缺少 --labels"),
                predictions = predictions ?: throw IllegalArgumentException("缺少 --predictions"),
                out = out,
                minF1 = minF1,
                minRecall = minRecall,
                minPrecision = minPrecision,
                minTimeOverlap = minTimeOverlap,
            )
        }

        private fun requireValue(args: Array<String>, index: Int, flag: String): String =
            args.getOrNull(index) ?: throw IllegalArgumentException("$flag 缺少取值")

        private fun requireRatio(args: Array<String>, index: Int, flag: String): Double {
            val raw = requireValue(args, index, flag)
            val value = raw.toDoubleOrNull() ?: throw IllegalArgumentException("$flag 需要 0..1 的小数：$raw")
            require(value in 0.0..1.0) { "$flag 必须在 0..1 之间：$value" }
            return value
        }
    }
}

private fun printUsage() {
    println(
        """
        用法：
          :tools:evaluator:run --args="--labels <标注.jsonl> --predictions <预测.jsonl> [选项]"

        选项：
          --out <路径>            把 Markdown 报告写入文件
          --min-f1 <0..1>         低于该 F1 时以退出码 1 结束（CI 用）
          --min-recall <0..1>     召回率阈值
          --min-precision <0..1>  精确率阈值
          --min-time-overlap <0..1> 时间判对的重叠阈值，默认 0.5
          --help                  显示本说明
        """.trimIndent(),
    )
}

private fun Double.percent(): String = String.format("%.1f%%", this * 100)
