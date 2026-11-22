package cn.edu.csu.loogic.core.commitment

/**
 * 承诺方向：以**手机使用者**为参照。
 *
 * 注意：方向不等于责任人。方向回答"这件事落在谁头上相对于我"，责任人（[Owner]）回答"具体是谁"。
 * 两者必须同时存在，因为"别人答应我"里的"别人"可能是具体的人、也可能是某个群，
 * 只靠方向无法还原到人，只靠责任人也无法判断这件事是否需要我来跟进。
 *
 * 词汇迁移说明：M6 早期标注集用的是 `I_PROMISED` / `THEY_PROMISED`，
 * 与本枚举一一对应（见 [legacyLabel]）。标注集统一到新词汇的安排见 ADR 0004。
 */
enum class CommitmentDirection(val label: String, val legacyLabel: String?) {
    /** 手机使用者本人承担这件事。 */
    ME("我答应别人", "I_PROMISED"),

    /** 对方承担这件事。 */
    OTHER("别人答应我", "THEY_PROMISED"),

    /** 从原文判断不出方向，必须请用户确认。 */
    UNKNOWN("无法判断", null),
    ;

    /** 是否需要用户补充方向。 */
    val needsUserInput: Boolean get() = this == UNKNOWN
}
