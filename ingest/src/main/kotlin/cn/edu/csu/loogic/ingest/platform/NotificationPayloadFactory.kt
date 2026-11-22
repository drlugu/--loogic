package cn.edu.csu.loogic.ingest.platform

import android.app.Notification
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import cn.edu.csu.loogic.core.ingest.ChatMessage
import cn.edu.csu.loogic.core.ingest.NotificationPayload
import cn.edu.csu.loogic.core.model.IngestChannel

/**
 * 把系统通知翻译成与平台无关的 [NotificationPayload]。
 *
 * 这一层是 M1 里最容易出错的地方，踩过的坑都写在下面：
 *
 * 1. **EXTRA_MESSAGES 的 sender 类型不稳定**：Android 7 是 CharSequence，
 *    Android 11 之后可能是 Person 的 Bundle，必须按两种类型读。
 * 2. **EXTRA_CONVERSATION_TITLE 才是群名**，EXTRA_TITLE 在有会话标题时是联系人名。
 * 3. **sbn.key 的格式是 pkg|id|tag|uid|pid**，直接用 key 做会话标识会导致
 *    每条消息都是一个新会话（id 不同），所以要优先取 tag，其次 group。
 * 4. **FLAG_GROUP_SUMMARY** 的汇总通知与各条子通知重复，必须交给管线丢弃。
 */
object NotificationPayloadFactory {

    private const val UNKNOWN_CONVERSATION = "未知会话"
    private const val MAX_KEY_PARTS = 5

    fun fromStatusBarNotification(sbn: StatusBarNotification): NotificationPayload? {
        val notification = sbn.notification ?: return null
        return from(
            packageName = sbn.packageName.orEmpty(),
            notification = notification,
            postedAtMillis = sbn.postTime,
            tag = sbn.tag,
            key = sbn.key,
            channel = IngestChannel.NOTIFICATION,
        )
    }

    fun from(
        packageName: String,
        notification: Notification,
        postedAtMillis: Long,
        tag: String? = null,
        key: String? = null,
        channel: IngestChannel,
    ): NotificationPayload? {
        if (packageName.isBlank()) return null

        val extras: Bundle = notification.extras ?: Bundle()

        val title = text(extras, Notification.EXTRA_TITLE)
        val conversationTitle = text(extras, Notification.EXTRA_CONVERSATION_TITLE)
            ?: title
            ?: text(extras, Notification.EXTRA_TITLE_BIG)
            ?: UNKNOWN_CONVERSATION

        val flags = notification.flags

        return NotificationPayload(
            sourcePackage = packageName,
            conversationKey = conversationKey(
                packageName = packageName,
                tag = tag,
                key = key,
                group = notification.group,
                title = conversationTitle,
            ),
            conversationTitle = conversationTitle,
            postedAtMillis = postedAtMillis,
            channel = channel,
            text = text(extras, Notification.EXTRA_TEXT),
            bigText = text(extras, Notification.EXTRA_BIG_TEXT),
            subText = text(extras, Notification.EXTRA_SUB_TEXT),
            lines = readLines(extras),
            messages = readMessages(extras),
            isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0,
            isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0,
        )
    }

    private fun text(extras: Bundle, key: String): String? =
        extras.getCharSequence(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun readLines(extras: Bundle): List<String> =
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { line -> line?.toString()?.trim()?.takeIf { it.isNotEmpty() } }
            ?: emptyList()

    private fun readMessages(extras: Bundle): List<ChatMessage> {
        val raw: Array<out Parcelable?> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java) ?: emptyArray()
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: emptyArray()
        }

        return raw.mapNotNull { it as? Bundle }.mapNotNull { bundle -> bundle.toChatMessage() }
    }

    private fun Bundle.toChatMessage(): ChatMessage? {
        val body = getCharSequence("text")?.toString()?.trim().orEmpty()
        if (body.isEmpty()) return null

        val sender = when (val rawSender = get("sender")) {
            is CharSequence -> rawSender.toString().trim().takeIf { it.isNotEmpty() }
            is Bundle -> rawSender.getCharSequence("name")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            else -> null
        }

        val timestamp = getLong("time", 0L).takeIf { it > 0L }
        return ChatMessage(sender = sender, text = body, timestampMillis = timestamp)
    }

    /**
     * 会话标识：优先 tag（微信/QQ 每个会话一个 tag），其次通知分组，再次标题。
     * 都拿不到时退回包名 —— 这会让同一应用的所有消息挤在一个"会话"里，
     * 但宁可合并也不要拆散，拆散会让下游无法判断上下文。
     */
    private fun conversationKey(
        packageName: String,
        tag: String?,
        key: String?,
        group: String?,
        title: String?,
    ): String {
        tag?.takeIf { it.isNotBlank() }?.let { return it }
        group?.takeIf { it.isNotBlank() }?.let { return it }

        if (key != null) {
            val parts = key.split('|', limit = MAX_KEY_PARTS)
            // parts = [pkg, id, tag, uid, pid]
            parts.getOrNull(2)?.takeIf { it.isNotBlank() }?.let { return it }
            parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
        }

        title?.takeIf { it.isNotBlank() }?.let { return it }
        return packageName
    }
}
