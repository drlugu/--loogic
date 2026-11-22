package cn.edu.csu.loogic.eval

/**
 * 方向词汇表。
 *
 * 标准词汇（新契约、新标注、新预测一律用它）：
 * `ME` / `OTHER` / `UNKNOWN`，含义见 `core.commitment.CommitmentDirection`。
 *
 * 历史词汇（M2 契约冻结前写的标注文件）：
 * `I_PROMISED` → `ME`，`THEY_PROMISED` → `OTHER`。
 *
 * 规则：
 * - **读**的时候两套都接受，因此历史标注文件不需要改；
 * - **写**的时候只允许标准词汇（`isCanonical` 用来卡这个）；
 * - 认不出的值返回 null，比对时判为不匹配 —— 不猜、不静默归一。
 */
object DirectionVocabulary {

    const val ME: String = "ME"
    const val OTHER: String = "OTHER"
    const val UNKNOWN: String = "UNKNOWN"

    /** 历史词汇，仅用于读取兼容。 */
    val LEGACY: Set<String> = setOf("I_PROMISED", "THEY_PROMISED")

    val CANONICAL: Set<String> = setOf(ME, OTHER, UNKNOWN)

    private val ALIASES: Map<String, String> = mapOf(
        ME to ME,
        OTHER to OTHER,
        UNKNOWN to UNKNOWN,
        "I_PROMISED" to ME,
        "THEY_PROMISED" to OTHER,
    )

    /** 把任意写法（含历史词汇、大小写、首尾空格）归一为标准词汇；无法识别返回 null。 */
    fun canonical(raw: String?): String? {
        val key = raw?.trim()?.uppercase().orEmpty()
        if (key.isEmpty()) return null
        return ALIASES[key]
    }

    /** 是否是标准词汇（写新文件时必须为 true）。 */
    fun isCanonical(raw: String?): Boolean {
        val key = raw?.trim()?.uppercase().orEmpty()
        return key in CANONICAL
    }

    /** 是否是历史词汇（用于提示"该文件需要迁移"）。 */
    fun isLegacy(raw: String?): Boolean {
        val key = raw?.trim()?.uppercase().orEmpty()
        return key in LEGACY
    }
}

/** 数据集 schema 版本。写在每条记录里是可选的，缺省按历史版本读。 */
object DatasetSchema {

    /** 当前版本：方向用标准词汇，新增 schemaVersion 字段。 */
    const val CURRENT_VERSION: Int = 2

    /** 历史版本：方向用 I_PROMISED / THEY_PROMISED，没有 schemaVersion 字段。 */
    const val LEGACY_VERSION: Int = 1
}
