package cn.edu.csu.loogic.core.commitment.assembly

import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.ParseReason
import cn.edu.csu.loogic.core.commitment.TimeExpr

/**
 * 装配层的数据契约（T3-P1）。
 *
 * 分层：M1 的 `RawMessage` 由 app 适配层转换成 [MessageForAssembly]，
 * core 不依赖 `ingest`，也不读系统时区 —— 时区由调用方解析后注入。
 */

/** 适配层交给装配链的消息（M1 → core 的边界对象）。 */
data class MessageForAssembly(
    val messageId: String,
    val text: String,
    val receivedAtMillis: Long,
    val sender: String? = null,
    val conversationKey: String? = null,
    val sourcePackage: String? = null,
)

/** 时区解析完成后的抽取输入。 */
data class ExtractionInput(
    val messageId: String,
    val text: String,
    val receivedAtMillis: Long,
    val sender: String?,
    val conversationKey: String?,
    val sourcePackage: String?,
    val zoneId: String,
)

/**
 * 抽取器产出的事项草案。
 *
 * [itemSpan] 是事项在原文中的位置，用于判断"同一事项被抽了多次"与"时间是否跨分句"；
 * [timeSpan] 是该事项**声称**的时间片段位置。抽取器只负责识别，不负责解析。
 */
data class ExtractionDraft(
    val direction: CommitmentDirection,
    val owner: Owner,
    val what: String,
    val quote: String,
    val confidence: Float,
    val timeText: String? = null,
    val timeSpan: TextSpan? = null,
    val itemSpan: TextSpan? = null,
    val condition: String? = null,
    val place: String? = null,
)

/**
 * 抽取器产出的事项。
 *
 * `itemSpan` 是事项在原文中的位置（UTF-16 半开区间），用于**定位**与分组；
 * 它不是身份字段，身份仍按 Identity 元组计算。
 */
data class ItemDraft(
    val what: String,
    val quote: String,
    val itemSpan: TextSpan? = null,
    val confidence: Float,
    val direction: CommitmentDirection = CommitmentDirection.ME,
    val owner: Owner = Owner.Self,
    val condition: String? = null,
    val place: String? = null,
)

/** 抽取器产出的时间片段：只标出"这里有个时间"，不知道它属于谁。 */
data class TimeSpanDraft(
    val timeText: String,
    val quote: String,
    val timeSpan: TextSpan,
    val confidence: Float = 1f,
)

/**
 * 抽取结果：事项与时间片段**分开**给出，由装配器建立关系。
 *
 * 这是 T3-P2 的正式接口方向 —— 抽取器不预先判断时间归属，
 * 否则装配器只能"检查抽取器的结论"，无法真正完成绑定。
 */
data class ExtractionOutput(
    val items: List<ItemDraft> = emptyList(),
    val timeSpans: List<TimeSpanDraft> = emptyList(),
)

/** 阻断性问题：必须让用户处理，不能静默降级成"正常结果"。 */enum class AssemblyIssueCode {
    /** 无法确定时间属于哪个事项。 */
    AMBIGUOUS_BINDING,

    /** 有可识别的时间片段，但没有可绑定的事项。 */
    UNBOUND_TIME_SPAN,

    /** 抽取结果违反契约（位置越界、片段与原文不一致、证据不可回链等）。 */
    INVALID_EXTRACTION,

    /** 身份冲突：哈希相同但完整身份元组不同。 */
    IDENTITY_COLLISION,

    /** 定位不可靠：引文在原文中出现多次，无法确定事项位置。 */
    UNRELIABLE_LOCATION,
}

/** 信息性事件：正常处理结果，不得当作错误上报。 */
enum class AssemblyNoticeCode {
    /** 重复装配，返回首次结果。 */
    DUPLICATE_IGNORED,

    /** 身份判定范围受限（会话标识缺失或不可靠）。 */
    WEAK_IDENTITY,

    /** 按显式指代词（同上/也是/同样）继承了上一分句的时间。 */
    INHERITED_TIME,
}

data class AssemblyIssue(
    val code: AssemblyIssueCode,
    val messageId: String,
    val span: TextSpan? = null,
    val detail: String? = null,
)

data class AssemblyNotice(
    val code: AssemblyNoticeCode,
    val messageId: String,
    val detail: String? = null,
)

/**
 * 时间解析的旁挂细节。
 *
 * `TimeExpr`（冻结契约）只承载时间窗口，不承载 `reason` 与 `alternatives`；
 * 为保证"不确定性不消失"，装配结果用本结构保留它们，键为承诺 ID。
 */
data class TimeDetail(
    val reason: ParseReason?,
    val alternatives: List<TimeExpr> = emptyList(),
)

/** 一次装配的结果。`commitments` 的状态恒为 CANDIDATE。 */
data class AssemblyResult(
    val commitments: List<Commitment> = emptyList(),
    val issues: List<AssemblyIssue> = emptyList(),
    val notices: List<AssemblyNotice> = emptyList(),
    val unboundSpans: List<TextSpan> = emptyList(),
    /** 承诺 ID → 解析细节（原因与候选时间）。 */
    val timeDetails: Map<String, TimeDetail> = emptyMap(),
)

/** 时区失败原因（已裁定的三个取值）。 */
enum class ZoneFailureReason {
    /** 用户设置了时区，但值无效。**不得**静默回退设备时区。 */
    USER_OVERRIDE_INVALID,

    /** 没有用户覆盖，平台无法提供设备时区。 */
    DEVICE_ZONE_UNAVAILABLE,

    /** 没有用户覆盖，平台提供的时区 ID 无效。 */
    DEVICE_ZONE_INVALID,
}

/** 装配前的准备结果：时区失败发生在解析之前，不产生承诺。 */
sealed interface AssemblyPreparationResult {
    data class Ready(val input: ExtractionInput) : AssemblyPreparationResult
    data class ZoneUnavailable(val reason: ZoneFailureReason) : AssemblyPreparationResult
}

/** 抽取器接口：只识别，不判断时间归属。 */
fun interface BindingExtractor {
    fun extract(input: ExtractionInput): ExtractionOutput
}
