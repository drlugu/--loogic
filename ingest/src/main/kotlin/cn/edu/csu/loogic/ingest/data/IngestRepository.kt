package cn.edu.csu.loogic.ingest.data

import cn.edu.csu.loogic.core.ingest.IngestContext
import cn.edu.csu.loogic.core.ingest.IngestPipeline
import cn.edu.csu.loogic.core.ingest.IngestResult
import cn.edu.csu.loogic.core.ingest.NotificationPayload
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.core.store.RawMessageStore
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 采集仓库：把"通知来了"这件事变成"库里多了一条 + 界面刷新"。
 *
 * 线程模型刻意简单：所有数据库与管线操作都在单线程 [executor] 上串行执行。
 * 通知回调是并发来的，但采集是低频写操作，串行化让去重、计数、状态刷新都不需要加锁。
 */
class IngestRepository(
    private val store: RawMessageStore,
    private val settings: IngestSettings,
    private val ownPackage: String,
    private val pipeline: IngestPipeline = IngestPipeline(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val executor: ExecutorService = newIngestExecutor(),
    /** 写入时顺带清理过期原文的最小间隔；0 表示每次写入都清理。 */
    private val purgeIntervalMillis: Long = DEFAULT_PURGE_INTERVAL_MILLIS,
) {

    private val rejectCounts = ConcurrentHashMap<RejectReason, AtomicInteger>()

    /** 上次顺带清理的时间；0 表示还没清理过（首次写入会清理一次）。 */
    @Volatile
    private var lastPurgeAtMillis: Long = 0L

    private val _state = MutableStateFlow(IngestState())
    val state: StateFlow<IngestState> = _state.asStateFlow()

    /** 通知服务/无障碍服务在回调里调用，永不阻塞调用线程。 */
    fun ingest(payload: NotificationPayload) {
        executor.execute {
            try {
                ingestBlocking(payload)
            } catch (throwable: Throwable) {
                publishError(throwable)
            }
        }
    }

    /** 用户主动交出的文本：分享与手动录入。不受来源白名单限制。 */
    fun ingestUserProvided(
        text: String,
        channel: IngestChannel = IngestChannel.MANUAL,
        conversationTitle: String = "手动录入",
    ) {
        executor.execute {
            try {
                val now = clock()
                val result = pipeline.processUserProvided(
                    text = text,
                    channel = channel,
                    context = IngestContext(
                        captureEnabled = true,
                        allowedPackages = settings.allowedPackages(),
                        nowMillis = now,
                        ownPackage = ownPackage,
                    ),
                    conversationTitle = conversationTitle,
                )
                result.rejections.forEach { rejection ->
                    rejectCounts.computeIfAbsent(rejection.reason) { AtomicInteger() }.incrementAndGet()
                }
                maybePurgeExpired(now)
                if (result.accepted.isNotEmpty()) {
                    store.insert(result.accepted)
                }
                publish(now, result)
            } catch (throwable: Throwable) {
                publishError(throwable)
            }
        }
    }

    /** 界面回到前台时刷新一次；顺带做保留期清理（长期无新消息时也能按保留天数删除原文）。 */
    fun refresh() {
        executor.execute {
            try {
                val now = clock()
                maybePurgeExpired(now)
                publish(now, null)
            } catch (throwable: Throwable) {
                publishError(throwable)
            }
        }
    }

    /** 按保留天数清理过期原文，并顺带完成一次刷新。 */
    fun purgeExpired() {
        executor.execute {
            try {
                store.purgeBefore(settings.retentionCutoffMillis(clock()))
                publish(clock(), null)
            } catch (throwable: Throwable) {
                publishError(throwable)
            }
        }
    }

    /**
     * 清空全部原文。
     *
     * [onComplete] 在清空任务**真正结束**后回调（成功 true / 失败 false，回调发生在采集执行线程，
     * 界面需自行切回主线程）。此前清空是"投递即返回"，界面会在数据库还没清完时就提示「已清空」，
     * 失败时还会先显示成功提示（T-89）。
     */
    fun clearAll(onComplete: ((Boolean) -> Unit)? = null) {
        executor.execute {
            var success = true
            try {
                store.clear()
                rejectCounts.clear()
                publish(clock(), null, resetLastEvent = true)
            } catch (throwable: Throwable) {
                success = false
                publishError(throwable)
            } finally {
                onComplete?.invoke(success)
            }
        }
    }

    fun shutdown() {
        executor.shutdown()
        // 等待已排队任务完成：测试/容器重建后马上会有新连接打开同一 SQLite，
        // 异步任务没收尾会触发 SQLITE_BUSY（T-39 踩过）。
        runCatching { executor.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
    }

    private fun ingestBlocking(payload: NotificationPayload) {
        val now = clock()
        val context = IngestContext(
            captureEnabled = settings.isCaptureEnabled(),
            allowedPackages = settings.allowedPackages(),
            nowMillis = now,
            ownPackage = ownPackage,
        )

        val result = pipeline.process(payload, context)

        result.rejections.forEach { rejection ->
            rejectCounts.computeIfAbsent(rejection.reason) { AtomicInteger() }.incrementAndGet()
        }
        maybePurgeExpired(now)
        if (result.accepted.isNotEmpty()) {
            store.insert(result.accepted)
        }

        publish(now, result)
    }

    /**
     * 应用长期运行（不重启）时也按保留天数清理原文，而不是只在启动时清一次。
     *
     * 节流到默认 1 小时一次：每条消息都做一次 DELETE 太浪费，也不影响隐私目标
     * （过期数据最多多留一小时，且原文本来就不出设备）。
     */
    private fun maybePurgeExpired(nowMillis: Long) {
        if (purgeIntervalMillis > 0L && nowMillis - lastPurgeAtMillis < purgeIntervalMillis) return
        store.purgeBefore(settings.retentionCutoffMillis(nowMillis))
        lastPurgeAtMillis = nowMillis
    }

    private fun publish(nowMillis: Long, last: IngestResult?, resetLastEvent: Boolean = false) {
        val recent = store.recent(RECENT_LIMIT)
        // 「今天」必须按注入的时钟推导（而不是再读一次系统时间），
        // 否则测试注入 clock 后 todayCount 会按真实日期统计、与状态其它字段不一致。
        val startOfDay = java.time.Instant.ofEpochMilli(nowMillis)
            .atZone(zoneId)
            .toLocalDate()
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()

        // 「最近事件」只表示"最近一条成功入库消息的时间"：普通刷新/丢弃不应把它改成当前时间，
        // 否则自检报告会把"刚点过刷新"误报成"刚收到消息"（T-90）。
        val lastEventAtMillis = when {
            resetLastEvent -> null
            last?.accepted?.isNotEmpty() == true -> nowMillis
            else -> _state.value.lastEventAtMillis
        }

        _state.value = IngestState(
            recent = recent,
            todayCount = store.countSince(startOfDay),
            totalCount = store.countSince(0L),
            rejectCounts = rejectCounts.mapValues { it.value.get() },
            channelCounts = recent.groupingBy { it.channel }.eachCount(),
            lastEventAtMillis = lastEventAtMillis,
            lastRejection = last?.rejections?.lastOrNull(),
            lastError = null,
        )
    }

    private fun publishError(throwable: Throwable) {
        _state.value = _state.value.copy(
            lastError = throwable.message ?: throwable::class.java.simpleName,
        )
    }

    /** 同步读取最近消息；只允许在后台线程调用（自检页的分享/导出用）。 */
    fun recentBlocking(limit: Int = RECENT_LIMIT): List<RawMessage> = store.recent(limit)

    companion object {
        const val RECENT_LIMIT = 200

        /** 写入时顺带清理过期原文的默认间隔：1 小时。 */
        const val DEFAULT_PURGE_INTERVAL_MILLIS: Long = 60L * 60L * 1000L

        private const val SHUTDOWN_TIMEOUT_SECONDS: Long = 2L

        private fun newIngestExecutor(): ExecutorService =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "loogic-ingest").apply { isDaemon = true }
            }
    }
}
