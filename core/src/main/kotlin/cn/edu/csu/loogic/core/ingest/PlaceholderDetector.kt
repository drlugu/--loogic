package cn.edu.csu.loogic.core.ingest

/**
 * 占位内容识别。
 *
 * 这一层存在的唯一原因是：**微信/QQ 在关闭「通知显示消息详情」时，通知正文不是消息，
 * 而是"你收到一条新消息"**。这种文本如果当成消息存下去，M2 会拿它去抽承诺，产生垃圾。
 *
 * 反过来说，它的拒绝计数本身就是最有价值的诊断数据 ——
 * 自检页显示"因占位内容被丢弃 23 条"，就等于告诉你们：这台机器的通知详情没开，
 * 主通道拿不到正文，必须走无障碍或改方案。
 */
object PlaceholderDetector {

    private val exactPatterns: List<Regex> = listOf(
        // 「你收到一条新消息」「你收到1条新消息」「收到 3 条新消息」等，数字可能是汉字也可能是阿拉伯数字
        Regex("^你(有|收到|收到了)?\\s*[一二三四五六七八九十百千\\d]*\\s*条?\\s*新?消息$"),
        Regex("^收到\\s*[一二三四五六七八九十百千\\d]*\\s*条?\\s*新?消息$"),
        Regex("^\\d+\\s*条?新消息$"),
        Regex("^有新消息$"),
        Regex("^新消息$"),
        Regex("^消息$"),
        Regex("^\\[?(图片|照片|视频|语音|表情|动画表情|文件|链接|位置|名片|转账|红包|小程序|公众号|聊天记录)\\]?$"),
        Regex("^\\[.*\\]$"),
        Regex("^\\d+$"),
        Regex("^\\d+\\s*条?$"),
        Regex("^对方正在输入(\\.{0,3}|…)$"),
    )

    /** 系统/输入法类的噪声文本，不承载任何对话信息。 */
    private val noisePatterns: List<Regex> = listOf(
        Regex("^正在使用.*的麦克风$"),
        Regex("^正在使用.*的摄像头$"),
        Regex("^已连接到.*$"),
        Regex("^\\d+%$"),
        Regex("^Wi-?Fi.*$"),
    )

    fun isPlaceholder(text: String): Boolean {
        val t = normalize(text)
        if (t.isEmpty()) return true
        return exactPatterns.any { it.matches(t) } || noisePatterns.any { it.matches(t) }
    }

    /** 内容看起来被截断：以省略号结尾，或在中间被硬切。 */
    fun looksTruncated(text: String): Boolean {
        val t = normalize(text)
        return t.endsWith("...") || t.endsWith("…") || t.endsWith("..")
    }

    private fun normalize(text: String): String =
        text.replace('\u00A0', ' ').replace('\u3000', ' ').trim()
}
