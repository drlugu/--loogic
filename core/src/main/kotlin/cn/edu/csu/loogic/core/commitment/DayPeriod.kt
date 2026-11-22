package cn.edu.csu.loogic.core.commitment

/**
 * 一天中的时段（P2 用）。
 *
 * 每个时段给出的窗口是**约定的近似区间**，不是精确时刻；用户说"下午"时，
 * 我们只能给出"12:00–18:00 之间"，不能替他把时间定到某一点。
 */
internal enum class DayPeriod(val label: String, val startMinutes: Int, val endMinutes: Int) {
    DAWN("凌晨", 0, 6 * 60),
    EARLY_MORNING("早上", 6 * 60, 9 * 60),
    MORNING("上午", 8 * 60, 12 * 60),
    NOON("中午", 11 * 60, 13 * 60),
    AFTERNOON("下午", 12 * 60, 18 * 60),
    EVENING("傍晚", 17 * 60, 19 * 60),
    NIGHT("晚上", 18 * 60, 22 * 60),
    ;

    companion object {
        private val BY_LABEL = entries.associateBy { it.label } + mapOf("早晨" to EARLY_MORNING)

        fun fromLabel(label: String): DayPeriod? = BY_LABEL[label]
    }
}

/**
 * 时段 + 小时 → 24 小时制的钟点。
 *
 * 返回 null 表示"这个组合说不清"（例如"晚上 12 点"到底算今天结束还是明天开始），
 * 交回调用方标记为不支持，而不是猜一个。
 */
internal fun adjustHour(hour: Int, period: DayPeriod?): Int? {
    if (period == null) return hour.takeIf { it in 0..23 }

    return when (period) {
        DayPeriod.DAWN -> if (hour == 12) 0 else hour.takeIf { it in 0..5 }
        DayPeriod.EARLY_MORNING -> hour.takeIf { it in 4..9 }
        DayPeriod.MORNING -> if (hour == 12) 12 else hour.takeIf { it in 1..11 }
        DayPeriod.NOON -> when {
            hour in 11..13 -> hour
            hour in 1..10 -> hour + 12
            else -> null
        }
        DayPeriod.AFTERNOON -> when {
            hour == 12 -> 12
            hour in 1..11 -> hour + 12
            else -> null
        }
        DayPeriod.EVENING -> when {
            hour in 5..7 -> hour + 12
            hour in 1..4 -> hour + 12
            else -> null
        }
        DayPeriod.NIGHT -> when {
            hour in 1..11 -> hour + 12
            // 晚上 12 点：跨日，说不清，交回调用方
            else -> null
        }
    }
}
