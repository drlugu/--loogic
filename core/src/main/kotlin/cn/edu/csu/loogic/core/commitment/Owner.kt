package cn.edu.csu.loogic.core.commitment

/**
 * 责任人：这件事具体落在谁头上。
 *
 * 用 sealed 而不是"字符串 + 是否未知"的布尔标记，是因为这四种情况在界面与业务上完全不同：
 * - [Self]：我自己要做，可以直接写进我的日历；
 * - [Person]：某个具体的人，写日历前要说明"这是别人答应我的"；
 * - [Group]：某个群，通常需要再落到人（例如群主或发起人），否则无法跟进；
 * - [Unknown]：连是人是群都不知道，必须请用户补。
 *
 * 约束：[Person] 与 [Group] 的显示名不能为空。允许后续扩展 `identifier`（如微信号、学号），
 * 但不允许把 `identifier` 当成显示名用。
 */
sealed interface Owner {

    /** 便于展示与日志的名称；[Unknown] 为 null。 */
    val displayName: String?

    /** 手机使用者本人。 */
    data object Self : Owner {
        override val displayName: String get() = "我"
    }

    /** 有名字的具体人。 */
    data class Person(
        override val displayName: String,
        /** 可选的身份标识（微信号、学号等），仅用于区分同名的人。 */
        val identifier: String? = null,
    ) : Owner {
        init {
            require(displayName.isNotBlank()) { "责任人为具体人时必须有显示名" }
        }
    }

    /** 群体，例如某个群聊或小组。 */
    data class Group(
        override val displayName: String,
        /** 可选成员数，用于提示"需要落到具体人"。 */
        val memberCount: Int? = null,
    ) : Owner {
        init {
            require(displayName.isNotBlank()) { "责任人为群体时必须有名称" }
            require(memberCount == null || memberCount > 0) { "成员数必须为正数或为空" }
        }
    }

    /** 判断不出责任人。 */
    data object Unknown : Owner {
        override val displayName: String? get() = null
    }
}
