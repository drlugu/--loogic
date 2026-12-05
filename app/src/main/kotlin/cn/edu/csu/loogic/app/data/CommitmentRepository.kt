package cn.edu.csu.loogic.app.data

import android.annotation.SuppressLint
import android.content.Context
import cn.edu.csu.loogic.app.calendar.CalendarGateway
import cn.edu.csu.loogic.app.calendar.CalendarPermissions
import cn.edu.csu.loogic.app.calendar.SystemCalendarGateway
import cn.edu.csu.loogic.app.reminder.ReminderScheduler
import cn.edu.csu.loogic.core.calendar.CalendarEventFactory
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimePrecision
import cn.edu.csu.loogic.core.commitment.assembly.AssemblyPipeline
import cn.edu.csu.loogic.core.commitment.assembly.AssemblyRunResult
import cn.edu.csu.loogic.core.commitment.assembly.CommitmentAssembler
import cn.edu.csu.loogic.core.commitment.assembly.MessageForAssembly
import cn.edu.csu.loogic.core.commitment.assembly.ZoneResolver
import cn.edu.csu.loogic.core.commitment.extract.RuleBasedExtractor
import cn.edu.csu.loogic.core.model.RawMessage
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 确认/写入的结果，界面据此提示，不吞错误。 */
sealed interface ConfirmOutcome {
    /** 已写入系统日历并发起提醒。 */
    data object Scheduled : ConfirmOutcome

    /** 已确认，但这类承诺不写入日历（截止任务/点事件）。 */
    data object ConfirmedOnly : ConfirmOutcome

    /** 时间还没确定，无法确认。 */
    data object NeedsTime : ConfirmOutcome

    /** 缺少日历权限。 */
    data object NeedsCalendarPermission : ConfirmOutcome

    /** 与已写入日历的承诺时间重叠，需要用户确认后再写。 */
    data class HasConflicts(val conflicts: List<cn.edu.csu.loogic.core.schedule.Conflict>) : ConfirmOutcome

    data class Failed(val message: String) : ConfirmOutcome
}

/** 删除承诺的结果：本地记录会按用户意愿删除，但系统日历事件可能因权限/Provider 失败而残留。 */
sealed interface DeleteOutcome {
    /** 本地记录与系统日历事件（若有）都已删除。 */
    data object Deleted : DeleteOutcome

    /** 本地没有这条记录（可能已被删除）。 */
    data object NotFound : DeleteOutcome

    /** 本地记录已删除，但系统日历事件删除失败（多为日历权限被撤销），需用户到系统日历手动清理。 */
    data object CalendarEventNotRemoved : DeleteOutcome
}

/**
 * 承诺的单一数据源：抽取 → 装配 → 落库 → 确认 → 写日历 → 提醒。
 *
 * 线程模型：所有数据库/日历操作在 IO 线程，界面只观察 [commitments]。
 *
 * 构造函数为 `internal`：生产环境统一走 [get] 单例；同一模块的 Robolectric 单测
 * 需要每个用例拿到干净实例（避免单例跨用例串状态），并可注入记录型 [CalendarGateway]
 * 验证写入/删除日历的调用，因此不做成 private。
 */
