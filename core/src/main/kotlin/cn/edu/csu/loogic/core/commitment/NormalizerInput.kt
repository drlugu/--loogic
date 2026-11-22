package cn.edu.csu.loogic.core.commitment

import java.time.ZoneId

/**
 * 解析器共用的入参校验。
 *
 * 抽出来是为了让 P0 的安全回退与 P1 的规则解析用**同一套**校验，
 * 避免两处标准漂移（例如一处允许偏移量时区、另一处不允许）。
 *
 * 这些校验失败一律抛异常：属于调用方违反契约，不是用户数据问题。
 */
internal object NormalizerInput {

    fun requireValid(text: String, receivedAtMillis: Long, zoneId: String): ZoneId {
        require(zoneId.isNotBlank()) {
            "zoneId 不能为空，必须是 IANA 时区 ID（如 Asia/Shanghai）"
        }
        require(zoneId in ZoneId.getAvailableZoneIds()) {
            "zoneId 必须是 IANA 时区 ID（如 Asia/Shanghai），不接受偏移量或未知区域：$zoneId"
        }
        require(receivedAtMillis > 0L) {
            "receivedAtMillis 必须是有效的消息时间戳（> 0），收到：$receivedAtMillis"
        }
        require(text.isNotBlank()) {
            "文本为空，不应进入时间解析；上游应拦截空消息"
        }
        return ZoneId.of(zoneId)
    }
}
