package cn.edu.csu.loogic.core.commitment

import java.time.ZoneId

/**
 * 时间表达的结构化结果。
 *
 * ## 一、两种形状，一条边界规则
 *
 * - **点**（`start == end`）：一个具体时刻。
 * - **窗口**（`start < end`）：`[start, end)` **左闭右开**，结束瞬间不算占用。
 *
 * 全模型只有这两种形状；M3 的 `TimeBlock` 用同一套语义，因此映射不做任何加减。
 *
 * ## 二、截止（`isDeadline`）与形状是正交的两个维度
 *
 * | `isDeadline` | 精度 | 业务含义 | 形状 | 是否占用时间 |
 * |---|---|---|---|---|
 * | `false` | `INSTANT` | 固定时刻的日程（"周五 15 点见"） | 点 | 占用（零时长点） |
 * | `false` | `HOUR`/`HALF_DAY`/`DAY`/`RANGE` | 一段时间内要做的事 | 窗口 | 占用 |
 * | `true` | `INSTANT` | **精确截止时刻**（"周五前交"→ 周六 00:00） | 点 | 不占用 |
 * | `true` | `RANGE` | **截止窗口**（"这周内必须交"） | 窗口 | **不占用** |
 * | `false` | `VAGUE` | 解析不出时间 | 空 | 不占用 |
 *
 * 关键约定：**截止不是占用**。截止窗口表示"这段时间里完成即可"，不是"这段时间被占住了"；
 * 因此 `CommitmentScheduleMapper` 不会把它映射成会议占用块（见 ADR 0004 第 7 节）。
 *
 * ## 三、为什么不再出现 23:59:59.999
 *
 * 早期用"当天最后一毫秒"表示截止，有两个问题：一是它与"窗口右开"混用会差一天；
 * 二是需要人为构造魔法毫秒。现在统一为：
 *
 * - "周五前交" = 截止时刻取**周六 00:00**（不晚于周六开始），语义等价且无需魔法值；
 * - "这个周末" = 窗口 `[周六 00:00, 周一 00:00)`，右开。
 *
 * ## 四、时区
 *
 * [parseZoneId] 记录**解析时使用的设备时区**（IANA ID）。已解析出的绝对毫秒不会因设备时区变化而改变；
 * 记录它的目的是可审计、可复现，以及在重新解析时能发现"当时用的不是当前时区"。
 * 发送者时区**不做推测**，一律按接收方本地时区解析。
 */
