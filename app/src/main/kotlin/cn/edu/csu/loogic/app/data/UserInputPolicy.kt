package cn.edu.csu.loogic.app.data

/**
 * 用户主动交出文本（分享 / 粘贴 / 手动录入）的长度约束。
 *
 * 不做上限的风险：整段聊天记录被贴进来时，抽取规则要逐句扫描、SQLite 还要存整段文本，
 * 既拖慢处理也没有解析收益。上限按"一条消息"的合理长度取 5000 字符；
 * 超限时明确提示用户，而不是静默截断（截断可能把承诺的后半句截掉）。
 */
object UserInputPolicy {

    /** 单条用户输入文本的最大长度（字符）。 */
    const val MAX_TEXT_LENGTH: Int = 5000

    fun exceedsLimit(text: String): Boolean = text.length > MAX_TEXT_LENGTH
}
