package cn.edu.csu.loogic.core.store

import cn.edu.csu.loogic.core.model.RawMessage

/** 一次写入的结果。 */
data class InsertResult(
    val inserted: Int,
    val duplicates: Int,
) {
    val total: Int get() = inserted + duplicates
}

/**
 * 原始消息仓库的契约。
 *
 * 只做"存取"，不做判断 —— 采集规则全在 IngestPipeline 里，
 * 这样存储实现（内存 / SQLite）可以随意替换而不影响规则。
 */
interface RawMessageStore {

    /** 幂等写入：同 ID 视为重复，不报错、不覆盖已有内容。 */
    fun insert(messages: List<RawMessage>): InsertResult

    /** 按接收时间倒序取最近 [limit] 条。 */
    fun recent(limit: Int): List<RawMessage>

    /** 统计某个时间点之后的消息数。 */
    fun countSince(sinceMillis: Long): Int

    /** 删除早于 [cutoffMillis] 的消息，返回删除条数。 */
    fun purgeBefore(cutoffMillis: Long): Int

    /** 清空，返回删除条数。 */
    fun clear(): Int
}
