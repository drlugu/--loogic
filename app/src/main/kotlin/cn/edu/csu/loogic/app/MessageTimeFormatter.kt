package cn.edu.csu.loogic.app

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 自检页「最近消息」的时间展示。
 *
 * 原文保留期最长 30 天，列表里可能同时出现跨多天的消息；
 * 只显示时分会让「昨天 23:50」和「今天 23:50」看起来一样。
 * 规则：当天只显示时分，非当天显示月-日 + 时分。
 */
internal object MessageTimeFormatter {

    private val SAME_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val OTHER_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    fun format(
        receivedAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val received = Instant.ofEpochMilli(receivedAtMillis).atZone(zoneId)
        val now = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val formatter = if (received.toLocalDate() == now.toLocalDate()) SAME_DAY else OTHER_DAY
        return formatter.format(received)
    }
}
