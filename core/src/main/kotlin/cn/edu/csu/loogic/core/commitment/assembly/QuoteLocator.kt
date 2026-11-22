package cn.edu.csu.loogic.core.commitment.assembly

/**
 * 引文定位：在原文中找出证据句的位置。
 *
 * 规则（T3-P3 裁定）：
 * - 唯一匹配 → 可信定位；
 * - 匹配多次 → **不可信**，不得取首次出现位置；
 * - 完全不存在 → 由调用方判 `INVALID_EXTRACTION`。
 *
 * 只做**精确子串**匹配，不做 Unicode 规范化：`quote` 必须取自原文，
 * NFC 只用于身份键里的 `normalize(what)`，两者不可混用。
 */
sealed interface QuoteLocation {
    data class Unique(val span: TextSpan) : QuoteLocation
    data class Multiple(val count: Int) : QuoteLocation
    data object NotFound : QuoteLocation
}

object QuoteLocator {

    /**
     * 统计 [quote] 在 [text] 中的出现次数（允许重叠出现），
     * 只有恰好一次才返回 [QuoteLocation.Unique]。
     */
    fun locate(text: String, quote: String): QuoteLocation {
        if (quote.isEmpty()) return QuoteLocation.NotFound

        var count = 0
        var firstIndex = -1
        var index = text.indexOf(quote)

        while (index >= 0) {
            count++
            if (count == 1) firstIndex = index
            if (count > 1) return QuoteLocation.Multiple(count)
            // 允许重叠出现：从前一次的下一个字符继续找
            index = text.indexOf(quote, index + 1)
        }

        return if (count == 1) {
            QuoteLocation.Unique(TextSpan(firstIndex, firstIndex + quote.length))
        } else {
            QuoteLocation.NotFound
        }
    }
}
