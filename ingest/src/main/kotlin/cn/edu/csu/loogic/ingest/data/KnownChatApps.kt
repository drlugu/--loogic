package cn.edu.csu.loogic.ingest.data

/**
 * 已知的聊天来源，用于设置页给出可勾选项。
 * 包名写错会导致"开着监听却采不到"，所以这里只收录确定可用的；其余靠手动添加。
 */
data class KnownChatApp(
    val packageName: String,
    val label: String,
    val note: String? = null,
)

object KnownChatApps {

    val ALL: List<KnownChatApp> = listOf(
        KnownChatApp("com.tencent.mm", "微信"),
        KnownChatApp("com.tencent.mobileqq", "QQ"),
        KnownChatApp("com.tencent.tim", "TIM"),
        KnownChatApp("com.tencent.wework", "企业微信"),
        KnownChatApp("com.alibaba.android.rimet", "钉钉"),
        KnownChatApp("com.ss.android.lark", "飞书"),
        KnownChatApp("com.android.mms", "短信", "部分机型为 com.google.android.apps.messaging"),
        KnownChatApp("com.google.android.apps.messaging", "短信（Google）"),
        KnownChatApp("org.telegram.messenger", "Telegram"),
        KnownChatApp("com.whatsapp", "WhatsApp"),
    )

    fun labelOf(packageName: String): String =
        ALL.firstOrNull { it.packageName == packageName }?.label ?: packageName
}
