package cn.edu.csu.loogic.timebench

import cn.edu.csu.loogic.core.commitment.TimeNormalizerFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * 时间解析评测入口。
 *
 * 用法：
 * ```
 * ./gradlew :tools:timebench:run --args="--corpus datasets/time/corpus.jsonl --out reports/time-bench.md"
 * ```
 *
 * 退出码：0 全部通过；1 有失败样例；2 参数错误。
 */
fun main(args: Array<String>) {
    var corpusPath: Path? = null
    var outPath: Path? = null

    var index = 0
    while (index < args.size) {
        when (val arg = args[index]) {
            "--corpus" -> corpusPath = Path.of(args.getOrNull(++index) ?: usage("--corpus 缺少路径"))
            "--out" -> outPath = Path.of(args.getOrNull(++index) ?: usage("--out 缺少路径"))
            "--help", "-h" -> {
                printUsage()
                return
            }
            else -> usage("未知参数：$arg")
        }
        index++
    }

    val corpus = corpusPath ?: usage("缺少 --corpus")
    val cases = Corpus.read(corpus)
    val report = TimeBench.evaluate(cases, TimeNormalizerFactory.create())
    val markdown = render(report)

    print(markdown)
    outPath?.let { path ->
        path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        Files.writeString(path, markdown)
        println()
        println("报告已写入 $path")
    }

    if (report.failures.isNotEmpty()) exitProcess(1)
}

private fun render(report: BenchReport): String = buildString {
    fun pct(correct: Int, total: Int): String =
        if (total == 0) "—" else String.format("%.1f%%（%d/%d）", correct * 100.0 / total, correct, total)

    appendLine("# 时间解析评测报告（合成样例）")
    appendLine()
    appendLine("> **数据性质**：本报告全部基于**合成样例**，用于验证规则在已知输入上的行为。")
    appendLine("> 真实聊天标注集目前为空，因此这里**不包含、也不代表真实用户场景的准确率**。")
    appendLine("> 单元测试通过率 ≠ 解析准确率，两者不可互相替代。")
    appendLine()

    appendLine("## 一、总体")
    appendLine()
    appendLine("| 指标 | 结果 |")
    appendLine("|---|---|")
    appendLine("| 样例数 | ${report.total} |")
    appendLine("| 完全通过 | ${report.passed} |")
    appendLine("| 状态判定（RESOLVED/VAGUE） | ${pct(report.statusCorrect, report.total)} |")
    appendLine("| 原因判定（reason） | ${pct(report.reasonCorrect, report.total)} |")
    appendLine("| 截止识别（isDeadline） | ${pct(report.deadlineCorrect, report.total)} |")
    appendLine("| 时区 | ${pct(report.tzCorrect, report.total)} |")
    appendLine("| 歧义/确认（needsConfirmation） | ${pct(report.confirmCorrect, report.total)} |")
    appendLine()

    appendLine("## 二、分维度")
    appendLine()
    appendLine("| 维度 | 结果 |")
    appendLine("|---|---|")
    appendLine("| 日期准确率 | ${pct(report.dateCorrect, report.dateTotal)} |")
    appendLine("| 时刻准确率（INSTANT/HOUR） | ${pct(report.clockCorrect, report.clockTotal)} |")
    appendLine("| 时间窗口准确率 | ${pct(report.windowCorrect, report.windowTotal)} |")
    appendLine("| DST 处理（缺口/重复+候选） | ${pct(report.dstCorrect, report.dstTotal)} |")
    appendLine("| 平均窗口重合度 | ${String.format("%.3f", report.averageWindowScore)} |")
    appendLine("| 错误解析（本不该有具体时间却给出） | ${report.fabricated} 条 |")
    appendLine()

    if (report.failures.isEmpty()) {
        appendLine("## 三、失败样例")
        appendLine()
        appendLine("无。")
    } else {
        appendLine("## 三、失败样例")
        appendLine()
        appendLine("| id | 原文 | 期望 | 实际 |")
        appendLine("|---|---|---|---|")
        report.failures.forEach { failure ->
            val expected = describeExpected(failure)
            val actual = describeActual(failure)
            appendLine("| ${failure.case.id} | ${failure.case.text} | $expected | $actual |")
        }
    }
    appendLine()

    appendLine("## 四、逐条记录（可追溯）")
    appendLine()
    appendLine("| id | 原文 | 接收时间 | 时区 | 精度 | 截止 | 确认 | 原因 | 候选 | 窗口 |")
    appendLine("|---|---|---|---|---|---|---|---|---|---|")
    report.results.forEach { result ->
        val window = listOfNotNull(result.actualStart, result.actualEnd).joinToString(" → ").ifEmpty { "—" }
        appendLine(
            "| ${result.case.id} | ${result.case.text} | ${result.case.receivedAtMillis} | " +
                "${result.case.zoneId} | ${result.actualPrecision} | ${result.actualDeadline} | " +
                "${result.actualConfirm} | ${result.actualReason ?: "—"} | " +
                "${result.actualAlternatives} | $window |",
        )
    }
}

private fun describeExpected(failure: CaseResult): String {
    val expect = failure.case.expect
    return if (expect.status == "VAGUE") {
        "VAGUE/${expect.reason}"
    } else {
        "${expect.precision}/${if (expect.deadline) "截止" else "占用"}/${expect.start}→${expect.end}"
    }
}

private fun describeActual(failure: CaseResult): String =
    "${failure.actualPrecision}/${if (failure.actualDeadline) "截止" else "占用"}/" +
        "${failure.actualStart ?: "—"}→${failure.actualEnd ?: "—"}" +
        (failure.actualReason?.let { "/$it" } ?: "")

private fun usage(message: String): Nothing {
    System.err.println(message)
    printUsage()
    exitProcess(2)
}

private fun printUsage() {
    println(
        """
        用法：
          :tools:timebench:run --args="--corpus <样例.jsonl> [--out <报告.md>]"
        """.trimIndent(),
    )
}
