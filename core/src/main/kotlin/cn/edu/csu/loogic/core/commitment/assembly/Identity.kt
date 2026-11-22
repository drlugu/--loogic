package cn.edu.csu.loogic.core.commitment.assembly

import java.security.MessageDigest
import java.text.Normalizer
import java.time.ZoneId

/**
 * 承诺身份：稳定 ID 与幂等。
 *
 * 身份 = 来源 + 会话 + 消息指纹 + 片段位置 + 规范化事项。
 * **不含**时区、当前时间、解析出的毫秒 —— 这些变化不得影响身份。
 */
data class IdentityRecord(
    /** 参与哈希的完整身份串（同时也是碰撞比较依据）。 */
    val identity: String,
    val sourcePackage: String,
    val conversationKey: String,
    val messageId: String,
    val spanStart: Int,
    val spanEndExclusive: Int,
    val normalizedWhat: String,
    val weak: Boolean,
)

/** 身份索引：默认内存实现，后续可换成持久化实现。 */
interface CommitmentIdentityIndex {
    fun find(key: String): IdentityRecord?
    fun store(key: String, record: IdentityRecord)
}

class InMemoryIdentityIndex : CommitmentIdentityIndex {
    private val records = LinkedHashMap<String, IdentityRecord>()

    override fun find(key: String): IdentityRecord? = records[key]

    override fun store(key: String, record: IdentityRecord) {
        records[key] = record
    }
}

/** 规范化口径（顺序固定）：NFC → 去首尾空白 → 空白折叠 → 保留标点与大小写。 */
internal fun normalizeWhat(raw: String): String {
    val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
    return nfc.trim().replace(WHITESPACE, " ")
}

private val WHITESPACE = Regex("[\\s\\u3000]+")

/** 默认哈希：SHA-256 十六进制。测试可注入别的实现来制造碰撞。 */
internal fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

/** 时区解析：用户覆盖 → 设备时区 → 明确失败。 */
class ZoneResolver(private val deviceZoneProvider: () -> String? = { null }) {

    fun resolve(userOverride: String?): ZoneResolution {
        if (userOverride != null) {
            return if (isIana(userOverride)) {
                ZoneResolution.Available(userOverride)
            } else {
                // 用户设置了时区却不合法：直接失败，绝不回退设备时区
                ZoneResolution.Unavailable(ZoneFailureReason.USER_OVERRIDE_INVALID)
            }
        }

        val device = deviceZoneProvider()
            ?: return ZoneResolution.Unavailable(ZoneFailureReason.DEVICE_ZONE_UNAVAILABLE)
        return if (isIana(device)) {
            ZoneResolution.Available(device)
        } else {
            ZoneResolution.Unavailable(ZoneFailureReason.DEVICE_ZONE_INVALID)
        }
    }

    private fun isIana(zoneId: String): Boolean =
        zoneId.isNotBlank() && zoneId in ZoneId.getAvailableZoneIds()
}

sealed interface ZoneResolution {
    data class Available(val zoneId: String) : ZoneResolution
    data class Unavailable(val reason: ZoneFailureReason) : ZoneResolution
}
