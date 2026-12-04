package cn.edu.csu.loogic.core.commitment.extract

import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.assembly.ExtractionInput
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M2 抽取语料回归 + 指标。
 *
 * 指标口径：事项按"规范化 what"精确匹配算 P/R；方向按期望值整体比对；
 * 时间片段按文本集合比对。语料是**合成**的，只证明规则在已知输入上的行为。
 */
class ExtractionCorpusMetricsTest {

    private val zoneId = "Asia/Shanghai"
    private val baseMillis: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private data class Case(val text: String, val items: Set<String>, val direction: String, val times: Set<String>)

    private fun loadCorpus(): List<Case> {
        val file = File("../datasets/extract/corpus.tsv")
        assertTrue("找不到语料文件：${file.absolutePath}", file.exists())
        return file.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line ->
                val cols = line.split('\t')
                Case(
                    text = cols[0],
                    items = if (cols[1] == "-") emptySet() else cols[1].split('|').toSet(),
                    direction = cols[2],
                    times = if (cols[3] == "-") emptySet() else cols[3].split('|').toSet(),
                )
            }
    }

    private fun extract(text: String) = RuleBasedExtractor().extract(
        ExtractionInput(
            messageId = "corpus-${text.hashCode()}",
            text = text,
            receivedAtMillis = baseMillis,
            sender = "张三",
            conversationKey = "conv-1",
            sourcePackage = "com.tencent.mm",
            zoneId = zoneId,
        ),
    )

    @Test
    fun `抽取语料全部命中且指标为 100%`() {
        val cases = loadCorpus()
        var tp = 0
        var fp = 0
        var fn = 0
        var directionOk = 0
        val failures = mutableListOf<String>()

        cases.forEach { case ->
            val output = extract(case.text)
            val actualItems = output.items.map { it.what }.toSet()
            val actualTimes = output.timeSpans.map { it.timeText }.toSet()

            tp += (actualItems intersect case.items).size
            fp += (actualItems - case.items).size
            fn += (case.items - actualItems).size

            val directionPass = when {
                case.items.isEmpty() -> actualItems.isEmpty()
                case.direction == "OTHER" -> output.items.all { it.direction == CommitmentDirection.OTHER }
                case.direction == "ME" -> output.items.all { it.direction == CommitmentDirection.ME }
                else -> true
            }
            if (directionPass) directionOk++

            if (actualItems != case.items || actualTimes != case.times || !directionPass) {
                failures += "「${case.text}」事项期望=${case.items} 实际=${actualItems}；" +
                    "时间期望=${case.times} 实际=${actualTimes}；方向期望=${case.direction}"
            }
        }

        val precision = if (tp + fp == 0) 1.0 else tp.toDouble() / (tp + fp)
        val recall = if (tp + fn == 0) 1.0 else tp.toDouble() / (tp + fn)
        println("抽取语料：${cases.size} 条，精确率=%.3f 召回率=%.3f 方向准确=%d/%d".format(precision, recall, directionOk, cases.size))

        assertTrue("存在失败：\n" + failures.joinToString("\n"), failures.isEmpty())
        assertEquals(1.0, precision, 0.0001)
        assertEquals(1.0, recall, 0.0001)
        assertEquals(cases.size, directionOk)
    }
}
