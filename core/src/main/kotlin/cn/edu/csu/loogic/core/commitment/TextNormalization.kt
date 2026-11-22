package cn.edu.csu.loogic.core.commitment

/**
 * 文本归一化：全角转半角。
 *
 * 只做**一一对应**的字符替换（全角数字、全角冒号/斜杠/连字符/空格 → 半角），
 * 因此归一化后的下标与原文完全对齐，命中片段可以直接从原文里切出来展示给用户。
 *
 * 边界：归一化只改善"能不能认出来"，不改变日期含义，也不做同义词替换。
 */
internal object TextNormalization {

    fun normalize(text: String): String {
        if (text.none { it in FULL_WIDTH_RANGE || it in WIDE_PUNCTUATION }) return text

        val builder = StringBuilder(text.length)
        for (ch in text) {
            builder.append(
                when {
                    ch in '０'..'９' -> '0' + (ch - '０')
                    ch in WIDE_PUNCTUATION -> WIDE_PUNCTUATION.getValue(ch)
                    ch == '\u3000' -> ' ' // 全角空格
                    else -> ch
                },
            )
        }
        return builder.toString()
    }

    private val FULL_WIDTH_RANGE = '０'..'９'

    private val WIDE_PUNCTUATION: Map<Char, Char> = mapOf(
        '：' to ':',
        '／' to '/',
        '．' to '.',
        '－' to '-',
        '—' to '-', // em dash
        '–' to '-', // en dash
        '～' to '~',
        '　' to ' ',
    )
}
