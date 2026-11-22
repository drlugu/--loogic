package cn.edu.csu.loogic.timebench

import cn.edu.csu.loogic.core.commitment.TimeNormalizerFactory
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 语料回归：合成语料必须与当前解析器保持一致。
 *
 * 这条测试的作用是**防止规则改动悄悄降低覆盖**：如果哪天改了规则，
 * 要么同步更新语料（可见的变更），要么这条测试会红。
 */
class CorpusRegressionTest {

    @Test
    fun `合成语料全部通过`() {
        val cases = Corpus.read(Path.of("datasets/time/corpus.jsonl"))
        val report = TimeBench.evaluate(cases, TimeNormalizerFactory.create())

        assertTrue("语料不应为空", cases.isNotEmpty())
        assertEquals(
            "失败样例：${report.failures.joinToString { it.case.id }}",
            0,
            report.failures.size,
        )
        assertEquals("错误解析必须为 0", 0, report.fabricated)
    }
}
