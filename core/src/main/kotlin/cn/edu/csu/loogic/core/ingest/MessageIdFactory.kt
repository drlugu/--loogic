package cn.edu.csu.loogic.core.ingest

import java.security.MessageDigest

/**
 * 稳定的消息 ID。
 *
 * 为什么不是随机 UUID：同一条消息会从多条通道、以多次通知的形式反复出现。
 * 用「来源 + 会话 + 发送者 + 归一化文本 + 时间桶」做 SHA-256，同一个时间桶内的重复
 * 自然落到同一个 ID 上，数据库用 INSERT OR REPLACE 就完成了幂等写入，不需要额外维护去重表。
 *
 * 为什么保留时间桶：同一个字面内容在不同时间说出来是两条消息（"好的"、"收到"会反复出现），
 * 一分钟桶既能吸收通知重投递（通常发生在秒级），又不会把跨分钟的正常对话吞掉。
 */
object MessageIdFactory {

    /** 默认时间桶：1 分钟。 */
    const val DEFAULT_BUCKET_MILLIS: Long = 60_000L

    fun forMessage(
        sourcePackage: String,
        conversationKey: String,
        sender: String?,
        text: String,
        receivedAtMillis: Long,
        bucketMillis: Long = DEFAULT_BUCKET_MILLIS,
    ): String {
        val bucket = if (bucketMillis <= 0L) receivedAtMillis else receivedAtMillis / bucketMillis
        val seed = buildString {
            append(sourcePackage)
            append('\u0001')
            append(conversationKey)
            append('\u0001')
            append(sender.orEmpty())
            append('\u0001')
            append(normalize(text))
            append('\u0001')
            append(bucket)
        }
        return sha256Hex(seed)
    }

    /** 归一化：去首尾空白、把连续空白折叠成一个空格，避免"我 周五发你"和"我周五发你"被当成两条。 */
    fun normalize(text: String): String =
        text.trim().replace(Regex("[\\s\\u00A0\\u3000]+"), " ")

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            if (v < 0x10) hex.append('0')
            hex.append(Integer.toHexString(v))
        }
        return hex.toString()
    }
}
