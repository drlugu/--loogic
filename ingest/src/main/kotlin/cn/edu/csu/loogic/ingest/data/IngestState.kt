package cn.edu.csu.loogic.ingest.data

import cn.edu.csu.loogic.core.ingest.IngestRejection
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage

/**
 * 自检页要展示的全部状态。
 * 单一不可变快照，界面只读它，不需要自己去查数据库。
 */
data class IngestState(
    /** 最近采集到的消息（按时间倒序）。 */
    val recent: List<RawMessage> = emptyList(),
    /** 今日入库条数。 */
    val todayCount: Int = 0,
    /** 库中总条数。 */
    val totalCount: Int = 0,
    /** 本次进程内各原因的丢弃计数 —— 用来发现"通知详情没开"这类问题。 */
    val rejectCounts: Map<RejectReason, Int> = emptyMap(),
    /** 最近消息在各通道的分布。 */
    val channelCounts: Map<IngestChannel, Int> = emptyMap(),
    /** 最近一条**成功入库**消息的时间；刷新/丢弃不更新，清空后为 null。 */
    val lastEventAtMillis: Long? = null,
    /** 最后一条被丢弃的原因，方便一眼看出当前卡在哪。 */
    val lastRejection: IngestRejection? = null,
    /** 采集链路上的异常（数据库损坏等），正常情况下为 null。 */
    val lastError: String? = null,
) {
    val isIdle: Boolean get() = totalCount == 0 && lastEventAtMillis == null && lastError == null

    val rejectedTotal: Int get() = rejectCounts.values.sum()
}
