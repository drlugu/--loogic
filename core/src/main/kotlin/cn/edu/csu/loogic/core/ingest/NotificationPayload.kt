package cn.edu.csu.loogic.core.ingest

import cn.edu.csu.loogic.core.model.IngestChannel

/**
 * 一条通知里的单条聊天消息（MessagingStyle / InboxStyle 拆出来的结果）。
 */
data class ChatMessage(
    val sender: String?,
    val text: String,
    val timestampMillis: Long?,
)

/**
 * 与平台无关的通知载荷。
 *
 * Android 的 StatusBarNotification / Bundle 解析放在 :ingest 模块，这里只保留"通知里有什么"，
 * 于是整条管线可以在 JVM 上跑单元测试，不需要真机、不需要 Robolectric。
 */
data class NotificationPayload(
    /** 来源应用包名。 */
    val sourcePackage: String,
    /** 会话标识（由通知 key / tag 派生），同一会话保持稳定。 */
    val conversationKey: String,
    /** 会话显示名（通常是通知标题：联系人名或群名）。 */
    val conversationTitle: String,
    /** 通知投递时间。 */
    val postedAtMillis: Long,
    val channel: IngestChannel,
    /** 单条正文（EXTRA_TEXT）。 */
    val text: String? = null,
    /** 长文本（EXTRA_BIG_TEXT），通常比 text 完整。 */
    val bigText: String? = null,
    /** 副标题（EXTRA_SUB_TEXT）。 */
    val subText: String? = null,
    /** InboxStyle 的多行（EXTRA_TEXT_LINES）。 */
    val lines: List<String> = emptyList(),
    /** MessagingStyle 的聊天消息（EXTRA_MESSAGES）。 */
    val messages: List<ChatMessage> = emptyList(),
    /** 是否是群聊的汇总通知（FLAG_GROUP_SUMMARY）：它与各条子通知重复，必须丢弃。 */
    val isGroupSummary: Boolean = false,
    /** 常驻通知（FLAG_ONGOING_EVENT）：音乐播放器、下载进度等，不是聊天消息。 */
    val isOngoing: Boolean = false,
)
