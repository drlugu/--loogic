package cn.edu.csu.loogic.app.data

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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

/**
 * 承诺的单一数据源：抽取 → 装配 → 落库 → 确认 → 写日历 → 提醒。
 *
 * 线程模型：所有数据库/日历操作在 IO 线程，界面只观察 [commitments]。
 */
class CommitmentRepository private constructor(private val context: Context) {

    private val store = CommitmentStore(context)
    private val preferences = AppPreferences(context)
    private val gateway: CalendarGateway = SystemCalendarGateway(context)
    private val calendarReader = cn.edu.csu.loogic.app.calendar.SystemCalendarReader(context)
    private val scheduler = ReminderScheduler(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val pipeline = AssemblyPipeline(
        zoneResolver = ZoneResolver { TimeZone.getDefault().id },
        extractor = RuleBasedExtractor(),
        assembler = CommitmentAssembler(),
    )

    private val _commitments = MutableStateFlow<List<Commitment>>(emptyList())
    val commitments: StateFlow<List<Commitment>> = _commitments.asStateFlow()

    private val _events = MutableStateFlow<List<CalendarEventSpec>>(emptyList())
    val calendarEvents: StateFlow<List<CalendarEventSpec>> = _events.asStateFlow()

    fun refresh() {
        scope.launch { publish() }
    }

    /** 处理新采集到的消息；已处理过的消息不会再抽取。 */
    fun process(messages: List<RawMessage>) {
        scope.launch {
            var changed = false
            messages.forEach { raw ->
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
                    }
                    // 时区不可用：不标记已处理，等用户配置后重试
                    is AssemblyRunResult.ZoneUnavailable -> Unit
                }
            }
            if (changed) publish()
        }
    }

    fun confirm(id: String, force: Boolean = false): ConfirmOutcome {
        val commitment = store.find(id) ?: return ConfirmOutcome.Failed("未找到这条承诺")
        val time = commitment.time
        if (time == null || time.precision == TimePrecision.VAGUE || !time.hasResolvedWindow) {
            return ConfirmOutcome.NeedsTime
        }

        val confirmed = commitment.copy(needsConfirm = false)
        val spec = CalendarEventFactory.from(confirmed, preferences.reminderMinutes())

        if (spec != null && !force) {
            val conflicts = mutableListOf<cn.edu.csu.loogic.core.schedule.Conflict>()
            val existing = store.all().filter { it.status == CommitmentStatus.SCHEDULED }
            conflicts += cn.edu.csu.loogic.core.calendar.CommitmentConflictChecker.conflicts(confirmed, existing)

            // 再与系统日历里的其他事件比对一次
            val candidateBlock = cn.edu.csu.loogic.core.commitment.CommitmentScheduleMapper.toOccupancyBlock(confirmed)
            if (candidateBlock != null && !candidateBlock.isInstant) {
                val day = 24L * 60 * 60 * 1000
                val systemBlocks = calendarReader.eventsBetween(
                    candidateBlock.startMillis - day,
                    candidateBlock.endMillis + day,
                )
                if (systemBlocks.isNotEmpty()) {
                    conflicts += cn.edu.csu.loogic.core.schedule.ConflictDetector()
                        .detect(systemBlocks + candidateBlock)
                        .filter { it.first.id == candidateBlock.id || it.second.id == candidateBlock.id }
                }
            }

            if (conflicts.isNotEmpty()) return ConfirmOutcome.HasConflicts(conflicts)
        }

        if (spec == null) {
            val onlyConfirmed = confirmed.withStatus(CommitmentStatus.CONFIRMED)
            store.save(onlyConfirmed)
            publish()
            return ConfirmOutcome.ConfirmedOnly
        }

        if (!CalendarPermissions.granted(context)) return ConfirmOutcome.NeedsCalendarPermission

        val eventId = gateway.insert(spec) ?: return ConfirmOutcome.NeedsCalendarPermission
        scheduler.schedule(spec)
        store.save(confirmed.withStatus(CommitmentStatus.CONFIRMED).withStatus(CommitmentStatus.SCHEDULED))
        store.setCalendarEventId(id, eventId)
        publish()
        return ConfirmOutcome.Scheduled
    }

    /** 手动修正时间：重建 TimeExpr，状态仍为待确认（用户改完还要点确认）。 */
    fun updateTime(id: String, startMillis: Long, endMillis: Long): Boolean {
        val commitment = store.find(id) ?: return false
        if (endMillis <= startMillis) return false

        val zone = preferences.userTimeZone() ?: TimeZone.getDefault().id
        val duration = endMillis - startMillis
        val precision = if (duration >= 24L * 60 * 60 * 1000) TimePrecision.DAY else TimePrecision.HOUR
        val time = TimeExpr.window(
            raw = "手动修改",
            baseMillis = commitment.evidence.messageReceivedAtMillis,
            startMillis = startMillis,
            endMillis = endMillis,
            precision = precision,
            parseZoneId = zone,
        )
        store.save(commitment.copy(time = time, needsConfirm = false))
        publish()
        return true
    }

    fun ignore(id: String) {
        val commitment = store.find(id) ?: return
        runCatching { store.save(commitment.withStatus(CommitmentStatus.IGNORED)) }
        publish()
    }

    fun delete(id: String) {
        val commitment = store.find(id)
        val eventId = store.calendarEventId(id)
        if (eventId != null) gateway.delete(eventId)
        commitment?.let { scheduler.cancel(it.id) }
        store.delete(id)
        publish()
    }

    fun clearAll() {
        store.all().forEach { scheduler.cancel(it.id) }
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
        @Volatile
        private var instance: CommitmentRepository? = null

        fun get(context: Context): CommitmentRepository =
            instance ?: synchronized(this) {
                instance ?: CommitmentRepository(context.applicationContext).also { instance = it }
            }
    }
}
