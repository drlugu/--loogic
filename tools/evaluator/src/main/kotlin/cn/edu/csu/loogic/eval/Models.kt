package cn.edu.csu.loogic.eval

import kotlinx.serialization.Serializable

/**
 * 标注集里的一条样本。
 *
 * 约定见 docs/标注与评测.md。字段刻意和 M2 的抽取输出保持同名，
 * 这样"人工标注"与"模型预测"可以直接逐字段对比，不需要写转换层。
 *
 * [synthetic] 用来区分"我们编的示例"和"真实采集的样本" —— 这是数据诚实的一部分：
 * 任何报告里都要说明有多少条是真实数据。
 */
@Serializable
data class LabeledMessage(
    val id: String,
    val text: String,
    /** 来源应用包名或简称，用于分通道统计。 */
    val source: String = "unknown",
    val isCommitment: Boolean = false,
    /** I_PROMISED（我答应别人）/ THEY_PROMISED（别人答应我）。 */
    val direction: String? = null,
    /** 事项，动宾短语。 */
    val what: String? = null,
    /** 原文里的时间表达，例如"周五前"。 */
    val timeRaw: String? = null,
    /** 归一化后的开始时间，ISO 本地时间，例如 2026-11-27T23:59。 */
    val timeStart: String? = null,
    /** 归一化后的结束时间；瞬时截止点可与 start 相同。 */
    val timeEnd: String? = null,
    /**
     * 消息接收时间（ISO 本地时间，如 2026-11-20T10:00:00），相对时间解析的基准。
     * 历史标注没有该字段，预测工具会退回命令行 `--base-time`。
     */
    val receivedAt: String? = null,
    /** 标注员认为这句需要用户确认（模糊、指代不明）。 */
    val needsConfirm: Boolean = false,
    val note: String = "",
    val synthetic: Boolean = false,
    /**
     * 数据集版本。缺省为 1（历史文件，方向可能用 I_PROMISED / THEY_PROMISED）。
     * 新文件应写 2，方向使用 ME / OTHER / UNKNOWN。
     */
    val schemaVersion: Int = DatasetSchema.LEGACY_VERSION,
)

/** 抽取层的输出。字段与 [LabeledMessage] 对应的部分同名。 */
@Serializable
data class Prediction(
    val id: String,
    val isCommitment: Boolean = false,
    val direction: String? = null,
    val what: String? = null,
    val timeRaw: String? = null,
    val timeStart: String? = null,
    val timeEnd: String? = null,
    val confidence: Double? = null,
    /** 同标注：缺省 1，新预测文件应写 2 并使用标准方向词汇。 */
    val schemaVersion: Int = DatasetSchema.LEGACY_VERSION,
)
