package cn.edu.csu.loogic.timebench

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 时间解析评测样例。
 *
 * **全部是合成样例**：用来证明规则在已知输入上的行为，不能代表真实用户数据。
 * 真实标注集目前为空，因此本工具只报"合成样例通过率"，不报真实准确率。
 */
@Serializable
data class TimeCase(
    val id: String,
    val text: String,
    val receivedAtMillis: Long,
    val zoneId: String,
    val expect: Expect,
)

@Serializable
data class Expect(
    /** RESOLVED 或 VAGUE。 */
    val status: String,
    /** 期望精度名（RESOLVED 时必填）。 */
    val precision: String? = null,
    val deadline: Boolean = false,
    /** 期望窗口起点（本地 ISO，例如 2026-11-21T15:00）。 */
    val start: String? = null,
    /** 期望窗口终点（本地 ISO）。INSTANT 时与 start 相同。 */
    val end: String? = null,
    val confirm: Boolean = false,
    /** 期望原因名（VAGUE 或歧义时必填）。 */
    val reason: String? = null,
    /** 期望候选数量（DST 重复时刻为 1）。 */
    val alternatives: Int = 0,
)

object Corpus {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun read(path: Path): List<TimeCase> {
        if (!Files.exists(path)) error("找不到语料文件：$path")
        return Files.readAllLines(path)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapIndexed { index, line ->
                runCatching { json.decodeFromString<TimeCase>(line) }
                    .getOrElse { error("$path 第 ${index + 1} 行不是合法样例：${it.message}") }
            }
    }
}
