package cn.edu.csu.loogic.core.text

/**
 * 文本长度口径：按**用户感知字符**（Unicode 码点）统计。
 *
 * 为什么不用 `String.length`：它数的是 UTF-16 代码单元，emoji 等代理对会被算成 2 个字，
 * 而用户看到的是 1 个。字数展示、输入上限、隐私遮挡都应使用同一口径（T-87）。
 */
object TextLength {

    fun codePoints(text: String): Int = text.codePointCount(0, text.length)
}
