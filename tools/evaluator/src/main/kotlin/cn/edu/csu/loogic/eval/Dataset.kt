package cn.edu.csu.loogic.eval

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.Json

/**
 * JSONL 读取：一行一个对象，空行与 `#` 开头的行跳过。
 *
 * 用 JSONL 而不是 CSV：文本里常出现逗号、引号、换行，CSV 转义是标注环节最常见的翻车点。
 */
object Dataset {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun readLabels(path: Path): List<LabeledMessage> = readLines(path) { line, number ->
        runCatching { json.decodeFromString<LabeledMessage>(line) }
            .getOrElse { throw DatasetException("$path 第 $number 行不是合法的标注样本：${it.message}") }
    }

    fun readPredictions(path: Path): List<Prediction> = readLines(path) { line, number ->
        runCatching { json.decodeFromString<Prediction>(line) }
            .getOrElse { throw DatasetException("$path 第 $number 行不是合法的预测：${it.message}") }
    }

    fun writeReport(path: Path, content: String) {
        path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        Files.writeString(path, content)
    }

    private fun <T> readLines(path: Path, decode: (String, Int) -> T): List<T> {
        if (!Files.exists(path)) throw DatasetException("找不到文件：$path")
        val result = ArrayList<T>()
        Files.readAllLines(path).forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            result += decode(line, index + 1)
        }
        if (result.isEmpty()) throw DatasetException("$path 里没有任何数据行")
        return result
    }

    class DatasetException(message: String) : Exception(message)
}