data class TimeExpr(
    /** 原文里的时间表达，例如"下周三下午三点"。**必须原样保留**，供用户核对。 */
    val raw: String,
    /** 解析基准：原始消息的接收时间（`RawMessage.receivedAtMillis`）。 */
    val baseMillis: Long,
    /** 解析时使用的设备时区（IANA ID，例如 `Asia/Shanghai`）。 */
    val parseZoneId: String,
    /** 基准来源。正常抽取只允许 [TimeBaseSource.MESSAGE_RECEIVED]。 */
    val baseSource: TimeBaseSource = TimeBaseSource.MESSAGE_RECEIVED,
    /** 解析精度。 */
    val precision: TimePrecision,
    /** 开始时间（毫秒）；点为 `start == end`。模糊表达必须为 null。 */
    val startMillis: Long? = null,
    /** 结束时间（毫秒），**右开边界**。模糊表达必须为 null。 */
    val endMillis: Long? = null,
    /** 是否是截止型表达（截止时点或截止窗口）。 */
    val isDeadline: Boolean = false,
) {
    init {
        require(raw.isNotBlank()) { "必须保留原始时间表达（raw 不能为空）" }
        require(baseMillis > 0L) { "时间基准必须是有效的消息时间戳" }
        require(parseZoneId.isNotBlank()) { "必须记录解析时区（parseZoneId）" }
        require(parseZoneId in ZoneId.getAvailableZoneIds()) {
            "parseZoneId 必须是 IANA 时区 ID（如 Asia/Shanghai），收到：$parseZoneId"
        }

        val start = startMillis
        val end = endMillis

        if (precision == TimePrecision.VAGUE) {
            require(start == null && end == null) {
                "模糊时间不得生成具体日期：precision=VAGUE 时 start/end 必须为空"
            }
            require(!isDeadline) {
                "模糊时间不能声称是截止：没有可靠时刻就不该给出截止判断"
            }
        } else {
            require(start != null && end != null) {
                "非模糊时间必须给出完整区间：precision=$precision 的 start/end 不能为空"
            }
            require(start <= end) { "结束时间不能早于开始时间：$start > $end" }

            if (isDeadline) {
                require(precision == TimePrecision.INSTANT || precision == TimePrecision.RANGE) {
                    "截止只允许 INSTANT（精确时刻）或 RANGE（截止窗口），收到：$precision"
                }
                if (precision == TimePrecision.INSTANT) {
                    require(start == end) { "精确截止必须是单点时点（start == end）" }
                }
            }

            if (precision == TimePrecision.RANGE) {
                require(start < end) { "RANGE 必须跨出长度（start < end）" }
            }
        }
    }

    /** 是否已经落到具体时间点/区间。 */
    val hasResolvedWindow: Boolean get() = startMillis != null && endMillis != null

    /** 是否是单一时点。 */
    val isPoint: Boolean
        get() {
            val start = startMillis ?: return false
            return start == endMillis
        }

    /** 需要用户补充时间。 */
    val needsUserInput: Boolean get() = precision == TimePrecision.VAGUE

    /** 区间长度；模糊时间为 null，点为 0。 */
    val durationMillis: Long?
        get() {
            val start = startMillis ?: return null
            val end = endMillis ?: return null
            return end - start
        }

    /** 截止时刻：截止型的"到点时间"；精确截止为自身，截止窗口为窗口右边界。非截止为 null。 */
    val deadlineMillis: Long?
        get() = if (isDeadline) endMillis else null

    /**
     * 是否占用时间（用于决定能否映射成会议类占用块）。
     *
     * 截止（无论点还是窗口）都**不占用**时间：它只约束"何时之前完成"。
     */
    val occupiesTime: Boolean get() = !isDeadline && hasResolvedWindow

    companion object {

        /** 解析不出具体时间，只保留原文。 */
        fun vague(
            raw: String,
            baseMillis: Long,
            parseZoneId: String,
            baseSource: TimeBaseSource = TimeBaseSource.MESSAGE_RECEIVED,
        ): TimeExpr = TimeExpr(
            raw = raw,
            baseMillis = baseMillis,
            parseZoneId = parseZoneId,
            baseSource = baseSource,
            precision = TimePrecision.VAGUE,
        )

        /** 固定时刻（非截止），例如"周五 15 点见面"。 */
        fun instant(
            raw: String,
            baseMillis: Long,
            atMillis: Long,
            parseZoneId: String,
            baseSource: TimeBaseSource = TimeBaseSource.MESSAGE_RECEIVED,
        ): TimeExpr = TimeExpr(
            raw = raw,
            baseMillis = baseMillis,
            parseZoneId = parseZoneId,
            baseSource = baseSource,
            precision = TimePrecision.INSTANT,
            startMillis = atMillis,
            endMillis = atMillis,
            isDeadline = false,
        )

        /**
         * 精确截止时刻，例如"周五前交报告"→ 传**周六 00:00**。
         *
         * 传"不晚于这一刻"的边界值，不要传 23:59:59.999。
         */
        fun deadlineAt(
            raw: String,
            baseMillis: Long,
            atMillis: Long,
            parseZoneId: String,
            baseSource: TimeBaseSource = TimeBaseSource.MESSAGE_RECEIVED,
        ): TimeExpr = TimeExpr(
            raw = raw,
            baseMillis = baseMillis,
            parseZoneId = parseZoneId,
            baseSource = baseSource,
            precision = TimePrecision.INSTANT,
            startMillis = atMillis,
            endMillis = atMillis,
            isDeadline = true,
        )

        /** 普通窗口（非截止），左闭右开。 */
        fun window(
            raw: String,
            baseMillis: Long,
            startMillis: Long,
            endMillis: Long,
            precision: TimePrecision = TimePrecision.HOUR,
            parseZoneId: String,
            baseSource: TimeBaseSource = TimeBaseSource.MESSAGE_RECEIVED,
        ): TimeExpr = TimeExpr(
            raw = raw,
            baseMillis = baseMillis,
            parseZoneId = parseZoneId,
            baseSource = baseSource,
            precision = precision,
            startMillis = startMillis,
            endMillis = endMillis,
            isDeadline = false,
        )

        /**
         * 截止窗口，例如"这周内必须交"：`[开始, 结束)`，截止时刻取右边界。
         * **不占用时间**，不会映射成会议占用块。
         */
        fun deadlineWindow(
            raw: String,
            baseMillis: Long,
            startMillis: Long,
            endMillis: Long,
            parseZoneId: String,
            baseSource: TimeBaseSource = TimeBaseSource.MESSAGE_RECEIVED,
        ): TimeExpr = TimeExpr(
            raw = raw,
            baseMillis = baseMillis,
            parseZoneId = parseZoneId,
            baseSource = baseSource,
            precision = TimePrecision.RANGE,
            startMillis = startMillis,
            endMillis = endMillis,
            isDeadline = true,
        )

        /**
         * 整天窗口：`[dayStart, dayStart + 24h)`，用于"周五交报告""周五当天完成"这类整天可安排的表达。
         */
        fun dayWindow(
            raw: String,
            baseMillis: Long,
            dayStartMillis: Long,
            parseZoneId: String,
            baseSource: TimeBaseSource = TimeBaseSource.MESSAGE_RECEIVED,
        ): TimeExpr = window(
            raw = raw,
            baseMillis = baseMillis,
            startMillis = dayStartMillis,
            endMillis = dayStartMillis + DAY_MILLIS,
            precision = TimePrecision.DAY,
            parseZoneId = parseZoneId,
            baseSource = baseSource,
        )

        private const val DAY_MILLIS: Long = 86_400_000L
    }
}

/** 时间解析的精度。 */
enum class TimePrecision(val label: String) {
    /** 精确到时刻（点）：固定日程或精确截止。 */
    INSTANT("时点"),

    /** 精确到小时，例如"明天 9 点"。窗口 `[t, t+1h)`。 */
    HOUR("小时"),

    /** 半天粒度，窗口 `[08:00, 12:00)` / `[12:00, 18:00)`。 */
    HALF_DAY("半天"),

    /** 日粒度，整天窗口 `[00:00, 次日 00:00)`。 */
    DAY("日"),

    /** 跨日区间，例如"这个周末"。窗口含结束日整日（右开）。 */
    RANGE("区间"),

    /** 解析不出具体时间，只保留原文；窗口必须为空。 */
    VAGUE("模糊"),
    ;

    /** 该精度是否必须给出起止时间（只有 [VAGUE] 不需要）。 */
    val requiresResolvedWindow: Boolean get() = this != VAGUE
}

/** 时间基准的来源。 */
enum class TimeBaseSource(val label: String) {
    /** 原始消息的接收时间 —— 抽取阶段唯一允许的基准。 */
    MESSAGE_RECEIVED("消息接收时间"),

    /** 用户手动确认或修改后的基准（后续流程可用）。 */
    USER_CONFIRMED("用户确认"),
}