class CommitmentRepository internal constructor(
    private val context: Context,
    private val store: CommitmentStore = CommitmentStore(context),
    private val gateway: CalendarGateway = SystemCalendarGateway(context),
    /** 进程内消息去重缓存上限，可通过构造参数调小以便测试。 */
    private val seenCacheLimit: Int = DEFAULT_SEEN_CACHE_LIMIT,
    /** 抽取/装配管道；测试可注入会抛异常的假管线，验证异常不会打崩进程（T-88）。 */
    private val pipeline: AssemblyPipeline = defaultPipeline(),
) {

    private val preferences = AppPreferences(context)
    private val calendarReader = cn.edu.csu.loogic.app.calendar.SystemCalendarReader(context) {
        preferences.userTimeZone() ?: TimeZone.getDefault().id
    }
    private val scheduler = ReminderScheduler(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 串行化抽取：`CaptureFragment` 的状态刷新会反复投喂同一批最近消息，避免并发重复跑管线。 */
    private val processMutex = Mutex()

    /** 本进程内已见过的消息 ID，避免每次列表刷新都对同一批消息查库；超过上限淘汰最旧一条。 */
    private val seenMessageIds = LinkedHashSet<String>()

    /** 上次清理「已处理标记」的时间；进程内按天节流。 */
    @Volatile
    private var lastProcessedPurgeAtMillis: Long = 0L

    /** 本进程是否已触发过「冷启动补恢复」；进程内只做一次，避免每次重建 Activity 都扫库。 */
    private val reminderRestoreRequested = AtomicBoolean(false)

    private val _commitments = MutableStateFlow<List<Commitment>>(emptyList())
    val commitments: StateFlow<List<Commitment>> = _commitments.asStateFlow()

    private val _events = MutableStateFlow<List<CalendarEventSpec>>(emptyList())
    val calendarEvents: StateFlow<List<CalendarEventSpec>> = _events.asStateFlow()

    fun refresh() {
        scope.launch {
            // 界面刷新时也按天节流清理过旧的「已处理消息」标记：
            // 长期没有新消息可抽取时，processBlocking 不会跑，标记表会一直不清理。
            maybePurgeStaleProcessedMarks()
            publish()
        }
    }

    /** 处理新采集到的消息；已处理过的消息不会再抽取。 */
    fun process(messages: List<RawMessage>) {
        if (messages.isEmpty()) return
        scope.launch {
            try {
                processOnce(messages)
            } catch (throwable: Throwable) {
                // 抽取/装配是纯内部逻辑：任何未预期异常都不能穿透到协程默认处理器，
                // 否则 Dispatchers.IO 上的未捕获异常会让整个进程崩溃。
                // 只记录异常类型（不记录原文/异常 message，避免把聊天内容带进日志），保留可观测性。
                android.util.Log.e(LOG_TAG, "承诺抽取失败：${throwable::class.java.simpleName}")
            }
        }
    }

    /** 串行化入口：并发投喂时只有第一轮会真正抽取，后续轮次直接跳过。 */
    internal suspend fun processOnce(messages: List<RawMessage>): Int =
        processMutex.withLock { processBlocking(messages) }

    /** 同步处理一批消息，返回本次真正标记为已处理的消息数（测试可直接调用，避免异步等待）。 */
    internal fun processBlocking(messages: List<RawMessage>): Int {
        if (messages.isEmpty()) return 0
        var changed = false
        var processed = 0

        messages.forEach { raw ->
            // 内存去重放在最前：列表刷新反复投喂的旧消息不再查库
            if (!rememberSeen(raw.id)) return@forEach
            try {
                if (store.isProcessed(raw.id)) return@forEach

                val message = MessageForAssembly(
                    messageId = raw.id,
                    text = raw.text,
                    receivedAtMillis = raw.receivedAtMillis,
                    sender = raw.sender,
                    conversationKey = raw.conversationKey,
                    sourcePackage = raw.sourcePackage,
                )

                when (val run = pipeline.process(message, System.currentTimeMillis(), preferences.userTimeZone())) {
                    is AssemblyRunResult.Completed -> {
                        run.result.commitments.forEach { candidate ->
                            val pending = candidate.withStatus(CommitmentStatus.PENDING_CONFIRM)
                            store.save(pending)
                            changed = true
                        }
                        store.markProcessed(raw.id, System.currentTimeMillis())
                        processed++
                    }
                    // 时区不可用：不标记已处理，移出内存去重集合等用户配置后重试
                    is AssemblyRunResult.ZoneUnavailable -> seenMessageIds.remove(raw.id)
                }
            } catch (throwable: Throwable) {
                // 解析异常不吞掉（保留原有可观测性），但移出去重集合，下次刷新可重试
                seenMessageIds.remove(raw.id)
                throw throwable
            }
        }

        maybePurgeStaleProcessedMarks()
        if (changed) publish()
        return processed
    }

    /**
     * 清理过旧的「已处理消息」标记：原文超保留期已删，标记留着没有意义，
     * 但不清理会让 `processed_messages` 只增不减（旧实现的无界增长点）。
     *
     * 按天节流，测试可直接传 now 调用（避免依赖真实时钟）。
     */
    internal fun purgeStaleProcessedMarksBlocking(nowMillis: Long): Int =
        store.purgeProcessedBefore(nowMillis - PROCESSED_MARK_RETENTION_MILLIS)

    private fun maybePurgeStaleProcessedMarks() {
        val now = System.currentTimeMillis()
        if (now - lastProcessedPurgeAtMillis < PROCESSED_MARK_PURGE_INTERVAL_MILLIS) return
        lastProcessedPurgeAtMillis = now
        // 维护性清理失败不影响本轮抽取结果
        runCatching { purgeStaleProcessedMarksBlocking(now) }
    }

    /** 记录一条已见消息；新加入返回 true。缓存满时淘汰最旧一条（被淘汰的消息下次会走数据库查重，不影响正确性）。 */
    private fun rememberSeen(messageId: String): Boolean {
        if (!seenMessageIds.add(messageId)) return false
        if (seenMessageIds.size > seenCacheLimit) {
            val oldest = seenMessageIds.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            }
        }
        return true
    }

    @androidx.annotation.VisibleForTesting
    internal fun seenCacheSize(): Int = seenMessageIds.size

    /**
     * 冷启动补恢复 App 内提醒。
     *
     * 为什么需要：[ReminderRestoreReceiver] 只在 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` 时工作；
     * 但应用被系统/用户**强制停止（force-stop）**后，AlarmManager 里的闹钟会被清空，而用户重新打开
     * 应用时不会收到任何上述广播——提醒会静默丢失。进入主界面时按库重排一次即可补齐。
     *
     * 幂等性：同一承诺的 PendingIntent 请求码固定，重复排期会覆盖旧闹钟；提醒时刻已过的会被
     * [ReminderScheduler.schedule] 拒绝。返回 true 表示本次调用真正触发了恢复。
     */
    @androidx.annotation.VisibleForTesting
    internal fun restoreRemindersOnce(): Boolean {
        if (!reminderRestoreRequested.compareAndSet(false, true)) return false
        scope.launch {
            // 提醒恢复属于兜底能力，失败不应影响界面启动
            runCatching { rescheduleRemindersBlocking() }
        }
        return true
    }

    /**
     * 用户修改提醒提前量后重排已写入日历承诺的提醒。
     *
     * 不做这一步的话，已排期的闹钟仍按旧提前量触发，与设置页显示不一致。
     */
    fun rescheduleReminders() {
        scope.launch { rescheduleRemindersBlocking() }
    }

    /**
     * 同步重排（测试可直接调用），返回成功排期的条数。
     *
     * 与确认/删除等变更共用同一把实例锁：避免"改提醒提前量"与"确认写入"并发时，
     * 新排期的闹钟被旧流程的取消动作覆盖。
     */
    @Synchronized
    internal fun rescheduleRemindersBlocking(): Int {
        var scheduled = 0
        store.all()
            .filter { it.status == CommitmentStatus.SCHEDULED }
            .forEach { commitment ->
                scheduler.cancel(commitment.id)
                val spec = CalendarEventFactory.from(commitment, preferences.reminderMinutes())
                if (spec != null && scheduler.schedule(spec)) scheduled++
            }
        return scheduled
    }

    /**
     * 确认一条承诺。
     *
     * 加实例锁（`@Synchronized`）：待确认页的「确认」按钮在协程返回前仍可点击，双击/并发点击
     * 会让两个调用都读到 `PENDING_CONFIRM`，从而各写一次系统日历事件（第二个成为孤儿事件）。
     * 串行化后第二个调用会看到 `SCHEDULED` 并返回「状态不可确认」，不会重复写入（T-82）。
     */
    @Synchronized
    fun confirm(id: String, force: Boolean = false): ConfirmOutcome {
        val commitment = store.find(id) ?: return ConfirmOutcome.Failed("未找到这条承诺")

        // 状态机只允许从「待确认」进入「已确认」；已写入日历的承诺不能再走确认流程（会创建重复事件）
        val pending = when (commitment.status) {
            CommitmentStatus.PENDING_CONFIRM -> commitment
            CommitmentStatus.CANDIDATE -> commitment.withStatus(CommitmentStatus.PENDING_CONFIRM)
            else -> return ConfirmOutcome.Failed("这条承诺当前状态不可确认：${commitment.status.label}")
        }

        val time = pending.time
        if (time == null || time.precision == TimePrecision.VAGUE || !time.hasResolvedWindow) {
            return ConfirmOutcome.NeedsTime
        }

        // 必须先流转到 CONFIRMED：CalendarEventFactory 只接受 allowsCalendarWrite 的状态，
        // 直接用 PENDING_CONFIRM 构造 spec 会永远得到 null，导致「确认」永远不写日历（T-8 修复）。
        val confirmed = pending.copy(needsConfirm = false).withStatus(CommitmentStatus.CONFIRMED)
        val spec = CalendarEventFactory.from(confirmed, preferences.reminderMinutes())

        if (spec != null && !force) {
            val conflicts = mutableListOf<cn.edu.csu.loogic.core.schedule.Conflict>()
            val existing = store.all().filter { it.status == CommitmentStatus.SCHEDULED }
            conflicts += cn.edu.csu.loogic.core.calendar.CommitmentConflictChecker.conflicts(confirmed, existing)

            // 再与系统日历里的其他事件比对一次。
            // 系统日历 Provider 在部分 ROM 上可能抛异常（权限被撤、Provider 崩溃）：
            // 冲突检查是"锦上添花"，不能因此让确认流程整体失败。
            val candidateBlock = cn.edu.csu.loogic.core.commitment.CommitmentScheduleMapper.toOccupancyBlock(confirmed)
            if (candidateBlock != null && !candidateBlock.isInstant) {
                val day = 24L * 60 * 60 * 1000
                val systemBlocks = runCatching {
                    calendarReader.eventsBetween(
                        candidateBlock.startMillis - day,
                        candidateBlock.endMillis + day,
                    )
                }.getOrDefault(emptyList())
                if (systemBlocks.isNotEmpty()) {
                    conflicts += cn.edu.csu.loogic.core.schedule.ConflictDetector()
                        .detect(systemBlocks + candidateBlock)
                        .filter { it.first.id == candidateBlock.id || it.second.id == candidateBlock.id }
                }
            }

            if (conflicts.isNotEmpty()) return ConfirmOutcome.HasConflicts(conflicts)
        }

        if (spec == null) {
            store.save(confirmed)
            publish()
            return ConfirmOutcome.ConfirmedOnly
        }

        if (!CalendarPermissions.granted(context)) return ConfirmOutcome.NeedsCalendarPermission

        // 权限已具备却插入失败：通常是 Provider 不可用/崩溃或无可用日历，
        // 用"写入失败"提示，避免误导用户以为是权限问题。
        val eventId = gateway.insert(spec)
            ?: return ConfirmOutcome.Failed("写入系统日历失败（Provider 不可用或权限被撤销）")
        scheduler.schedule(spec)
        store.save(confirmed.withStatus(CommitmentStatus.SCHEDULED))
        store.setCalendarEventId(id, eventId)
        publish()
        return ConfirmOutcome.Scheduled
    }

    /** 手动修正时间：重建 TimeExpr，状态仍为待确认（用户改完还要点确认）。 */
    @Synchronized
    fun updateTime(id: String, startMillis: Long, endMillis: Long): Boolean {
        val commitment = store.find(id) ?: return false
        // 已写入日历的承诺改时间要先处理旧事件，当前不支持，明确拒绝而不是制造重复事件
        if (commitment.status == CommitmentStatus.SCHEDULED) return false
        if (endMillis <= startMillis) return false

        val zone = preferences.userTimeZone() ?: TimeZone.getDefault().id
        val time = cn.edu.csu.loogic.core.commitment.ManualTimeEdit.window(
            raw = "手动修改",
            baseMillis = commitment.evidence.messageReceivedAtMillis,
            startMillis = startMillis,
            endMillis = endMillis,
            parseZoneId = zone,
        ) ?: return false
        store.save(commitment.copy(time = time, needsConfirm = false))
        publish()
        return true
    }

    @Synchronized
    fun ignore(id: String) {
        val commitment = store.find(id) ?: return
        runCatching { store.save(commitment.withStatus(CommitmentStatus.IGNORED)) }
        publish()
    }

    /**
     * 删除承诺：同时删除系统日历事件、App 提醒与本地记录。
     *
     * 本地记录按用户意愿删除；但若日历权限已被撤销，系统日历事件无法删除（`gateway.delete` 返回 false），
     * 此时返回 [DeleteOutcome.CalendarEventNotRemoved]，由界面明确提示用户去系统日历手动清理，
     * 而不是虚假地提示「已删除」。
     */
    @Synchronized
    fun delete(id: String): DeleteOutcome {
        val commitment = store.find(id) ?: return DeleteOutcome.NotFound
        val eventId = store.calendarEventId(id)
        val calendarEventRemoved = eventId == null || gateway.delete(eventId)
        scheduler.cancel(commitment.id)
        store.delete(id)
        publish()
        return if (eventId != null && !calendarEventRemoved) {
            DeleteOutcome.CalendarEventNotRemoved
        } else {
            DeleteOutcome.Deleted
        }
    }

    @Synchronized
    fun clearAll() {
        // 先清理系统日历里由本 App 写入的事件，否则本地记录清空后这些事件会变成孤儿
        store.all().forEach { commitment ->
            store.calendarEventId(commitment.id)?.let { gateway.delete(it) }
            scheduler.cancel(commitment.id)
        }
        store.clearAll()
        publish()
    }

    private fun publish() {
        val all = store.all()
        _commitments.value = all
        _events.value = all
            .filter { it.status == CommitmentStatus.SCHEDULED }
            .mapNotNull { CalendarEventFactory.from(it, preferences.reminderMinutes()) }
            .sortedBy { it.startMillis }
    }

    companion object {
        /** 进程内消息去重缓存上限：按“最近 200 条 × 多轮刷新”留足余量，又不至于长期无限增长。 */
        internal const val DEFAULT_SEEN_CACHE_LIMIT = 2_000

        /** 「已处理消息」标记保留 30 天（原文只保留 7 天，旧通知也会被时效窗口拦掉）。 */
        internal const val PROCESSED_MARK_RETENTION_MILLIS: Long = 30L * 24 * 60 * 60 * 1000

        /** 清理「已处理消息」标记的节流间隔：一天最多一次。 */
        internal const val PROCESSED_MARK_PURGE_INTERVAL_MILLIS: Long = 24L * 60 * 60 * 1000

        /** 抽取异常日志 tag；只记录异常类型，不记录原文（T-88）。 */
        private const val LOG_TAG = "LoogicCommitment"

        private fun defaultPipeline(): AssemblyPipeline = AssemblyPipeline(
            zoneResolver = ZoneResolver { TimeZone.getDefault().id },
            extractor = RuleBasedExtractor(),
            assembler = CommitmentAssembler(),
        )

        // 进程级单例：只持有 applicationContext（不会泄漏 Activity），生命周期与进程一致，
        // 因此 lint 的静态字段告警在此不适用。
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: CommitmentRepository? = null

        fun get(context: Context): CommitmentRepository =
            instance ?: synchronized(this) {
                instance ?: CommitmentRepository(context.applicationContext).also { instance = it }
            }

        /** 仅供 Robolectric 单测隔离单例状态。 */
        @androidx.annotation.VisibleForTesting
        internal fun resetForTest() {
            synchronized(this) { instance = null }
        }
    }
}
