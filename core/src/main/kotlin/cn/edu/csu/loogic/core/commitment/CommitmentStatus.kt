package cn.edu.csu.loogic.core.commitment

/**
 * 承诺的状态机。
 *
 * 设计目标不是"状态多"，而是把**一条硬规则**变成不可绕过的结构：
 *
 * > 未经用户确认，不得写入系统日历。
 *
 * 做法：`CANDIDATE` / `PENDING_CONFIRM` / `NEEDS_EDIT` 三个状态**没有**通往 `SCHEDULED` 的边，
 * 只有 `CONFIRMED`（用户已确认）才能进入 `SCHEDULED`。想写日历就必须先经过确认，
 * 这比在代码里到处 if 判断可靠。
 *
 * ```
 * CANDIDATE ──► PENDING_CONFIRM ──► CONFIRMED ──► SCHEDULED ──► IN_PROGRESS ──► DONE
 *     │              │  ▲              │  ▲            │
 *     │              │  └─ NEEDS_EDIT ┘  │            └──► CONFLICT_PENDING
 *     └──► IGNORED   └──► CANCELLED ──────┴──► （终态）
 * ```
 */
enum class CommitmentStatus(val label: String) {

    /** 抽取刚产生的候选，还没进入用户视野。 */
    CANDIDATE("候选"),

    /** 已呈现给用户，等待确认。 */
    PENDING_CONFIRM("待确认"),

    /** 用户要求修改（改时间、改责任人、改事项）。 */
    NEEDS_EDIT("待修改"),

    /** 用户已确认，但还没写入日历。 */
    CONFIRMED("已确认"),

    /** 已成功写入系统日历。 */
    SCHEDULED("已写入日历"),

    /** 与已有日程冲突，等待用户处理（改约或保留）。 */
    CONFLICT_PENDING("冲突待处理"),

    /** 已到时间、正在处理。 */
    IN_PROGRESS("进行中"),

    /** 已完成。 */
    DONE("已完成"),

    /** 用户主动取消。 */
    CANCELLED("已取消"),

    /** 用户判定"这不是承诺"，不再打扰。 */
    IGNORED("已忽略"),
    ;

    /** 终态：不再有任何后续流转。 */
    val isTerminal: Boolean get() = this in TERMINAL_STATUSES

    /**
     * 当前状态是否允许写（或更新）系统日历。
     *
     * `SCHEDULED` 也返回 true，因为它意味着此前已经过用户确认，允许更新（改时间、改事项）。
     * 真正不能写的是三个"未确认"状态：见类型注释里的硬规则。
     */
    val allowsCalendarWrite: Boolean get() = this == CONFIRMED || this == SCHEDULED

    fun canTransitionTo(next: CommitmentStatus): Boolean = next in allowedTransitions(this)

    companion object {
        private val TERMINAL_STATUSES: Set<CommitmentStatus> = setOf(DONE, CANCELLED, IGNORED)

        private val TRANSITIONS: Map<CommitmentStatus, Set<CommitmentStatus>> = mapOf(
            CANDIDATE to setOf(PENDING_CONFIRM, IGNORED),
            PENDING_CONFIRM to setOf(CONFIRMED, NEEDS_EDIT, IGNORED, CANCELLED),
            NEEDS_EDIT to setOf(PENDING_CONFIRM, IGNORED, CANCELLED),
            CONFIRMED to setOf(SCHEDULED, CONFLICT_PENDING, NEEDS_EDIT, CANCELLED),
            SCHEDULED to setOf(IN_PROGRESS, DONE, CONFLICT_PENDING, NEEDS_EDIT, CANCELLED),
            CONFLICT_PENDING to setOf(CONFIRMED, SCHEDULED, NEEDS_EDIT, CANCELLED),
            IN_PROGRESS to setOf(DONE, CANCELLED),
            DONE to emptySet(),
            CANCELLED to emptySet(),
            IGNORED to emptySet(),
        )

        fun allowedTransitions(from: CommitmentStatus): Set<CommitmentStatus> =
            TRANSITIONS[from] ?: emptySet()

        /** 转移表是否覆盖了全部状态，供测试断言，避免新增状态时忘记补边。 */
        fun isTransitionTableComplete(): Boolean =
            CommitmentStatus.entries.all { TRANSITIONS.containsKey(it) }
    }
}
